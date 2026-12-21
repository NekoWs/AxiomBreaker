package work.nekow.axiombreaker.rift

import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.serialization.Codec
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.flag.FeatureFlagSet
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.gamerules.GameRule
import net.minecraft.world.level.gamerules.GameRuleCategory
import net.minecraft.world.level.gamerules.GameRuleType
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.tick.LevelTickEvent
import net.neoforged.neoforge.network.PacketDistributor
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
    const val PER_TICK = 4096
    private const val WRITES_PER_TICK = 3200
    private const val MAX_PENDING = 4
    private const val LIFETIME = 80L
    private var serial = 0L

    class Part(val pos: BlockPos, val state: BlockState, val entity: BlockEntity? = null) {
        // Snow, plants and loose sediment belong to their support, even if
        // the blade passes between the two. Only the support chooses a bank.
        var cover: List<Part> = emptyList()
        var carry = false
        var waterAtTarget: BlockState? = null
        var sever = false
        val cost get() = 1 + cover.size

        inline fun each(action: (Part) -> Unit) {
            action(this)
            for (layer in cover) action(layer)
        }
    }

    internal class Slice(
        val caster: ServerPlayer, val hand: InteractionHand, val staff: ItemStack,
        val plane: SlipPlane, val rows: ArrayDeque<List<Part>> = ArrayDeque(),
    ) {
        val id = ++serial
        val previewChunks = mutableMapOf<ServerPlayer, Long2BooleanOpenHashMap>()
        val sight = RiftSight(caster)
        val faults = ArrayDeque<ArrayDeque<Part>>()
        var cliff = false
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
    private val completed = mutableMapOf<ServerLevel, MutableList<Pair<ServerPlayer, Long>>>()

    fun register(bus: IEventBus) {
        rules.register(bus)
        NeoForge.EVENT_BUS.addListener(LevelTickEvent.Post::class.java) { event ->
            val level = event.level as? ServerLevel ?: return@addListener
            advance(level)
        }
    }

    fun clear() {
        pending.clear()
        completed.clear()
    }

    fun cancel(player: ServerPlayer) {
        for ((level, queue) in pending) queue.removeAll {
            if (it.caster !== player) false else {
                retire(level, it)
                true
            }
        }
    }

    private fun permitted(player: ServerPlayer, level: ServerLevel) =
        player.level() === level && !level.isDebug && !player.isRemoved && player.isAlive && player.mayBuild() &&
            !player.isSpectator && player.gameMode.gameModeForPlayer != GameType.ADVENTURE &&
            level.gameRules.get(enabled.get())

    fun available(caster: ServerPlayer, level: ServerLevel) =
        permitted(caster, level) && (pending[level]?.size ?: 0) < MAX_PENDING

    fun plan(caster: ServerPlayer, cut: RiftPlane, stack: ItemStack): Slice? {
        val level = caster.level()
        if (!available(caster, level)) return null
        val job = Slice(caster, caster.usedItemHand, stack, SlipPlane(cut))
        RiftPlan(level, job).collect()
        return job.takeIf { it.busy }
    }

    fun submit(level: ServerLevel, job: Slice, held: Boolean) {
        if (held && job.valid(level) && available(job.caster, level))
            pending.getOrPut(level) { ArrayDeque() }.addLast(job)
        else retire(level, job)
    }

    // LevelTickEvent.Post runs after the world's block broadcast. Release
    // the preview on the *next* pass so the final deltas arrive first.
    private fun retire(level: ServerLevel, job: Slice) {
        if (job.previewChunks.isEmpty()) return
        val list = completed.getOrPut(level) { ArrayList() }
        for (viewer in job.previewChunks.keys) list.add(viewer to job.id)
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

    /** Per-tick failed transactions only. We retain the initial per-viewer
     * chunk decisions, never a second copy of the preview coordinates. */
    private class Rejections {
        private val jobs = mutableMapOf<Slice, MutableMap<ServerPlayer, LongOpenHashSet>>()

        private fun record(job: Slice, viewer: ServerPlayer) =
            jobs.getOrPut(job) { mutableMapOf() }.getOrPut(viewer) { LongOpenHashSet() }

        fun row(job: Slice, parts: List<Part>) {
            val step = job.plane.stepAt(parts.first().pos)
            for ((viewer, chunks) in job.previewChunks) {
                if (!RiftPreview.visibleRow(parts, step) { chunks.get(ChunkPos.pack(it)) }) continue
                val revoked = record(job, viewer)
                RiftPreview.rowChanges(parts, step, { revoked.add(it) }, { revoked.add(it) })
            }
        }

        fun column(job: Slice, failed: Part, remainder: ArrayDeque<Part>) {
            for ((viewer, chunks) in job.previewChunks) {
                if (!chunks.get(ChunkPos.pack(failed.pos))) continue
                val revoked = record(job, viewer)
                failed.each { revoked.add(it.pos.asLong()) }
                for (part in remainder) part.each { revoked.add(it.pos.asLong()) }
            }
        }

        fun send(level: ServerLevel) {
            for ((job, viewers) in jobs) for ((viewer, revoked) in viewers) {
                if (viewer.isRemoved || viewer.level() !== level) continue
                val current = Long2BooleanOpenHashMap()
                val positions = LongArrayList()
                val iterator = revoked.iterator()
                while (iterator.hasNext()) {
                    val pos = iterator.nextLong()
                    val block = BlockPos.of(pos)
                    val chunk = ChunkPos.pack(block)
                    if (!current.containsKey(chunk)) current.put(chunk, RiftSight.tracked(viewer, block))
                    if (current.get(chunk)) positions.add(pos)
                }
                if (positions.isEmpty()) continue
                val sorted = positions.toLongArray().apply { sort() }
                // A cliff can revoke more than one packet of deep columns
                // when a protection mod rejects the entire surface.
                for (start in sorted.indices step RiftReject.LIMIT) {
                    val batch = if (sorted.size <= RiftReject.LIMIT) sorted
                        else sorted.copyOfRange(start, minOf(start + RiftReject.LIMIT, sorted.size))
                    PacketDistributor.sendToPlayer(viewer, RiftReject(job.id, batch))
                }
            }
        }
    }

    fun advance(level: ServerLevel) {
        completed.remove(level)?.forEach { (viewer, id) ->
            if (!viewer.isRemoved && viewer.level() === level) PacketDistributor.sendToPlayer(viewer, RiftFinish(id))
        }
        val queue = pending[level] ?: return
        var budget = PER_TICK
        var writes = WRITES_PER_TICK
        val charge = { count: Int -> writes -= count }
        val rejected = Rejections()
        while (queue.isNotEmpty() && budget > 0 && writes >= 2) {
            val job = queue.removeFirst()
            if (level.gameTime > job.until || !job.valid(level)) {
                retire(level, job)
                continue
            }
            var share = minOf(512, budget)
            while (job.busy && share > 0 && writes >= 2 && job.valid(level)) {
                // Open the entire seam before going deeper. A veto seals
                // this column, including all of the rock underneath it.
                if (job.faults.isNotEmpty() && (job.dig || job.rows.isEmpty() || job.faults.first().first().sever)) {
                    val column = job.faults.first()
                    val cost = column.first().cost
                    if (cost > budget || 2 * cost > writes) {
                        budget = 0
                        break
                    }
                    job.faults.removeFirst()
                    val part = column.removeFirst()
                    if (RiftMove.fracture(level, job, part, charge)) {
                        if (column.isNotEmpty()) job.faults.addLast(column)
                    } else rejected.column(job, part, column)
                    share -= cost
                    budget -= cost
                    job.dig = false
                    continue
                }
                val row = job.rows.first()
                val cost = row.sumOf { it.cost }
                val maxWrites = row.size + 1 + 2 * (cost - row.size)
                if (cost > budget || 2 * maxWrites > writes) {
                    budget = 0
                    break
                }
                job.rows.removeFirst()
                budget -= cost
                share -= cost
                if (RiftMove.commit(level, job, row, charge) == 0) rejected.row(job, row)
                job.dig = true
            }
            if (job.busy && job.valid(level)) queue.addLast(job)
            else retire(level, job)
        }
        rejected.send(level)
        if (queue.isEmpty()) pending.remove(level)
    }
}
