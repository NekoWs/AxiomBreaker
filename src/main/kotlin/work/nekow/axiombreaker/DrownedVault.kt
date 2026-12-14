package work.nekow.axiombreaker

import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** Fixed ribs at several depths give the sky something to move against.
 * The outermost pair rises first. Each shock flexes the whole cage inwards. */
internal class DrownedVault(
    private val m: GazeMotion, private val ground: SealFloor, private val view: Vec3,
    private val lean: Boolean, private val full: Boolean
) {
    private val t = m.age * .66
    private val hit = m.drain * .53 + m.wide * (1 - m.extinguish)
    private val hot = (.66 * m.shock + .37 * m.opening + .75 * hit + .45 * m.discover).coerceAtMost(1.0)
    private val backlight = blend(0x497c73, 0xb67e53, hot)
    private val squeeze = .44 * m.pressure + .13 * m.shock + .19 * m.sink + .32 * m.wide

    fun draw(c: ProceduralCanvas, translucent: Boolean) {
        for (side in -1..1 step 2) for (i in 0..5) {
            if (lean && i == 4) continue
            rib(c, side, i, translucent)
        }
        if (!translucent && m.age > 13 && m.age < 363) stones(c)
    }

    // On a lateral view a foreground rib can cross the sightline. Fade that
    // rib only, keeping the cast's position and orientation identical for all.
    private fun visibility(p: Vec3, focus: Vec3, width: Double): Double {
        val d = focus.subtract(view)
        val q = p.subtract(view)
        val f = q.dot(d) / d.lengthSqr().coerceAtLeast(.01)
        if (f > 1.0) return 1.0
        val depth = f.coerceAtLeast(.0)
        val gap = q.subtract(d.scale(depth)).length() - width
        return ease((gap - 1.2 - depth * 2.4) / (2.0 + depth * 3.2)).pow(2)
    }

    private fun rib(c: ProceduralCanvas, side: Int, i: Int, translucent: Boolean) {
        val id = 13 * side + 29 * i
        val k = salt(id)
        val lift = ease((t - 41 + 3.2 * i - k * 3) / (29 + 8 * k))
        val sink = ease((m.age - GazeTiming.VERDICT - 2 - i * 1.9 - 5 * k) / 23)
        val size = lift * (1 - sink)
        if (size <= .001) return
        val x = 14.8 + 5.9 * i + 3 * k
        val z = -13.0 + 9.7 * i + 2 * salt(id + 3)
        val base = ground.heightAt(side * min(18.0, x), z.coerceIn(-18.0, 18.0)) - .38
        val reach = size * (8.4 + 4.7 * i + (3.8 + i) * salt(id + 5)) * (1 - .14 * m.shock)
        val width = size * (1.5 + .54 * i + 1.2 * k)
        val bend = .18 + .28 * salt(id + 131) + .41 * squeeze - (if (i == 0) .1 else .0)
        val turn = .13 * sin(i * 4.3 + .037 * t)
        // A pointed three-sided keel, with a serrated mineral growth along the spine.
        fun point(u: Double, f: Double): Vec3 {
            val a = 2 * PI * f + turn + .37 * u
            val r = width * (1 - u).pow(.72) * (.94 + .18 * sin(u * 27 + id))
            val lip = u * u * u
            val arc = 1 + .14 * sin(PI * u) - lip * bend * size + turn * u
            return Vec3(side * (x * arc + r * cos(a)),
                base + reach * sin(1.68 * u) + .71 * r * cos(a) - reach * .19 * lip * squeeze,
                z + 3 * sin(4 * u + k) + r * sin(a) - lip * (2 + 2 * i))
        }
        var opacity = 1.0
        for (sample in 0..6) {
            val u = sample / 6.0
            val p = point(u, .25)
            val r = width * (1 - u)
            opacity = minOf(opacity, visibility(p, m.mark, r), visibility(p, m.pole, r))
        }
        if (translucent != (opacity < 1.0) || opacity <= .001) return
        fun color(u: Double, f: Double): Int {
            val edge = (.5 - .5 * cos(2 * PI * f)).pow(5)
            val bands = .64 + .20 * cos(23 * u + id) + .16 * sin(9 * u)
            val rgb = blend(0x030409, 0x243139, (.6 + .4 * sin(PI * u)) * bands * (.48 + .44 * cos(2 * PI * f)))
            return ink(blend(rgb, backlight, (.19 + .57 * hot) * bands * edge * (.35 + .65 * u)), opacity)
        }
        val steps = if (lean) 8 else if (full) 17 else 11
        c.surface(steps, if (lean) 4 else 6, ::point, ::color)
        if (translucent) return
        var last = point(.0, .5)
        for (j in 1..steps) {
            val u = j.toDouble() / steps
            val p = point(u, .5)
            val w = width * (1 - u) * (.063 + .076 * hot)
            c.line(last, p, w, ink(blend(0x214139, backlight, .28 + .65 * hot)), w * .74, ink(backlight))
            if (!lean && j % 4 == 1 && u < .9) {
                val q = point(u, .0)
                val tip = q.add(side * width * (1 - u) * 1.19, width * (.47 + k), .0)
                val root = point(u - 1.0 / steps, .0)
                c.triangle(q, root, tip, ink(0x040508), ink(0x101821), ink(0x374743))
                c.triangle(point(u, .92), root, tip, ink(0x090b11), ink(0x11131b), ink(0x07070a))
            }
            last = p
        }
    }

    // The orbit tightens into a slow spiral under the gaze. At death
    // support gives way. Small splinters plunge first, then the larger stones.
    private fun stones(c: ProceduralCanvas) {
        val count = if (lean) 24 else if (full) 145 else 67
        repeat(count) { i ->
            val k = salt(i + 38)
            val lift = ease((t - 23 - k * 72) / (21 + 49 * k))
            if (lift == .0) return@repeat
            val a = i * 2.399963 + .0051 * t + lift * .41 + m.pressure * 1.42 + .72 * m.sink
            val r = (6 + 15 * sqrt(salt(i + 134))) * (1 - .34 * m.sink)
            val x = r * cos(a)
            val z = r * sin(a)
            if (z < .0 && abs(x) < 4.0) return@repeat
            val fall = ((m.age - GazeTiming.VERDICT - k * 4) / (9 + k * 11)).coerceIn(.0, 1.0)
            val h = (.83 + 9 * k + 1.32 * sin(2 * a + t * .063)) * lift * (1 - .61 * m.strain)
            val p = Vec3(x, ground.heightAt(x, z) + (h + .42 + 3.61 * m.wide * (1 - m.strain)) * (1 - fall * fall), z)
            val visible = visibility(p, m.mark, .77)
            val w = (.067 + .58 * salt(i + 114).pow(4)) * lift * (1 - ease((fall - .75) * 4)) * visible
            if (w < .005) return@repeat
            val tilt = t * (.04 + .05 * k) + i
            val l = p.add(-w * cos(tilt), w * sin(tilt), .0)
            val rgt = p.add(w * cos(tilt), -w * sin(tilt), .0)
            val top = p.add(.6 * w * sin(tilt), .6 * w * cos(tilt), .34 * w)
            val low = p.add(-.71 * w * sin(tilt), -.71 * w * cos(tilt), -.82 * w)
            val shadow = ink(0x070810)
            val lit = ink(blend(0x32484b, backlight, hot * (.42 + .58 * k)))
            c.triangle(l, top, rgt, shadow, lit, shadow)
            c.triangle(l, low, rgt, shadow, ink(0x101420), shadow)
            c.triangle(l, low, top, shadow, shadow, lit)
            c.triangle(rgt, low, top, shadow, shadow, shadow)
            c.line(l, top, w * .095, lit)
        }
    }

    fun light(c: ProceduralCanvas) {
        // A travelling band of light in the dust races away from the prey
        // each time the roof falls. It leaves the centre still and dark.
        for (start in sweeps) {
            val f = (m.age - start) / 13
            if (f !in .0..1.0) continue
            val weight = sin(PI * f)
            val r = 22 * (1 - (1 - f) * (1 - f))
            val n = if (lean) 48 else 106
            val color = if (start <= GazeTiming.LOCK) 0x76b9ae else 0xffac5d
            c.surface(n, 2, { a, b ->
                val angle = a * 2 * PI
                val d = r * (.75 + .38 * b) + .24 * sin(16 * angle + 4 * f)
                val x = d * cos(angle)
                val z = d * sin(angle)
                Vec3(x, ground.heightAt(x, z) + .12 + b * b * (1.4 + sin(11 * angle)), z)
            }, { a, b ->
                ink(color, sin(PI * b) * weight * (.39 + .15 * sin(a * 47)) * (if (start == 0) .5 else 1.0))
            })
        }
    }

    private companion object {
        val sweeps = intArrayOf(GazeTiming.LOCK, GazeTiming.FIRST_FALL, GazeTiming.SECOND_FALL)
    }
}
