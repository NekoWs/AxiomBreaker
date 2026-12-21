package work.nekow.axiombreaker.grasp

import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/** Geometry sampled once at the start of the gesture. */
internal data class GraspView(val near: Double, val top: Double, val fov: Int, val far: Double = near)

/** Map the player's upward angular displacement directly to a height. */
internal object GraspPull {
    fun height(start: Float, pitch: Float, distance: Double, limit: Int, clearance: Int, view: GraspView): Double {
        if (!start.isFinite() || !pitch.isFinite() || !distance.isFinite() ||
            !view.near.isFinite() || !view.far.isFinite() || !view.top.isFinite() || limit <= 0) return .0

        val available = start.toDouble().coerceIn(-90.0, 90.0) + 90.0
        val angle = (start.toDouble() - pitch.coerceIn(-90f, 90f)).coerceIn(.0, available)
        if (angle <= .0) return .0

        // Approximately fourteen degrees to break a 32 m cut at 34 m
        // distance. Angular sensitivity grows with distance; the second
        // segment has greater leverage after the lowest voxel clears.
        val depth = clearance.coerceIn(1, limit).toDouble()
        val drag = Math.toDegrees(atan2(.26, distance.coerceAtLeast(5.0))).coerceAtLeast(.10)
        val free = drag * .37
        val breakAngle = depth * drag
        val fullAngle = breakAngle + (limit - depth) * free

        // A near-vertical starting ray may have very little rotation left.
        // Scale the entire mechanical curve together to retain both slopes
        // and reach the requested ceiling at the pole.
        val headroom = view.fov.coerceIn(30, 110) * .36
        val reach = max(.55 * available, available - headroom)
        val mechanical = angle / min(1.0, reach / fullAngle)
        val pulled = if (mechanical < breakAngle) mechanical / drag
            else depth + (mechanical - breakAngle) / free

        // Looking down, the far edge crosses the top of the screen first.
        // Once the top passes eye level, the closest point takes over.
        val near = view.near.coerceAtLeast(.75)
        val far = view.far.coerceAtLeast(near)
        fun elevation(y: Double) = Math.toDegrees(atan2(y, if (y < .0) far else near))
        val initialTop = elevation(view.top)
        val ceiling = -start.toDouble() + headroom
        val upper = max(initialTop, ceiling) + angle
        val framed = if (upper >= 90.0) limit.toDouble()
            else ((if (upper < .0) far else near) * tan(Math.toRadians(upper)) - view.top)
                .coerceIn(.0, limit.toDouble())
        // When framing sets the pace, keep some of the visible headroom
        // in reserve until the underside clears the cut. Pay it back
        // continuously across the free stroke, reaching the same ceiling.
        val release = depth + min(depth * .25, (limit - depth) * .23)
        val visible = when {
            framed >= limit -> limit.toDouble()
            framed <= release -> framed * depth / release
            else -> depth + (framed - release) * (limit - depth) / (limit - release)
        }
        if (initialTop > ceiling) {
            // For a tall tree already above the upper border, never force
            // the player to pan through a dead zone before the lift moves.
            val finish = elevation(view.top + limit) - ceiling
            return minOf(pulled, visible, angle * limit / finish).coerceIn(.0, limit.toDouble())
        }
        return min(pulled, visible).coerceIn(.0, limit.toDouble())
    }
}
