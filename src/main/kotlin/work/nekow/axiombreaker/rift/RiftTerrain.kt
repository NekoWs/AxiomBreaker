package work.nekow.axiombreaker.rift

import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.serialization.Codec
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.flag.FeatureFlagSet
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.GameMasterBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.gameevent.GameEvent
import net.minecraft.world.level.gamerules.GameRule
import net.minecraft.world.level.gamerules.GameRuleCategory
import net.minecraft.world.level.gamerules.GameRuleType
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.common.CommonHooks
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.tick.LevelTickEvent
import net.neoforged.neoforge.registries.DeferredRegister
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.floor

/** One voxel per column of the dominant projection. Never use an explosion or
 * a bulk fill: each change needs its own server-side protection check. */
internal object RiftTerrain {
    private val rules = DeferredRegister.create(Registries.GAME_RULE, "axiombreaker")
    val enabled = rules.register("rift_break_blocks", Supplier {
        GameRule(GameRuleCategory.PLAYER, GameRuleType.BOOL, BoolArgumentType.bool(),
            { visitor, rule -> visitor.visitBoolean(rule) }, Codec.BOOL, { if (it) 1 else 0 }, false, FeatureFlagSet.of())
    })
    private const val PER_TICK = 384
    private const val MAX_PENDING = 4
    private const val LIFETIME = 12L
    private val directions = Direction.entries

    private class Cell(val pos: BlockPos, val state: BlockState, val depth: Double)
    private class Slice(
        val caster: ServerPlayer, val hand: InteractionHand, val staff: ItemStack, val until: Long,
        val cells: Iterator<Cell>,
    ) {
        // NeoForge checks the main-hand tool even for an off-hand spell.
        private val slot = caster.inventory.selectedSlot
        private val main = caster.mainHandItem
        fun valid(level: ServerLevel) = permitted(caster, level) && caster.inventory.selectedSlot == slot &&
            caster.mainHandItem === main && caster.getItemInHand(hand) === staff
    }
    private val pending = mutableMapOf<ServerLevel, ArrayDeque<Slice>>()

    fun register(bus: IEventBus) {
        rules.register(bus)
        NeoForge.EVENT_BUS.addListener(LevelTickEvent.Post::class.java) { event ->
            val level = event.level as? ServerLevel ?: return@addListener
            advance(level)
        }
    }

    fun clear() = pending.clear()

    fun cancel(player: ServerPlayer) {
        for (queue in pending.values) queue.removeAll { it.caster === player }
    }

    private fun permitted(player: ServerPlayer, level: ServerLevel) =
        player.level() === level && !player.isRemoved && player.isAlive && player.mayBuild() &&
            !player.isSpectator && player.gameMode.gameModeForPlayer != GameType.ADVENTURE &&
            level.gameRules.get(enabled.get())

    fun slice(caster: ServerPlayer, cut: RiftPlane, stack: ItemStack) {
        val level = caster.level()
        if (!permitted(caster, level) || (pending[level]?.size ?: 0) >= MAX_PENDING) return
        val cells = ArrayList<Cell>()
        visit(cut) { pos, depth ->
            val state = ready(level, pos) ?: return@visit
            if (!state.isAir && !state.hasBlockEntity() && state.fluidState.isEmpty) cells.add(Cell(pos, state, depth))
        }
        if (cells.isEmpty()) return
        cells.sortBy { it.depth }
        val job = Slice(caster, caster.usedItemHand, stack, level.gameTime + LIFETIME, cells.iterator())
        pending.getOrPut(level) { ArrayDeque() }.addLast(job)
    }

