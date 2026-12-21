package work.nekow.axiombreaker.rift

import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/** Two sight rays define a fan with its vertex at the caster's eyes. Within
 * the fan's angular limit a reversed stroke sweeps the same blocks in reverse. */
internal class RiftPlane private constructor(
    val eye: Vec3, val forward: Vec3, val along: Vec3, val slope: Double,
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

    fun offset(x: Double, y: Double, z: Double): Vec3 =
        along.scale(x).add(normal.scale(y)).add(forward.scale(z))

    // Minecraft's quantised sin/cos can tilt the bisector of a symmetric
    // stroke. Include block centres on both edges and the last half-voxel
    // of normal displacement at radius 56. Entities supply their own extent.
    fun contains(delta: Vec3, padding: Double = 1.0 / 256): Boolean {
        val z = delta.dot(forward)
        return z + padding >= NEAR && delta.lengthSqr() <= (RANGE + padding) * (RANGE + padding) &&
            abs(delta.dot(along)) <= z * SPREAD + padding
    }

    fun hits(box: AABB): Boolean {
        val delta = box.center.subtract(eye)
        val halfWidth = .5 * (abs(normal.x) * box.xsize + abs(normal.y) * box.ysize + abs(normal.z) * box.zsize)
        return abs(delta.dot(normal)) <= halfWidth + .42 &&
            contains(delta, maxOf(box.xsize, box.ysize, box.zsize) * .5)
    }

    companion object {
        const val NEAR = 2.0
        const val RANGE = 56.0
        const val SPREAD = 1.75
        private val threshold = cos(Math.toRadians(1.5))

        fun between(eye: Vec3, start: Vec3, end: Vec3): RiftPlane? {
            val a = start.normalize()
            val b = end.normalize()
            val dot = a.dot(b)
            if (dot !in -.99999..threshold || a.lengthSqr() < .99 || b.lengthSqr() < .99) return null
            val halfSlope = sqrt((1 - dot) / (1 + dot))
            if (halfSlope <= SPREAD) {
                return RiftPlane(eye, a.add(b).normalize(), b.subtract(a).normalize(), halfSlope)
            }
            // Beyond the field of view keep the final ray under the crosshair.
            val back = a.subtract(b.scale(dot)).normalize()
            val forward = b.add(back.scale(SPREAD)).normalize()
            return RiftPlane(eye, forward, b.scale(SPREAD).subtract(back).normalize(), SPREAD)
        }
    }
}
