package work.nekow.axiombreaker.rift

import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.serialization.Codec
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.flag.FeatureFlagSet
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.gamerules.GameRule
import net.minecraft.world.level.gamerules.GameRuleCategory
import net.minecraft.world.level.gamerules.GameRuleType
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.tick.LevelTickEvent
import net.neoforged.neoforge.registries.DeferredRegister
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/** All casts in a level share one write budget. A committed change goes
 * straight to its final position using ordinary chunk updates. */
internal object RiftTerrain {
    private val rules = DeferredRegister.create(Registries.GAME_RULE, "axiombreaker")
    val enabled = rules.register("rift_break_blocks", Supplier {
        GameRule(GameRuleCategory.PLAYER, GameRuleType.BOOL, BoolArgumentType.bool(),
            { visitor, rule -> visitor.visitBoolean(rule) }, Codec.BOOL, { if (it) 1 else 0 }, false, FeatureFlagSet.of())
    })
    private const val PER_TICK = 4096
    private const val WRITES_PER_TICK = 3200
    private const val MAX_PENDING = 4
    private const val LIFETIME = 80L

    class Part(val pos: BlockPos, val state: BlockState)

    internal class Slice(
        val caster: ServerPlayer, val hand: InteractionHand, val staff: ItemStack,
        val plane: SlipPlane, val rows: ArrayDeque<List<Part>> = ArrayDeque(),
    ) {
        val sight = RiftSight(caster)
        val faults = ArrayDeque<ArrayDeque<Part>>()
        var dig = true
        val busy get() = rows.isNotEmpty() || faults.isNotEmpty()
        val until = caster.level().gameTime + LIFETIME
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
        player.level() === level && !level.isDebug && !player.isRemoved && player.isAlive && player.mayBuild() &&
            !player.isSpectator && player.gameMode.gameModeForPlayer != GameType.ADVENTURE &&
            level.gameRules.get(enabled.get())

    fun available(caster: ServerPlayer, level: ServerLevel) =
        permitted(caster, level) && (pending[level]?.size ?: 0) < MAX_PENDING

    fun slice(caster: ServerPlayer, cut: RiftPlane, stack: ItemStack) {
        val level = caster.level()
        if (!available(caster, level)) return
        val job = Slice(caster, caster.usedItemHand, stack, SlipPlane(cut))
        RiftPlan(level, job).collect()
        if (job.busy) pending.getOrPut(level) { ArrayDeque() }.addLast(job)
    }

    /** Solve n·(block - eye) = 0 along the largest component. In particular
     * a horizontal cut right on a block boundary never takes two floors. */
    fun visit(cut: RiftPlane, minY: Int = Int.MIN_VALUE, maxY: Int = Int.MAX_VALUE, accept: (BlockPos) -> Unit) {
        val n = cut.normal
        val eye = cut.eye
        val axis = Direction.Axis.entries.maxBy { abs(n.get(it)) }
        val u = if (axis == Direction.Axis.X) Direction.Axis.Y else Direction.Axis.X
        val v = if (axis == Direction.Axis.Z) Direction.Axis.Y else Direction.Axis.Z
        val baseU = floor(eye.get(u)).toInt()
        val baseV = floor(eye.get(v)).toInt()
        val reach = cut.reach.toInt()
        val slopeU = n.get(u) / n.get(axis)
        val slopeV = n.get(v) / n.get(axis)
        val start = if (u == Direction.Axis.Y) maxOf(baseU - reach, minY) else baseU - reach
        val end = if (u == Direction.Axis.Y) minOf(baseU + reach, maxY) else baseU + reach
        val radius = cut.reach + 1.0 / 256
        for (i in start..end) {
            val offset = eye.get(axis) - (i + .5 - eye.get(u)) * slopeU
            val du = i + .5 - eye.get(u)
            val span = sqrt(maxOf(.0, radius * radius - du * du)).toInt() + 1
            val low = if (v == Direction.Axis.Y) maxOf(baseV - span, minY) else baseV - span
            val high = if (v == Direction.Axis.Y) minOf(baseV + span, maxY) else baseV + span
            for (j in low..high) {
                val k = floor(offset - (j + .5 - eye.get(v)) * slopeV).toInt()
                if (axis == Direction.Axis.Y && k !in minY..maxY) continue
                val dx = (if (axis == Direction.Axis.X) k else i) + .5 - eye.x
                val dy = when (axis) {
                    Direction.Axis.X -> i
                    Direction.Axis.Y -> k
                    Direction.Axis.Z -> j
                } + .5 - eye.y
                val dz = (if (axis == Direction.Axis.Z) k else j) + .5 - eye.z
                if (!cut.contains(dx, dy, dz)) continue
                val pos = when (axis) {
                    Direction.Axis.X -> BlockPos(k, i, j)
                    Direction.Axis.Y -> BlockPos(i, k, j)
                    Direction.Axis.Z -> BlockPos(i, j, k)
                }
                accept(pos)
            }
        }
    }

    fun advance(level: ServerLevel) {
        val queue = pending[level] ?: return
        var budget = PER_TICK
        var writes = WRITES_PER_TICK
        val charge = { count: Int -> writes -= count }
        while (queue.isNotEmpty() && budget > 0 && writes >= 2) {
            val job = queue.removeFirst()
            if (level.gameTime > job.until || !job.valid(level)) continue
            var share = minOf(512, budget)
            while (job.busy && share > 0 && writes >= 2 && job.valid(level)) {
                // Open the entire seam before going deeper. A veto seals
                // this column, including all of the rock underneath it.
                if (job.faults.isNotEmpty() && (job.dig || job.rows.isEmpty())) {
                    val column = job.faults.removeFirst()
                    if (RiftMove.fracture(level, job, column.removeFirst(), charge) && column.isNotEmpty())
                        job.faults.addLast(column)
                    share--
                    budget--
                    job.dig = false
                    continue
                }
                val row = job.rows.first()
                if (row.size > budget || 2 * (row.size + 1) > writes) {
                    budget = 0
                    break
                }
                job.rows.removeFirst()
                budget -= row.size
                share -= row.size
                RiftMove.commit(level, job, row, charge)
                job.dig = true
            }
            if (job.busy && job.valid(level)) queue.addLast(job)
        }
        if (queue.isEmpty()) pending.remove(level)
    }
}
