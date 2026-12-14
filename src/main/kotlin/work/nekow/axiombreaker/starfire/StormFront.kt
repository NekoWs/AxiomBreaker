package work.nekow.axiombreaker.starfire

import work.nekow.axiombreaker.*
import work.nekow.axiombreaker.StormTiming as T
import work.nekow.particledrawing.api.procedural.*
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** Scalloped, overlapping cloud cells surround a rotating clear eye. Their
 * undersides catch the discharge a moment before each pair of bodies meets. */
internal class StormFront(private val m: Wind) {
    private val t = m.t
    private val strikes = intArrayOf(T.FIRST, T.SECOND, T.THIRD)
    private fun collision(i: Int, j: Int): Vec3 {
        val a = i * 2.16 + j * 2.39996
        return polar(if (j == 0) 3.0 else 8 + 10 * seed(7 * i + j), a, 5 + 12 * seed(i * 17 + j))
    }

    fun clouds(c: ProceduralCanvas) {
        val light = strikes.sumOf { peak((t + 2 - it) / 6) }
        val rows = if (m.full) 11 else if (m.lean) 6 else 8
        for (row in rows - 1 downTo 0) {
            val v = row.toDouble() / (rows - 1)
            val n = ((17 + 30 * v) * sqrt(m.density)).toInt().coerceAtLeast(9)
            val arc = TAU / n
            val span = 112.0 / rows
            val r = 19 + 93 * v
            val shear = .013 * t / (.66 + v) - 2.3 * v + row % 2 * arc * .5
            for (i in 0 until n) {
                val id = 101 * row + i
                val k = seed(id)
                val w = seed(id + 103)
                val a = i * arc + shear + .15 * arc * sin(t * .034 + i)
                val radius = (r + (k - .5) * span * .54 + 3 * sin(a * 4 - .043 * t)) * (1 - .38 * m.light.intake)
                val billow = sin(4 * a + 8 * v - t * .038) + .47 * sin(7 * a - 3 * v + .082 * t)
                val y = 39 - 12 * v + 3.7 * billow - 3.8 * w + 5 * (1 - m.rage) - 7 * m.light.intake
                val alpha = m.cloud * (.69 + .26 * k) * (1 - .76 * ease((v - .79) / .25))
                val pulse = light * (.31 + .65 * sin(a * 2 + t * .23).pow(2))
                val shadow = blend(0x081431, 0x404570, .61 * w + .18 * billow)
                val body = blend(shadow, 0x818ff5, pulse)
                val sun = blend(0x768cc0, 0xff9561, (1 - v) * (.47 + .42 * k))
                val rim = blend(sun, 0xe0faff, pulse)
                val center = polar(radius, a, y - 1.65)
                val samples = if (m.lean) 5 else 8
                var last = center
                var back = center
                var tail = 0
                // Project one cupped scale onto a sheared polar lattice.
                for (j in 0..samples) {
                    val b = TAU * j / samples
                    val dx = sin(b)
                    val dr = cos(b)
                    val angle = a + dx * arc * (.72 + .21 * w) - .089 * dr
                    val lip = radius + span * (.71 + .17 * k) * dr
                    val edge = polar(lip, angle, y + 1.42 * cos(b * 2 + w) + 1.2 * dr)
                    val outer = polar(lip + span * .21 * dr, angle + .15 * arc * dx, edge.y + 1.9)
                    val tint = ink(blend(body, rim, (.48 - .48 * dr) * (.8 + .2 * dx)), alpha * .85)
                    if (j > 0) {
                        c.triangle(center, last, edge, ink(body, alpha), tail, tint)
                        c.quad(last, back, outer, edge, tail, shadow, shadow, tint)
                    }
                    last = edge
                    back = outer
                    tail = tint
                }
            }
        }
    }

