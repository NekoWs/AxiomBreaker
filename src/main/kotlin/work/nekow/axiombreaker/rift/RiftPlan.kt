package work.nekow.axiombreaker.rift

import it.unimi.dsi.fastutil.longs.LongArrayList
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.rift.RiftTerrain.Part
import work.nekow.axiombreaker.rift.RiftTerrain.Slice
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/** Intersect the blade with loaded sections. The same volume cuts a cliff,
 * a submerged gallery or solid rock regardless of which way the player looks. */
internal class RiftPlan(private val cut: RiftPlane) {
    private val n = cut.normal
    private val eye = cut.eye
    private val axis = Direction.Axis.entries.maxBy { abs(n.get(it)) }
    private val u = if (axis == Direction.Axis.X) Direction.Axis.Y else Direction.Axis.X
    private val v = if (axis == Direction.Axis.Z) Direction.Axis.Y else Direction.Axis.Z
    private val slopeU = n.get(u) / n.get(axis)
    private val slopeV = n.get(v) / n.get(axis)
    private val thickness = HALF_WIDTH / abs(n.get(axis))

    /** Solve the two faces along the dominant axis in each 16³ section.
     * Section bounds are inclusive, so no voxel can belong to two spans. */
    inline fun visit(x0: Int, y0: Int, z0: Int, accept: (Int, Int, Int, Int) -> Unit) {
        val center = BlockPos(x0 + 8, y0 + 8, z0 + 8)
        val delta = Vec3.atLowerCornerOf(center).subtract(eye)
        // 14 encloses the whole section, including its farthest corner.
        if (abs(delta.dot(n)) > 14 + HALF_WIDTH || delta.lengthSqr() > (cut.reach + 14) * (cut.reach + 14)) return
        val far = delta.dot(cut.forward) + 14
        if (far < RiftPlane.NEAR || abs(delta.dot(cut.along)) > far * RiftPlane.SPREAD + 14) return
        val baseU = center.get(u) - 8
        val baseV = center.get(v) - 8
        val baseK = center.get(axis) - 8
        for (i in baseU until baseU + 16) {
            val origin = eye.get(axis) - (i + .5 - eye.get(u)) * slopeU
            for (j in baseV until baseV + 16) {
                val cross = origin - (j + .5 - eye.get(v)) * slopeV
                val first = maxOf(baseK, ceil(cross - .5 - thickness).toInt())
                val last = minOf(baseK + 15, floor(cross - .5 + thickness).toInt())
                for (k in first..last) {
                    val x = if (axis == Direction.Axis.X) k else i
                    val y = when (axis) {
                        Direction.Axis.X -> i
                        Direction.Axis.Y -> k
                        Direction.Axis.Z -> j
                    }
                    val z = if (axis == Direction.Axis.Z) k else j
                    val dx = x + .5 - eye.x
                    val dy = y + .5 - eye.y
                    val dz = z + .5 - eye.z
                    if (!cut.contains(dx, dy, dz)) continue
                    // Keep the centre line deep even in a full mountainside.
                    // The edges taper first if a dense cut fills the budget.
                    val offset = if (k == floor(cross).toInt()) 0.0 else abs((k + .5 - cross) * n.get(axis))
                    val distance = sqrt(dx * dx + dy * dy + dz * dz)
                    accept(x, y, z, (distance * (1.0 + offset)).toInt())
                }
            }
        }
    }

    fun collect(level: ServerLevel, job: Slice) {
        val bands = Array(ceil((cut.reach + 1) * (1 + HALF_WIDTH)).toInt()) { LongArrayList() }
        for (chunk in job.sight.loaded) {
            for ((index, section) in chunk.sections.withIndex()) {
                if (section.hasOnlyAir()) continue
                visit(chunk.pos.x shl 4, chunk.getSectionYFromSectionIndex(index) shl 4, chunk.pos.z shl 4) { x, y, z, band ->
                    if (!section.getBlockState(x and 15, y and 15, z and 15).isAir)
                        bands[band].add(BlockPos.asLong(x, y, z))
                }
            }
        }
        for (band in bands) {
            val positions = band.iterator()
            while (positions.hasNext()) {
                val pos = BlockPos.of(positions.nextLong())
                if (!level.isInWorldBounds(pos)) continue
                val state = job.sight.chunk(pos.x, pos.z)?.getBlockState(pos) ?: continue
                if (!RiftBreak.breakable(level, pos, state)) continue
                job.blocks.add(Part(pos, state, if (state.hasBlockEntity()) level.getBlockEntity(pos) else null))
                if (job.blocks.size == MAX_BLOCKS) return
            }
        }
    }

    companion object {
        const val HALF_WIDTH = 1.9
        const val MAX_BLOCKS = 131_072
    }
}
