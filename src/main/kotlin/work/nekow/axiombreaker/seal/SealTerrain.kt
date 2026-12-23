package work.nekow.axiombreaker.seal

import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.serialization.Codec
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.flag.FeatureFlagSet
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.gamerules.GameRule
import net.minecraft.world.level.gamerules.GameRuleCategory
import net.minecraft.world.level.gamerules.GameRuleType
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.tick.LevelTickEvent
import net.neoforged.neoforge.registries.DeferredRegister
import work.nekow.axiombreaker.rift.BreakJob
import work.nekow.axiombreaker.rift.RiftBreak
import work.nekow.axiombreaker.rift.RiftSight
import work.nekow.axiombreaker.rift.RiftTerrain
import java.util.function.Supplier
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Two-stage apocalyptic terrain destruction for Heaven's Decree · Seal:
 * 1) Initial slam carves a deceptively narrow deep shaft (0.26R), leaving the surrounding
 *    2R landscape outwardly intact for 0.8 seconds.
 * 2) Planetary core eruption unleashes an inside-out seismic peeling vibration wave across
 *    the entire 2× radius (up to 160 blocks wide!). Each concentric ring unlocks only as
 *    the shockwave front reaches it: the upper crust peels open immediately on the wave
 *    crest while the abyssal blackstone-and-gold crater hollows out right behind it. */
internal object SealTerrain {
    private val rules = DeferredRegister.create(Registries.GAME_RULE, "axiombreaker")
    val enabled = rules.register("seal_break_blocks", Supplier {
        GameRule(
            GameRuleCategory.PLAYER, GameRuleType.BOOL, BoolArgumentType.bool(),
            { visitor, rule -> visitor.visitBoolean(rule) }, Codec.BOOL, { if (it) 1 else 0 },
            false, FeatureFlagSet.of(),
        )
    })

    const val MAX_BLOCKS = 900_000
    private const val MAX_PENDING = 6
    private const val PER_TICK = 28_000
    private const val BUDGET_NANOS = 45_000_000L
    private const val LIFETIME = 800L
    private const val CRUST_LAYERS = 4

    private val air = Blocks.AIR.defaultBlockState()
    private val blackstone = Blocks.POLISHED_BLACKSTONE.defaultBlockState()
    private val roughBlackstone = Blocks.BLACKSTONE.defaultBlockState()
    private val gold = Blocks.GOLD_BLOCK.defaultBlockState()
    private val magma = Blocks.MAGMA_BLOCK.defaultBlockState()

    internal data class Cell(val part: RiftTerrain.Part, val after: BlockState)

    internal class Job(
        override val caster: ServerPlayer,
        val hand: InteractionHand,
        val staff: ItemStack,
        override val sight: RiftSight,
        val radius: Double,
        val maxRing: Int,
    ) : BreakJob {
        /** Upper surface crust per radial ring — peels open immediately on the shockwave crest. */
        val crest = Array(maxRing + 1) { ArrayDeque<Cell>() }
        /** Deeper excavation & floor inscription per radial ring — hollows out right behind the crest. */
        val deep = Array(maxRing + 1) { ArrayDeque<Cell>() }
        val waveDuration = if (radius > 0.0) SealShape.waveDuration(radius) else 0.0
        var waveAge = 0
        var crestCursor = 0
        var deepCursor = 0
        var totalPlanned = 0
        val busy get() = crestCursor <= maxRing || deepCursor <= maxRing
        val until = caster.level().gameTime + LIFETIME
        private val slot = caster.inventory.selectedSlot
        private val main = caster.mainHandItem

        override fun valid(level: ServerLevel) = permitted(caster, level) &&
            caster.inventory.selectedSlot == slot &&
            caster.mainHandItem === main &&
            caster.getItemInHand(hand) === staff

        fun addCrest(ring: Int, cell: Cell): Boolean {
            if (totalPlanned >= MAX_BLOCKS) return false
            crest[ring.coerceIn(0, maxRing)].addLast(cell)
            totalPlanned++
            return true
        }

        fun addDeep(ring: Int, cell: Cell): Boolean {
            if (totalPlanned >= MAX_BLOCKS) return false
            deep[ring.coerceIn(0, maxRing)].addLast(cell)
            totalPlanned++
            return true
        }

        fun trimCursors() {
            while (crestCursor <= maxRing && crest[crestCursor].isEmpty()) crestCursor++
            while (deepCursor <= maxRing && deep[deepCursor].isEmpty()) deepCursor++
        }
    }

