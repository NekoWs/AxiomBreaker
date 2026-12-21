package work.nekow.axiombreaker.rift

import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.serialization.Codec
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.flag.FeatureFlagSet
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.minecraft.world.level.gamerules.GameRule
import net.minecraft.world.level.gamerules.GameRuleCategory
import net.minecraft.world.level.gamerules.GameRuleType
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.tick.LevelTickEvent
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.registries.DeferredRegister
import work.nekow.axiombreaker.rift.RiftSlide.Part
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.floor

/** Follow connected masonry from the cut. Move whole chains along the blade,
 * with one budget shared by all players in a level. */
internal object RiftTerrain {
    private val rules = DeferredRegister.create(Registries.GAME_RULE, "axiombreaker")
    val enabled = rules.register("rift_break_blocks", Supplier {
        GameRule(GameRuleCategory.PLAYER, GameRuleType.BOOL, BoolArgumentType.bool(),
            { visitor, rule -> visitor.visitBoolean(rule) }, Codec.BOOL, { if (it) 1 else 0 }, false, FeatureFlagSet.of())
    })
    private const val MAX_BLOCKS = 65536
    private const val PER_TICK = RiftSlide.LIMIT
    private const val WRITES_PER_TICK = 1600
    private const val MAX_PENDING = 4
    private const val LIFETIME = 32L
    private val directions = Direction.entries
    private var serial = 0L

    internal class Slice(
        val caster: ServerPlayer, val hand: InteractionHand, val staff: ItemStack,
        val plane: SlipPlane, val rows: ArrayDeque<List<Part>>,
    ) {
        val id = ++serial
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

    fun slice(caster: ServerPlayer, cut: RiftPlane, stack: ItemStack) {
        val level = caster.level()
        if (!permitted(caster, level) || (pending[level]?.size ?: 0) >= MAX_PENDING) return
        val plane = SlipPlane(cut)
        if (plane.step == BlockPos.ZERO) return
        val rows = collect(level, plane)
        if (rows.isEmpty()) return
        val job = Slice(caster, caster.usedItemHand, stack, plane, rows)
        pending.getOrPut(level) { ArrayDeque() }.addLast(job)
    }

    private fun collect(level: ServerLevel, plane: SlipPlane): ArrayDeque<List<Part>> {
        val seen = LongOpenHashSet()
        val cells = Long2ObjectOpenHashMap<Part>()
        val queue = ArrayList<Part>()
        fun include(pos: BlockPos) {
            if (cells.size >= MAX_BLOCKS || !seen.add(pos.asLong()) || !plane.includes(pos)) return
            val state = RiftMove.ready(level, pos) ?: return
            if (!RiftMove.movable(level, pos, state)) return
            val cell = Part(pos, state)
            cells.put(pos.asLong(), cell)
            queue.add(cell)
        }
        visit(plane.cut) { pos, _ -> include(pos) }
        var index = 0
        while (index < queue.size && cells.size < MAX_BLOCKS) {
            val pos = queue[index++].pos
            for (face in directions) include(pos.relative(face))
        }
        // Consecutive cells in one row are exactly one translation apart.
        // A terminal wall blocks its entire row, never push through it.
        val rows = ArrayList<List<Part>>()
        for (part in queue) {
            val target = part.pos.offset(plane.step)
            if (cells.containsKey(target.asLong()) || RiftMove.ready(level, target)?.isAir != true) continue
            val row = ArrayList<Part>()
            var cell: Part? = part
            while (cell != null) {
                row.add(cell)
                cell = cells.get(cell.pos.subtract(plane.step).asLong())
            }
            rows.add(row)
        }
        rows.sortBy { it.first().pos.distToCenterSqr(plane.cut.eye) }
        return ArrayDeque(rows)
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

    fun advance(level: ServerLevel) {
        val queue = pending[level] ?: return
        var budget = PER_TICK
        var writes = WRITES_PER_TICK
        val moved = mutableMapOf<Slice, MutableList<Part>>()
        while (queue.isNotEmpty() && budget > 0 && writes > 0) {
            val job = queue.removeFirst()
            if (level.gameTime > job.until || !job.valid(level)) continue
            var share = minOf(512, budget)
            while (job.rows.isNotEmpty() && share > 0 && writes > 0 && job.valid(level)) {
                val row = job.rows.first()
                // Reserve enough for a full veto rollback, including the
                // new head. Only charge actual writes after the transaction.
                if (row.size > budget || 2 * (row.size + 1) > writes) {
                    budget = 0
                    break
                }
                job.rows.removeFirst()
                budget -= row.size
                share -= row.size
                if (RiftMove.commit(level, job, row) { writes -= it } > 0) {
                    moved.getOrPut(job) { ArrayList() }.addAll(row)
                }
            }
            if (job.rows.isNotEmpty() && job.valid(level)) queue.addLast(job)
        }
        if (queue.isEmpty()) pending.remove(level)
        for ((job, parts) in moved) {
            val eye = job.plane.cut.eye
            val packet = RiftSlide(job.id, BlockPos.containing(eye), job.plane.step, job.plane.normal, parts)
            PacketDistributor.sendToPlayersNear(level, null, eye.x, eye.y, eye.z, 128.0, packet)
        }
    }
}
