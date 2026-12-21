package work.nekow.axiombreaker.rift

import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sqrt

/** Two sight rays define a fan with its vertex at the caster's eyes. Within
 * the fan's angular limit a reversed stroke sweeps the same blocks in reverse. */
internal class RiftPlane private constructor(
    val eye: Vec3, val forward: Vec3, val along: Vec3, val slope: Double, val reach: Double,
    startPitch: Double, endPitch: Double,
) {
    val normal = along.cross(forward)
    val tension = (slope / .19).coerceAtMost(1.0)
    // Pick the upper bank (a consistent world side for vertical cuts).
    // Both the lens and the terrain must agree which side leads.
    val reverseBank = when {
        abs(normal.y) > .12 -> normal.y < .0
        abs(normal.x) > abs(normal.z) -> normal.x < .0
        else -> normal.z < .0
    }
    val reverseLift = along.y < -.68
    // A diagonal edge crossing the horizon is still a slash at a wall.
    // Use the actual endpoint pitches: normalising a wide arc's midpoint
    // can amplify a tiny downward tilt into a steep dive.
    // Measure verticality relative to the view. Looking straight down
    // also makes the world-space cutting plane nearly vertical.
    val upright = abs(normal.y) < .12 * forward.horizontalDistance()
    val pitch = (startPitch + endPitch) * .5
    val sweepsGround = !upright && pitch >= 6.0 && minOf(startPitch, endPitch) >= -1.5
    val dipsDown = maxOf(startPitch, endPitch) >= 6.0

    fun offset(x: Double, y: Double, z: Double): Vec3 =
        along.scale(x).add(normal.scale(y)).add(forward.scale(z))

    // Minecraft's quantised sin/cos can tilt the bisector of a symmetric
    // stroke. Include block centres on both edges and the last half-voxel
    // of normal displacement at the range limit. Entities supply their own extent.
    fun contains(delta: Vec3, padding: Double = 1.0 / 256) = contains(delta.x, delta.y, delta.z, padding)

    fun contains(dx: Double, dy: Double, dz: Double, padding: Double = 1.0 / 256): Boolean {
        val depth = dx * forward.x + dy * forward.y + dz * forward.z
        return depth + padding >= NEAR && dx * dx + dy * dy + dz * dz <= (reach + padding) * (reach + padding) &&
            abs(dx * along.x + dy * along.y + dz * along.z) <= depth * SPREAD + padding
    }

    fun hits(box: AABB): Boolean {
        val delta = box.center.subtract(eye)
        val halfWidth = .5 * (abs(normal.x) * box.xsize + abs(normal.y) * box.ysize + abs(normal.z) * box.zsize)
        return abs(delta.dot(normal)) <= halfWidth + .42 &&
            contains(delta, maxOf(box.xsize, box.ysize, box.zsize) * .5)
    }

    companion object {
        const val NEAR = .85
        const val SPREAD = 3.75
        const val MAX_REACH = 544
        private val threshold = cos(Math.toRadians(1.1))

        fun between(eye: Vec3, start: Vec3, end: Vec3, reach: Double = 256.0): RiftPlane? {
            val a = start.normalize()
            val b = end.normalize()
            val dot = a.dot(b)
            if (dot !in -.99999..threshold || a.lengthSqr() < .99 || b.lengthSqr() < .99) return null
            val from = Math.toDegrees(asin(-a.y.coerceIn(-1.0, 1.0)))
            val to = Math.toDegrees(asin(-b.y.coerceIn(-1.0, 1.0)))
            val halfSlope = sqrt((1 - dot) / (1 + dot))
            if (halfSlope <= SPREAD) {
                return RiftPlane(eye, a.add(b).normalize(), b.subtract(a).normalize(), halfSlope, reach, from, to)
            }
            // Beyond the field of view keep the final ray under the crosshair.
            val back = a.subtract(b.scale(dot)).normalize()
            val forward = b.add(back.scale(SPREAD)).normalize()
            return RiftPlane(eye, forward, b.scale(SPREAD).subtract(back).normalize(), SPREAD, reach, from, to)
        }
    }
}