    fun lightning(c: ProceduralCanvas) {
        for (i in strikes.indices) {
            val age = t - strikes[i]
            if (age !in -15.0..14.0) continue
            val intensity = peak((age + 2) / 7) + .33 * peak((age + 10) / 3)
            val hits = if (m.lean) 3 else if (m.full) 9 else 5
            for (j in 0 until hits) {
                val p = collision(i, j)
                val color = if ((j + i) % 2 == 0) 0x54eaff else 0xffb33d
                if (j < 3 && intensity > .0) {
                    val root = polar(46.0, i * 2.7 + j * 2.1, 34.0)
                    val n = if (m.lean) 12 else 24
                    var prev = root
                    for (s in 1..n) {
                        val u = s.toDouble() / n
                        val key = s + j * 299 + floor(t / 3).toInt() * 1003
                        val q = root.lerp(p, u).add(polar(3.7 * seed(key), s * 2.39, .0).scale(sin(PI * u)))
                        c.line(prev, q, .14 * m.size, ink(0xe2fcff, intensity))
                        c.line(prev, q, .68 * m.size, ink(color, intensity * .27))
                        if (!m.lean && s % 4 == 0) c.line(q, q.add(polar(4.2, s * 1.92, -2.8)),
                            .095, ink(color, intensity), .0, color)
                        prev = q
                    }
                    m.halo(c, root, 18.0, 7.0, color, .42 * intensity)
                }
                val burst = peak(age / 10)
                if (burst < .01) continue
                m.halo(c, p, 5.7 * burst, 3.7 * burst, color, burst * .64, 12)
                if (age < .0) continue
                for (k in 1..(if (m.lean) 9 else 21)) {
                    val v = seed(k * 37 + j)
                    val ray = polar(.24 + .6 * v, k * 2.39996, .9 * sin(k * 7.8))
                    val q = p.add(ray.scale(age)).add(.0, -.022 * age * age, .0)
                    c.line(q, q.subtract(ray.scale(2 * burst)), .106, ink(color, burst), .0, color)
                }
            }
        }
    }

    fun debris(c: ProceduralCanvas) {
        // Opposed swarms of tumbling, hollow spindles. Two interlocking crowns
        // of unequal thorns rotate around a bright suspended splinter.
        for (i in strikes.indices) {
            val age = t - strikes[i]
            if (age !in -30.0..14.0) continue
            for (j in 0 until (if (m.lean) 3 else if (m.full) 9 else 5)) {
                val p = collision(i, j)
                val theta = i * 1.1 + j * 2.39996 + .32
                val speed = 1.45 + .82 * seed(i * 21 + j)
                for (side in -1..1 step 2) {
                    val dir = polar(speed * side, theta, -.47 + .36 * sin(theta))
                    val before = min(age, .0)
                    val f = ease((age + 30) / 8) * (1 - ease(age / 13))
                    val origin = p.add(dir.scale(before)).add(.0, .013 * before * before, .0)
                    val u = polar(1.0, .26 * t + j, .0)
                    val v = Vec3(.0, 1.0, .0)
                    val w = u.cross(v)
                    val tint = if (side > 0) 0x4ee2ff else 0xffac37
                    val scale = (if (j == 0) 1.67 else .7 + seed(j * 107)) * f * m.visibility(origin)
                    val spindle = origin.add(v.scale(scale * .88))
                    if (age < .0) {
                        c.line(origin, origin.subtract(dir.scale(5.1)), scale * .33, ink(0x352341), .0, ink(tint))
                        c.line(origin, origin.subtract(dir.scale(8.6)), scale * .065, ink(tint), .0, ink(tint))
                        c.line(spindle, origin.subtract(v.scale(scale)), .17 * scale, ink(0xffefbf), .0, ink(tint))
                    }
                    val n = if (m.lean) 5 else 9
                    for (k in 0 until n) {
                        val a = TAU * k / n + .26 * t * side
                        val radial = u.scale(cos(a)).add(v.scale(sin(a)))
                        val lift = .5 * sin(2 * a + .2 * t)
                        val spread = max(.0, age)
                        val base = origin.add(radial.scale(.52 * scale + .73 * spread))
                            .add(w.scale(lift * scale + spread * cos(7.1 * k)))
                            .add(.0, -.018 * spread * spread, .0)
                        val blade = radial.scale(.42 * scale)
                        val tip = base.add(w.scale(scale * (1.4 + .81 * sin(a * 3)) * side)).add(blade)
                        val tail = base.subtract(w.scale(scale * .85 * side))
                        val hook = base.add(v.scale(cos(a) * scale * .57)).subtract(u.scale(sin(a) * scale * .57))
                        c.triangle(tail, base, tip, ink(tint), ink(0x160928), ink(0x352243))
                        c.triangle(tail, base, hook, ink(tint), ink(0x080819), ink(0x553553))
                        c.triangle(hook, base, tip, ink(0x0b0a17), ink(0x322451), ink(tint))
                        if (!m.lean) c.line(hook, tip, .04 * scale, ink(tint), .0, ink(tint))
                    }
                }
            }
        }
    }
}