    private val pending = mutableMapOf<ServerLevel, ArrayDeque<Job>>()

    fun register(bus: IEventBus) {
        rules.register(bus)
        NeoForge.EVENT_BUS.addListener(LevelTickEvent.Post::class.java) { event ->
            val level = event.level as? ServerLevel ?: return@addListener
            SealStaff.advance(level)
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

    /** Stage 1 (IMPACT_TICKS): narrow deep shaft at center so surrounding 2R terrain looks intact. */
    fun planInitial(
        caster: ServerPlayer,
        hand: InteractionHand,
        staff: ItemStack,
        center: Vec3,
        radius: Double,
        yawPhase: Double,
        sight: RiftSight = RiftSight(caster),
    ): Job? {
        val level = caster.level()
        if (!available(caster, level)) return null
        val job = Job(caster, hand, staff, sight, radius = 0.0, maxRing = 0)
        val smallR = SealShape.initialRadius(radius)
        val surfaceY = floor(center.y).toInt()
        val topY = min(level.maxY, surfaceY + ceil(smallR).toInt() + 4)
        val minY = level.minY
        val x0 = floor(center.x - smallR - 1.0).toInt()
        val x1 = ceil(center.x + smallR + 1.0).toInt()
        val z0 = floor(center.z - smallR - 1.0).toInt()
        val z1 = ceil(center.z + smallR + 1.0).toInt()

        for (x in x0..x1) {
            val dx = x + 0.5 - center.x
            for (z in z0..z1) {
                val dz = z + 0.5 - center.z
                if (!SealShape.inside(dx, dz, smallR)) continue
                val chunk = job.sight.chunk(x, z) ?: continue
                val u = hypot(dx, dz) / smallR
                val localDepth = max(3, ceil(0.45 * SealShape.depth(dx, dz, radius, yawPhase) * (1.0 - 0.55 * u)).toInt())
                val bottomY = max(minY, surfaceY - localDepth)
                for (y in topY downTo bottomY) {
                    val pos = BlockPos(x, y, z)
                    val state = chunk.getBlockState(pos)
                    if (state.isAir || !RiftBreak.breakable(level, pos, state)) continue
                    val entity = if (state.hasBlockEntity()) level.getBlockEntity(pos) else null
                    job.addCrest(0, Cell(RiftTerrain.Part(pos, state, entity), air))
                }
                val floorY = surfaceY - localDepth - 1
                if (floorY in minY..level.maxY) {
                    val pos = BlockPos(x, floorY, z)
                    val state = chunk.getBlockState(pos)
                    if (state.isSolidRender && !state.hasBlockEntity() && RiftBreak.breakable(level, pos, state)) {
                        val after = if (u <= 0.45) gold else magma
                        if (state !== after) job.addDeep(0, Cell(RiftTerrain.Part(pos, state, null), after))
                    }
                }
            }
        }
        job.trimCursors()
        return job.takeIf { it.totalPlanned > 0 }
    }

    fun plan(
        caster: ServerPlayer,
        hand: InteractionHand,
        staff: ItemStack,
        center: Vec3,
        radius: Double,
        yawPhase: Double,
        sight: RiftSight = RiftSight(caster),
    ): Job? = planEruption(caster, hand, staff, center, radius, yawPhase, sight)

    /** Stage 2 (ERUPT_TICKS): inside-out seismic peeling shockwave across 2× radius.
     * Plans columns into concentric 1-block radial rings, separating surface crust from deep
     * excavation so the surface visibly peels open in lockstep with the advancing vibration wave! */
    fun planEruption(
        caster: ServerPlayer,
        hand: InteractionHand,
        staff: ItemStack,
        center: Vec3,
        radius: Double,
        yawPhase: Double,
        sight: RiftSight = RiftSight(caster),
    ): Job? {
        val level = caster.level()
        if (!available(caster, level)) return null
        val surfaceY = floor(center.y).toInt()
        val innerTopY = min(level.maxY, surfaceY + SealShape.above(radius))
        val minY = level.minY
        val maxOuter = SealShape.blastRadius(radius) * 1.06
        val maxRing = ceil(maxOuter).toInt()
        val job = Job(caster, hand, staff, sight, radius, maxRing)

        val x0 = floor(center.x - maxOuter - 1.0).toInt()
        val x1 = ceil(center.x + maxOuter + 1.0).toInt()
        val z0 = floor(center.z - maxOuter - 1.0).toInt()
        val z1 = ceil(center.z + maxOuter + 1.0).toInt()

        val ringCols = Array(maxRing + 1) { ColList() }
        for (x in x0..x1) {
            val dx = x + 0.5 - center.x
            for (z in z0..z1) {
                val dz = z + 0.5 - center.z
                val d = hypot(dx, dz)
                if (d > maxOuter) continue
                if (d > radius && d > SealShape.outerEdgeRadius(dx, dz, radius, yawPhase)) continue
                if (job.sight.chunk(x, z) == null) continue
                val ring = floor(d).toInt().coerceIn(0, maxRing)
                ringCols[ring].add(x, z)
            }
        }

        outer@ for (ring in 0..maxRing) {
            val cols = ringCols[ring]
            for (i in 0 until cols.size) {
                val x = cols.xs[i]
                val z = cols.zs[i]
                val chunk = job.sight.chunk(x, z) ?: continue
                val dx = x + 0.5 - center.x
                val dz = z + 0.5 - center.z
                val d = hypot(dx, dz)
                val inCore = d <= radius

                val depth = if (inCore) SealShape.depth(dx, dz, radius, yawPhase)
                else SealShape.outerBlastDepth(dx, dz, radius, yawPhase)
                if (depth <= 0) continue

                val colTop = if (inCore) innerTopY else {
                    val edge = SealShape.outerEdgeRadius(dx, dz, radius, yawPhase)
                    val taper = 1.0 - ((d - radius) / max(1.0, edge - radius)).coerceIn(0.0, 1.0)
                    min(level.maxY, surfaceY + ceil(taper * SealShape.above(radius)).toInt() + 6)
                }
                val bottomY = max(minY, surfaceY - depth)

                var crustRemaining = CRUST_LAYERS
                var y = colTop
                while (y >= bottomY) {
                    val secIdx = chunk.getSectionIndex(y)
                    if (secIdx in chunk.sections.indices && chunk.getSection(secIdx).hasOnlyAir()) {
                        y = (y and -16) - 1
                        continue
                    }
                    val pos = BlockPos(x, y, z)
                    val state = chunk.getBlockState(pos)
                    if (!state.isAir && RiftBreak.breakable(level, pos, state)) {
                        val entity = if (state.hasBlockEntity()) level.getBlockEntity(pos) else null
                        val cell = Cell(RiftTerrain.Part(pos, state, entity), air)
                        val added = if (crustRemaining > 0) {
                            crustRemaining--
                            job.addCrest(ring, cell)
                        } else {
                            job.addDeep(ring, cell)
                        }
                        if (!added) break@outer
                    }
                    y--
                }

                // Inscribe the abyssal core floor (polished blackstone + gold grooves/eye) and scorch
                // fractured fault veins on the exposed outer 2R explosion basin floor!
                val floorY = surfaceY - depth - 1
                if (floorY in minY..level.maxY) {
                    val pos = BlockPos(x, floorY, z)
                    val state = chunk.getBlockState(pos)
                    if (state.isSolidRender && !state.hasBlockEntity() && RiftBreak.breakable(level, pos, state)) {
                        val after = if (inCore) {
                            if (SealShape.isGroove(dx, dz, radius, yawPhase)) gold else blackstone
                        } else {
                            val hash = ((x * 73856093) xor (z * 19349663)) and 31
                            val u = (d - radius) / max(1.0, radius)
                            when {
                                hash == 0 && u < 0.72 -> magma
                                hash < 11 && u < 0.85 -> roughBlackstone
                                hash < 15 && u < 0.55 -> blackstone
                                else -> null
                            }
                        }
                        if (after != null && state !== after) {
                            if (!job.addDeep(ring, Cell(RiftTerrain.Part(pos, state, null), after))) break@outer
                        }
                    }
                }
            }
        }
        job.trimCursors()
        return job.takeIf { it.totalPlanned > 0 }
    }

    fun submit(level: ServerLevel, job: Job) {
        if (job.valid(level) && available(job.caster, level)) {
            pending.getOrPut(level) { ArrayDeque() }.addLast(job)
        }
    }

    fun advance(level: ServerLevel) {
        val queue = pending[level] ?: return
        val deadline = System.nanoTime() + BUDGET_NANOS
        var budget = PER_TICK
        val activeJobs = queue.size
        repeat(activeJobs) {
            if (queue.isEmpty()) return@repeat
            val job = queue.removeFirst()
            if (level.gameTime > job.until || !job.valid(level)) return@repeat
            job.waveAge++
            val unlockedRing = if (job.radius <= 0.0 || job.waveAge > ceil(job.waveDuration).toInt() + 2) {
                job.maxRing
            } else {
                ceil(SealShape.waveFront(job.waveAge.toDouble(), job.radius)).toInt().coerceIn(0, job.maxRing)
            }

            // Priority 1: peel the surface crust on every ring reached by the seismic shockwave crest!
            var r = job.crestCursor
            while (r <= unlockedRing && budget > 0 && job.valid(level) && System.nanoTime() < deadline) {
                val ringQueue = job.crest[r]
                while (ringQueue.isNotEmpty() && budget > 0 && job.valid(level) && System.nanoTime() < deadline) {
                    val cell = ringQueue.removeFirst()
                    RiftBreak.remove(level, job, cell.part, cell.after)
                    budget--
                }
                if (ringQueue.isEmpty()) r++ else break
            }
            // Priority 2: hollow out the deeper abyss & inscribe blackstone/gold right behind the crest!
            var d = job.deepCursor
            val deepLimit = if (job.radius > 0.0 && unlockedRing < job.maxRing) max(0, unlockedRing - 1) else unlockedRing
            while (d <= deepLimit && budget > 0 && job.valid(level) && System.nanoTime() < deadline) {
                val ringQueue = job.deep[d]
                while (ringQueue.isNotEmpty() && budget > 0 && job.valid(level) && System.nanoTime() < deadline) {
                    val cell = ringQueue.removeFirst()
                    RiftBreak.remove(level, job, cell.part, cell.after)
                    budget--
                }
                if (ringQueue.isEmpty()) d++ else break
            }
            job.trimCursors()
            if (job.busy && job.valid(level)) queue.addLast(job)
        }
        if (queue.isEmpty()) pending.remove(level)
    }

    private class ColList {
        var xs = IntArray(16)
        var zs = IntArray(16)
        var size = 0

        fun add(x: Int, z: Int) {
            if (size == xs.size) {
                xs = xs.copyOf(size * 2)
                zs = zs.copyOf(size * 2)
            }
            xs[size] = x
            zs[size] = z
            size++
        }
    }
}
