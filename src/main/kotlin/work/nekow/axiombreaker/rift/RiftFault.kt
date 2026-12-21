package work.nekow.axiombreaker.rift

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import kotlin.math.*

/** Trace the intersection of the cutting plane and the loaded terrain's
 * surface. Each cross-section discovers its own height, then widens only
 * around the intersection. Nothing below the surface is sampled here. */
internal object RiftFault {
    private const val MAX_COLUMNS = 6500
    private const val MAX_QUERIES = 16000
    private const val SAFE_RADIUS = 2.0

    fun trace(cut: RiftPlane, top: (Int, Int) -> Int?, emit: (BlockPos, Int) -> Unit) {
        val n = cut.normal
        val eye = cut.eye
        val horizontal = hypot(n.x, n.z)
        // A nearly horizontal plane cannot produce a stable ground fault.
        if (horizontal < .10) return

        // The horizontal intersection tangent is perpendicular to the
        // horizontal normal. Solve on the dominant normal axis so the
        // centre advances by no more than one column per section.
        val acrossX = abs(n.x) >= abs(n.z)
        val across = if (acrossX) n.x else n.z
        val along = if (acrossX) n.z else n.x
        val eyeAcross = if (acrossX) eye.x else eye.z
        val eyeAlong = if (acrossX) eye.z else eye.x
        val origin = floor(eyeAlong).toInt()
        val radius = ceil(cut.reach).toInt()
        var columns = 0
        var queries = 0

        fun section(row: Int, previous: Int?): Int? {
            if (columns >= MAX_COLUMNS || queries >= MAX_QUERIES) return null
            val u = row + .5 - eyeAlong
            fun expected(height: Double) = eyeAcross - (along * u + n.y * (height - eye.y)) / across - .5
            val flat = expected(eye.y - 1.62).roundToInt()
            val heights = mutableMapOf<Int, Int?>()
            fun height(col: Int): Int? {
                if (abs(col + .5 - eyeAcross) > cut.reach || queries >= MAX_QUERIES) return null
                if (heights.containsKey(col)) return heights[col]
                queries++
                val y = if (acrossX) top(col, row) else top(row, col)
                heights[col] = y
                return y
            }
            fun point(col: Int, y: Int) = if (acrossX) Vec3(col + .5, y + 1.0, row + .5)
                else Vec3(row + .5, y + 1.0, col + .5)
            fun applies(col: Int, y: Int): Boolean {
                val delta = point(col, y).subtract(eye)
                val distance = hypot(delta.x, delta.z)
                val z = delta.dot(cut.forward)
                return distance >= SAFE_RADIUS && z >= RiftPlane.NEAR && cut.contains(delta, .6)
            }

            // Follow the neighbouring cross-section first. Falling back
            // to the flat-ground solution permits re-entry after gaps in
            // loaded terrain. Bound corrections on jagged mountains.
            var best: Int? = null
            var error = Double.POSITIVE_INFINITY
            for (seed in listOfNotNull(previous, flat).distinct()) {
                var col = seed
                for (step in 0..4) {
                    val h = height(col) ?: break
                    val target = expected(h + 1.0)
                    val miss = abs(target - col)
                    if (miss < error && applies(col, h)) {
                        error = miss
                        best = col
                    }
                    if (miss <= .65) break
                    val next = target.roundToInt()
                    if (next == col || heights.containsKey(next)) break
                    col = next
                }
                if (error <= .65) break
            }
            val center = best ?: return null
            // On steps and ridges, allow a small gap between the exact
            // surface intersection and its nearest block column.
            if (error > 1.1) return null

            val edge = 2.6 + .55 * sin(row * .27) + .28 * sin(row * 1.37)
            val core = 13.0 + 2.6 * sin(row * .19) + .9 * sin(row * 1.7)
            val skew = .38 * sin(row * .61)
            // Correct for diagonal sections: measured width remains close
            // to the perpendicular width regardless of grid orientation.
            val perpendicular = abs(across) / horizontal
            for (offset in -4..4) {
                if (columns >= MAX_COLUMNS) break
                val distance = abs(offset * perpendicular - skew)
                if (distance > edge + .2) continue
                val col = center + offset
                val y = height(col) ?: continue
                if (!applies(col, y) || abs(expected(y + 1.0) - col) * perpendicular > edge + 1.1) continue
                val profile = max(.0, 1 - distance / (edge + .25))
                val depth = (1.0 + core * profile.pow(1.5)).roundToInt().coerceAtMost(16)
                emit(if (acrossX) BlockPos(col, y, row) else BlockPos(row, y, col), depth)
                columns++
            }
            return center
        }

        // Interleave both directions, beginning at the caster. The budget
        // protects the near part of each fault even on very wide sweeps.
        var positive = section(origin, null)
        var negative = positive
        for (i in 1..radius) {
            if (columns >= MAX_COLUMNS || queries >= MAX_QUERIES) break
            positive = section(origin + i, positive)
            negative = section(origin - i, negative)
        }
    }
}
