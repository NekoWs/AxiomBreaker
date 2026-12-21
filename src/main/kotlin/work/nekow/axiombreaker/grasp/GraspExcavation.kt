package work.nekow.axiombreaker.grasp

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.Stasis
import java.util.BitSet
import kotlin.math.abs

/** Destruction travels outwards through already tracked chunk sections.
 * Only one small batch owns block snapshots at a time. */
internal object GraspExcavation {
    private const val MAX_PENDING = 4
    private const val PER_TICK = 49152
    private const val BUDGET_NANOS = 32_000_000L
    private const val SLICE = 8
    private const val ATOMIC_RADIUS = 16.0
    private const val DEPTH_SCALE = .84
    private val pending = mutableMapOf<ServerLevel, ArrayDeque<Job>>()

    /** Broad asymmetric lobes and shorter corrugations break the silhouette.
     * Evaluate the expensive profile only in the outer shell. The nominal
     * radius remains a hard bound for permission and chunk checks. */
    fun contains(dx: Double, dy: Double, dz: Double, radius: Double): Boolean {
        val h = if (dy < 0) dy / DEPTH_SCALE else dy
        val d2 = dx * dx + h * h + dz * dz
        val r2 = radius * radius
        if (d2 > r2) return false
        if (d2 <= .64 * r2) return true
        val x = dx / radius
        val z = dz / radius
        val y = h / radius
        val edge = .9 + .049 * kotlin.math.sin(x * 5.4 + y * 3.7 + z * 2.3) +
            .029 * kotlin.math.sin(z * 9.8 - x * 6.1 + y * 7.6) +
            .014 * kotlin.math.sin(y * 21.0 + z * 24.3 + x * 14.6) +
            .008 * kotlin.math.sin(1.81 * dx - 2.14 * dy + 2.27 * dz)
        return d2 <= r2 * edge * edge
    }

    private class Piece(val x: Int, val y: Int, val z: Int, val section: Int, val priority: Double)

