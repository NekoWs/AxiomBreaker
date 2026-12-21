package work.nekow.axiombreaker

import work.nekow.axiombreaker.grasp.GraspPull
import work.nekow.axiombreaker.grasp.GraspView
import kotlin.math.abs
import kotlin.math.atan2

internal object GraspPullCheck {
    fun run() {
        fun h(d: Double, angle: Double, view: GraspView, start: Float = 15f,
              limit: Int = 128, clearance: Int = 32) =
            GraspPull.height(start, (start - angle).toFloat(), d, limit, clearance, view)

        // The same wrist movement displaces distant terrain more than
        // nearby terrain, at both the start and after the cut breaks free.
        for (angle in listOf(2.0, 8.0, 16.0, 30.0)) {
            val a = h(20.0, angle, GraspView(4.0, -9.0, 70))
            val b = h(50.0, angle, GraspView(34.0, -9.0, 70))
            val c = h(100.0, angle, GraspView(84.0, -9.0, 70))
            check(a <= b && b <= c && a < c) { "distance response $angle: $a $b $c" }
        }

        // Check monotonic movement, exact return to the initial height,
        // full-range control and actual angular bounds of the near top edge.
        for (start in listOf(-89.9f, -60f, -20f, 0f, 15f, 45f, 89.9f, 90f))
            for (distance in listOf(5.0, 15.0, 34.0, 80.0, 112.0))
                for (fov in listOf(30, 70, 110))
                    for (clearance in listOf(1, 4, 32)) {
                        val near = (distance - 16).coerceAtLeast(.0)
                        val top = -distance * kotlin.math.tan(Math.toRadians(start.toDouble()))
                        val view = GraspView(near, top, fov, distance + 18.0)
                        check(h(distance, 0.0, view, start, clearance = clearance) == .0)
                        var prev = .0
                        val limit = 128.0
                        val available = start + 90.0
                        for (i in 1..200) {
                            val angle = available * i / 200
                            val value = h(distance, angle, view, start, clearance = clearance)
                            check(value.isFinite() && value in .0..limit && value + 1e-7 >= prev) {
                                "monotonicity $start $distance $fov $clearance: $prev -> $value"
                            }
                            val effectiveNear = near.coerceAtLeast(.75)
                            val ceiling = maxOf(Math.toDegrees(atan2(top, if (top < 0) view.far else effectiveNear)), -start + fov * .36)
                            val currentTop = Math.toDegrees(atan2(top + value, if (top + value < 0) view.far else effectiveNear))
                            // Float camera angles can lose a few millionths of a degree.
                            check(currentTop <= ceiling + angle + 1e-4) {
                                "top left usable view: $currentTop > ${ceiling + angle}"
                            }
                            if (value >= limit - .0001) check(currentTop <= -start + fov * .36 + angle + .001) {
                                "unframed ceiling $start $distance $fov $clearance $angle"
                            }
                            prev = value
                        }
                        check(abs(prev - limit) < 1e-4)
                    }

        val wide = GraspView(75.0, -10.0, 110)
        val narrow = wide.copy(fov = 30)
        check(h(90.0, 15.0, wide) > h(90.0, 15.0, narrow))
        val view = GraspView(50.0, -8.0, 110)
        val earlyRate = h(60.0, 4.0, view, start = 0f) - h(60.0, 3.0, view, start = 0f)
        val freeRate = h(60.0, 11.0, view, start = 0f) - h(60.0, 10.0, view, start = 0f)
        check(freeRate > earlyRate * 2.0) { "break leverage $earlyRate -> $freeRate" }

        // At a normal distance the framing limit dominates. The rate must
        // still increase as the bottom clears the original surface.
        val mid = GraspView(32.0, -10.0, 70, 66.0)
        val cutoff = Math.toDegrees(atan2(30.0, mid.near)) + 12.0 - .36 * mid.fov
        val exit = h(48.0, cutoff, mid, start = 12f)
        check(abs(exit - 32.0) < .001)
        check(h(48.0, cutoff + .5, mid, start = 12f) - exit >
            (exit - h(48.0, cutoff - .5, mid, start = 12f)) * 1.28)

        for (near in listOf(.0, .00001, .75, 2.0)) for (top in listOf(-30.0, -.1, .0, .1, 12.0)) {
            val v = GraspView(near, top, 70)
            val h0 = h(5.0, .0, v, 80f)
            val h1 = h(5.0, .001, v, 80f)
            check(h0 == .0 && h1 in .0..0.1)
        }
        check(GraspPull.height(-90f, -90f, 5.0, 128, 32, GraspView(.0, 10.0, 70)) == .0)
        check(h(34.0, -10.0, view) == .0)
        check(GraspPull.height(0f, Float.NaN, 5.0, 128, 32, view) == .0)
        check(h(34.0, 7.0, view, limit = 4, clearance = 32) in .0..4.0)
        for (limit in 1..128) for (clearance in 1..32) {
            check(h(34.0, 105.0, view, limit = limit, clearance = clearance) == limit.toDouble())
        }
    }
}
