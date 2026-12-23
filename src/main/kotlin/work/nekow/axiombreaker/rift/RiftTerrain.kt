package work.nekow.axiombreaker.rift

import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.serialization.Codec
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import net.minecraft.core.BlockPos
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

/** All casts in a level share one write budget. A committed change goes
 * straight to its final position using ordinary chunk updates. */
internal object RiftTerrain {
    private val rules = DeferredRegister.create(Registries.GAME_RULE, "axiombreaker")
    val enabled = rules.register("rift_break_blocks", Supplier {
        GameRule(GameRuleCategory.PLAYER, GameRuleType.BOOL, BoolArgumentType.bool(),
            { visitor, rule -> visitor.visitBoolean(rule) }, Codec.BOOL, { if (it) 1 else 0 }, false, FeatureFlagSet.of())
    })
    const val PER_TICK = 3200
    private const val MAX_PENDING = 4
    // Every admitted cast can exhaust its budget even with four full queues.
    const val LIFETIME = (RiftPlan.MAX_BLOCKS * MAX_PENDING + PER_TICK - 1L) / PER_TICK + 10L
    private var serial = 0L

    class Part(val pos: BlockPos, val state: BlockState, val entity: BlockEntity? = null)

    internal class Slice(override val caster: ServerPlayer, val hand: InteractionHand, val staff: ItemStack) : BreakJob {
        val id = ++serial
        val previewChunks = mutableMapOf<ServerPlayer, Long2BooleanOpenHashMap>()
        override val sight = RiftSight(caster)
        val blocks = ArrayDeque<Part>()
        val busy get() = blocks.isNotEmpty()
        val until = caster.level().gameTime + LIFETIME
        // NeoForge checks the main-hand tool even for an off-hand spell.
        private val slot = caster.inventory.selectedSlot
        private val main = caster.mainHandItem
        override fun valid(level: ServerLevel) = permitted(caster, level) && caster.inventory.selectedSlot == slot &&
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
        val job = Slice(caster, caster.usedItemHand, stack)
        RiftPlan(cut).collect(level, job)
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

    private class Rejections {
        private val jobs = mutableMapOf<Slice, MutableMap<ServerPlayer, LongArrayList>>()

        fun block(job: Slice, pos: BlockPos) {
            for ((viewer, chunks) in job.previewChunks) {
                if (!chunks.get(ChunkPos.pack(pos)) || !RiftSight.tracked(viewer, pos)) continue
                jobs.getOrPut(job) { mutableMapOf() }.getOrPut(viewer) { LongArrayList() }.add(pos.asLong())
            }
        }

        fun send(level: ServerLevel) {
            for ((job, viewers) in jobs) for ((viewer, revoked) in viewers) {
                if (viewer.isRemoved || viewer.level() !== level) continue
                val sorted = revoked.toLongArray().apply { sort() }
                PacketDistributor.sendToPlayer(viewer, RiftReject(job.id, sorted))
            }
        }
    }

    fun advance(level: ServerLevel) {
        completed.remove(level)?.forEach { (viewer, id) ->
            if (!viewer.isRemoved && viewer.level() === level) PacketDistributor.sendToPlayer(viewer, RiftFinish(id))
        }
        val queue = pending[level] ?: return
        var budget = PER_TICK
        val rejected = Rejections()
        while (queue.isNotEmpty() && budget > 0) {
            val job = queue.removeFirst()
            if (level.gameTime > job.until || !job.valid(level)) {
                retire(level, job)
                continue
            }
            var share = minOf(512, budget)
            while (job.busy && share-- > 0 && job.valid(level)) {
                val part = job.blocks.removeFirst()
                if (!RiftBreak.remove(level, job, part)) rejected.block(job, part.pos)
                budget--
            }
            if (job.busy && job.valid(level)) queue.addLast(job)
            else retire(level, job)
        }
        rejected.send(level)
        if (queue.isEmpty()) pending.remove(level)
    }
}