    private class Job(val grip: GraspGrip, val center: Vec3, val radius: Double, var shot: GraspShot?,
                      private val hit: BlockPos?) {
        val due = shot?.detonationTick(grip.level.gameTime) ?: grip.level.gameTime
        private val player = grip.player
        private val radiusSquared = radius * radius

        val pieces = ArrayDeque<Piece>()
        private val edits = Long2ObjectOpenHashMap<BitSet>()

        // A slow shock front must never collect a block placed after the
        // shot. A bit per changed position also covers same-block rebuilds.
        fun protect(pos: BlockPos) {
            if (pos.distToCenterSqr(center) > (radius + 2) * (radius + 2)) return
            edits.getOrPut(SectionPos.asLong(pos)) { BitSet(4096) }
                .set(SectionPos.sectionRelativePos(pos).toInt())
        }

        private fun original(pos: BlockPos) = edits.get(SectionPos.asLong(pos))
            ?.get(SectionPos.sectionRelativePos(pos).toInt()) != true

        init {
            val candidates = ArrayList<Piece>()
            if ((radius > ATOMIC_RADIUS || shot == null) && shot?.impact != false) for (chunk in grip.sight.loaded) {
                val x = chunk.pos.x shl 4
                val z = chunk.pos.z shl 4
                val dx = distanceToSpan(center.x, x, 16)
                val dz = distanceToSpan(center.z, z, 16)
                if (dx * dx + dz * dz > radiusSquared) continue
                for ((index, section) in chunk.sections.withIndex()) {
                    if (section.hasOnlyAir()) continue
                    val base = chunk.getSectionYFromSectionIndex(index) shl 4
                    for (y in base until base + 16 step SLICE) {
                        val dy = distanceToSpan(center.y, y, SLICE)
                        val vertical = if (y + SLICE <= center.y) dy / DEPTH_SCALE else dy
                        if (dx * dx + dz * dz + vertical * vertical > radiusSquared) continue
                        // Open the near-surface region first, then widen and deepen.
                        val height = y + SLICE * .5 - center.y
                        val horizontal = dx * dx + dz * dz
                        val priority = horizontal * .08 + height * height * (if (height < 0) 8.0 else .7)
                        candidates.add(Piece(x, y, z, index, priority))
                    }
                }
            }
            pieces.addAll(candidates.sortedBy(Piece::priority))
        }

        fun valid(level: ServerLevel): Boolean =
            GraspTerrain.permitted(player, level) && !Stasis.held(player) &&
                player.eyePosition.distanceToSqr(center) <= 320.0 * 320.0 &&
                (shot == null || hit == null || grip.sight.valid(hit))

        fun step(level: ServerLevel) {
            val projectile = shot
            if (projectile != null) {
                GraspStrike.detonate(grip, projectile) { valid(level) }
                if (projectile.impact && radius <= ATOMIC_RADIUS && valid(level))
                    GraspTerrain.crater(grip, center, radius, ::original) { valid(level) }
                shot = null
                if (pieces.isEmpty() || !valid(level)) return
            }
            val piece = pieces.removeFirst()
            val origin = BlockPos(piece.x, piece.y, piece.z)
            if (!grip.sight.valid(origin)) return
            val chunk = grip.sight.chunk(piece.x, piece.z) ?: return
            val section = chunk.getSection(piece.section)
            if (section.hasOnlyAir()) return
            val data = GraspData.existing(level)
            val cells = linkedMapOf<BlockPos, BlockState>()
            val pos = BlockPos.MutableBlockPos()
            for (y in piece.y + SLICE - 1 downTo piece.y) {
                val delta = y + .5 - center.y
                for (x in piece.x until piece.x + 16) for (z in piece.z until piece.z + 16) {
                    val dx = x + .5 - center.x
                    val dz = z + .5 - center.z
                    if (!contains(dx, delta, dz, radius)) continue
                    val state = section.getBlockState(x and 15, y and 15, z and 15)
                    if (state.isAir) continue
                    pos.set(x, y, z)
                    if (!original(pos) || !level.isInWorldBounds(pos) || data?.marked(pos) == true ||
                        !GraspTerrain.excavatable(player, pos, state)) continue
                    cells[pos.immutable()] = state
                }
            }
            if (cells.isNotEmpty()) GraspTerrain.excavate(grip, center, radius, cells, ::original) {
                valid(level)
            }
        }
    }

    private fun distanceToSpan(point: Double, start: Int, length: Int): Double =
        abs(point - point.coerceIn(start + .5, start + length - .5))

    fun available(level: ServerLevel) = (pending[level]?.count { it.valid(level) } ?: 0) < MAX_PENDING

    fun changed(level: ServerLevel, pos: BlockPos) {
        pending[level]?.forEach { it.protect(pos) }
    }

    fun submit(grip: GraspGrip, center: Vec3, radius: Double, shot: GraspShot? = null,
               hit: BlockPos? = if (shot?.impact == true) BlockPos.containing(center) else null) {
        if (!radius.isFinite() || radius < 8.0) return
        val level = grip.level
        val queue = pending.getOrPut(level) { ArrayDeque() }
        queue.removeAll { !it.valid(level) }
        if (queue.size >= MAX_PENDING) return
        val job = Job(grip, center, radius, shot, hit)
        if (job.valid(level) && (shot != null || job.pieces.isNotEmpty())) queue.addLast(job)
        if (queue.isEmpty()) pending.remove(level)
    }

    fun advance(level: ServerLevel, now: Long = level.gameTime) {
        val queue = pending[level] ?: return
        val deadline = System.nanoTime() + BUDGET_NANOS
        var budget = PER_TICK
        var waiting = 0
        while (waiting < queue.size && budget > 0 && System.nanoTime() < deadline) {
            val job = queue.first()
            if (!job.valid(level)) {
                queue.removeFirst()
                continue
            }
            if (job.due > now) {
                queue.addLast(queue.removeFirst())
                waiting++
                continue
            }
            waiting = 0
            job.step(level)
            queue.removeFirst()
            budget -= 16 * 16 * SLICE
            if (job.pieces.isNotEmpty() && job.valid(level)) queue.addLast(job)
        }
        if (queue.isEmpty()) pending.remove(level)
    }

    fun clear() = pending.clear()
}