    /** Solve n·(block - eye) = 0 along the largest component. In particular
     * a horizontal cut right on a block boundary never takes two floors. */
    fun visit(cut: RiftPlane, accept: (BlockPos, Double) -> Unit) {
        val n = cut.normal
        val eye = cut.eye
        val axis = Direction.Axis.entries.maxBy { abs(n.get(it)) }
        val u = if (axis == Direction.Axis.X) Direction.Axis.Y else Direction.Axis.X
        val v = if (axis == Direction.Axis.Z) Direction.Axis.Y else Direction.Axis.Z
        val baseU = floor(eye.get(u)).toInt()
        val baseV = floor(eye.get(v)).toInt()
        val reach = RiftPlane.RANGE.toInt()
        val slopeU = n.get(u) / n.get(axis)
        val slopeV = n.get(v) / n.get(axis)
        for (i in baseU - reach..baseU + reach) {
            val offset = eye.get(axis) - (i + .5 - eye.get(u)) * slopeU
            for (j in baseV - reach..baseV + reach) {
                val k = floor(offset - (j + .5 - eye.get(v)) * slopeV).toInt()
                val pos = when (axis) {
                    Direction.Axis.X -> BlockPos(k, i, j)
                    Direction.Axis.Y -> BlockPos(i, k, j)
                    Direction.Axis.Z -> BlockPos(i, j, k)
                }
                val delta = Vec3.atCenterOf(pos).subtract(eye)
                if (cut.contains(delta)) accept(pos, delta.dot(cut.forward))
            }
        }
    }

    /** Share one budget across all simultaneous strokes, including vetoed
     * attempts. Abandon stale slices instead of changing a rebuilt wall. */
    fun advance(level: ServerLevel) {
        val queue = pending[level] ?: return
        var budget = PER_TICK
        drain@ while (budget > 0 && queue.isNotEmpty()) {
            val job = queue.removeFirst()
            if (level.gameTime > job.until) continue
            for (i in 0 until minOf(48, budget)) {
                if (!job.cells.hasNext() || !job.valid(level)) continue@drain
                budget--
                sever(level, job, job.cells.next())
            }
            if (job.cells.hasNext()) queue.addLast(job)
        }
        if (queue.isEmpty()) pending.remove(level)
    }

    // hasChunk only checks the ticket. Do not wait for a queued chunk to finish.
    private fun ready(level: ServerLevel, pos: BlockPos): BlockState? {
        if (!level.isInWorldBounds(pos)) return null
        return level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4)?.getBlockState(pos)
    }

    private fun sever(level: ServerLevel, job: Slice, cell: Cell) {
        val player = job.caster
        val pos = cell.pos
        val state = cell.state
        if (ready(level, pos) !== state || !level.mayInteract(player, pos) ||
            state.block is GameMasterBlock || state.`is`(BlockTags.WITHER_IMMUNE) || state.`is`(BlockTags.PORTALS) ||
            state.getDestroySpeed(level, pos) < 0 || !state.canEntityDestroy(level, pos, player)) return
        // Don't detach a hanging block entity or break the support of a door
        // or portal. Skip chunk edges when a neighbour isn't already loaded.
        for (face in directions) {
            val near = pos.relative(face)
            if (!level.isInsideBuildHeight(near)) continue
            val neighbor = ready(level, near) ?: return
            if (neighbor.hasBlockEntity() || neighbor.`is`(BlockTags.PORTALS) ||
                (face == Direction.UP && neighbor.`is`(BlockTags.DOORS))) return
        }
        if (!state.isCollisionShapeFullBlock(level, pos) && !state.`is`(BlockTags.SLABS) && !state.`is`(BlockTags.STAIRS)) return
        val mode = player.gameMode.gameModeForPlayer
        if (player.blockActionRestricted(level, pos, mode) ||
            CommonHooks.fireBlockBreak(level, mode, player, pos, state).isCanceled) return
        // An event listener can replace the block, revoke the rule or change
        // tools. Do not mine with the opposite hand or spawn thousands of drops.
        if (!job.valid(level) || ready(level, pos) !== state || !level.mayInteract(player, pos)) return
        if (state.onDestroyedByPlayer(level, pos, player, job.staff.copy(), false, state.fluidState)) {
            state.block.destroy(level, pos, state)
            level.gameEvent(GameEvent.BLOCK_DESTROY, pos, GameEvent.Context.of(player, state))
        }
    }
}
