package work.nekow.axiombreaker.starfire

import work.nekow.axiombreaker.*
import work.nekow.axiombreaker.StormTiming as T
import work.nekow.particledrawing.api.procedural.*
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** A rising, torn flame front inside a much larger overturning cell. The broad
 * flame sheets carry the silhouette. The sparks move through them much faster. */
internal class Firestorm(private val m: Wind) {
    private val t = m.t
    private val flare = m.fire * (1 - m.light.phase(247, T.STILL))
    private val lava = intArrayOf(0xffc429, 0xff5014, 0xff8421, 0x33eaff, 0xffc855, 0x3272ff, 0xf43254)
    private fun flame(i: Int, u: Double, v: Double): Int {
        val color = lava[i % lava.size]
        val edge = if (i % 7 == 5 || i % 7 == 3) 0x37238e else 0x9b1024
        val middle = blend(edge, color, .52 + .46 * v)
        return blend(middle, 0xfff6cb, .62 * (1 - u) * v * v)
    }

    fun fire(c: ProceduralCanvas) {
        if (flare < .002) return
        val bands = m.samples(42).coerceAtLeast(7)
        val n = if (m.lean) 41 else 52
        // Shear each ribbon along its length and split the windward edge
        // into translucent, flame-shaped notches. No rigid rotating cone.
        for (i in 1..bands) {
            val k = seed(i)
            val phase = TAU * seed(i + 113)
            val inner = i % 3 == 0
            val start = -.19 + .77 * seed(i + 44) * seed(i + 77)
            val span = .54 + .58 * seed(i + 48)
            val width = (if (inner) .88 else .37 + .44 * k) * m.size
            val rotor = phase + m.spin * (.66 + .39 * k)
            var left = Vec3.ZERO
            var mid = Vec3.ZERO
            var right = Vec3.ZERO
            var old = 0
            var hot = 0
            for (j in 0..n) {
                val u = (start + span * j / n).coerceIn(.0, 1.0)
                val v = 27 * u - .32 * t + phase
                val ripple = sin(v) + .5 * sin(2.37 * v + i) + .25 * sin(4 * v + t * .17)
                val twist = rotor - (10 + 6 * k) * u + 3 * u * u + .27 * ripple
                val r = m.radius(u) * ((if (inner) .44 else .78) + .34 * k + .13 * ripple)
                val axis = m.spine(u)
                val f = sin(PI * j / n).coerceAtLeast(.0).pow(.47) * (1 - ease((u - .77) / .23))
                val edge = f * width * (1 + .41 * ripple)
                val a = m.swallow(axis.add(polar(r * .94, twist - edge * .54, -.38 * edge)))
                val b = m.swallow(axis.add(polar(r, twist, .0)))
                val d = m.swallow(axis.add(polar(r * (1.1 + .09 * ripple), twist + edge, edge * (1.5 + u * 3))))
                val burn = .57 + .31 * sin(v * .64) + .12 * sin(v * 2.1)
                val rgb = if (inner) blend(0xff5412, 0xffec9a, .18 + .75 * burn) else flame(i, u, burn)
                val strength = f * flare * m.visibility(b) * (1 - .85 * m.light.furnace * peak((u - .22) * 6))
                val color = ink(rgb, strength * (.42 + .53 * burn))
                val rim = ink(blend(rgb, 0xfff8dd, .35), strength * .44)
                if (j > 0 && u > .0) {
                    c.quad(left, mid, b, a, hot, old, color, rim)
                    c.quad(mid, right, d, b, old, old and 0xffffff, rgb, color)
                }
                left = a
                mid = b
                right = d
                old = color
                hot = rim
                if (u >= 1.0) break
            }
        }
        blueFire(c)
    }

    // Long cold tongues skim the outside of the optically thick column.
    // The back half is dimmed so it doesn't show through the molten centre.
    private fun blueFire(c: ProceduralCanvas) {
        val n = if (m.lean) 20 else 32
        for (i in 1..m.samples(15)) {
            val cold = i % 4 != 0
            val rgb = if (cold) 0x1639ed else 0x8b22df
            val edge = if (cold) 0x43ecff else 0xff67d5
            val h = seed(i * 71)
            val low = .47 * seed(i * 37) - .07
            val length = .36 + .28 * h
            val spin = i * 2.39996 + m.spin * (.76 + .24 * h)
            var inside = Vec3.ZERO
            var vein = Vec3.ZERO
            var outside = Vec3.ZERO
            var prev = 0
            var gleam = 0
            for (j in 0..n) {
                val v = j.toDouble() / n
                val u = (low + length * v).coerceIn(.0, 1.0)
                val ripple = sin(24 * u - .34 * t + i) + .44 * sin(51 * u - .48 * t)
                val a = spin - 10 * u + .21 * ripple
                val r = m.radius(u) * (1.57 + .57 * h + .14 * ripple)
                val width = (1.1 + 1.8 * h + .71 * ripple) * sin(PI * v)
                val root = m.spine(u)
                val p = m.swallow(root.add(polar(r * .79, a - .14, -width)))
                val q = m.swallow(root.add(polar(r, a, .0)))
                val b = m.swallow(root.add(polar(r * 1.11, a + .14, width * .53)))
                val front = .5 + .5 * m.axis.dot(polar(1.0, a + PI, .0))
                val power = flare * m.visibility(q) * sin(PI * v) * (.21 + .79 * front) *
                    (1 - m.light.furnace * peak((u - .22) * 4))
                val tint = ink(rgb, .91 * power)
                val lit = ink(edge, .96 * power)
                if (j > 0 && u > .0) {
                    c.quad(inside, vein, q, p, rgb, prev, tint, rgb)
                    c.quad(vein, outside, b, q, gleam, edge, edge, lit)
                    c.line(vein, q, .134 * m.size, gleam, .134 * m.size, lit)
                }
                inside = p
                vein = q
                outside = b
                prev = tint
                gleam = lit
                if (u >= 1.0) break
            }
        }
    }

    fun air(c: ProceduralCanvas) {
        val wind = m.light.phase(5, 73) * (1 - m.light.phase(265, T.STILL))
        if (wind <= .0) return
        val strength = wind * (1 - .78 * m.light.intake)
        // Parcels complete a whole circuit, with a different period for each
        // filament. No teleport between the cold downdraft and low inflow.
        for (i in 1..m.samples(10_800)) {
            val arm = i % 37
            val k = seed(arm + 891)
            val q = seed(i + 305)
            val w = seed(i + 7)
            val v = unit(seed(i) + (.0028 + .0027 * k) * (t + .0025 * t * t))
            val inflow = (v / .29).coerceAtMost(1.0)
            val rise = ((v - .29) / .30).coerceIn(.0, 1.0)
            val outflow = ((v - .59) / .19).coerceIn(.0, 1.0)
            val fall = ((v - .78) / .22).coerceAtLeast(.0)
            val u = ease(rise) * (1 - ease(fall))
            val spread = 40 + 56 * k
            val base = 1.1 + 5.7 * w
            val high = m.height * (.51 + .47 * k)
            val far = 1 - ease(inflow) + ease(outflow)
            val y = base + (high - base) * u + 1.4 * sin(31 * v + arm + t * .06) +
                .13 * high * sin(PI * fall)
            val inner = m.radius(u) * (.83 + .79 * w)
            val r = inner + (spread - inner) * far + (2 + far * 11) * (q - .5)
            val a = arm * 2.399963 + .19 * m.spin + 2.4 * inflow + (7 + 3 * k) * rise +
                1.9 * outflow + 2.7 * fall + .26 * (w - .5) + .11 * sin(22 * v + arm)
            val bend = m.spine(u)
            val p = m.swallow(polar(r, a, y).add(bend.x * (1 - far), .0, bend.z * (1 - far)), 9 * w)
            val fade = strength * m.visibility(p) * ease(min(v, 1 - v) * 24) * (.51 + .49 * far)
            if (fade < .01) continue
            val rgb = pigment(.077 * arm + .09 * q + .12 * u)
            val tint = ink(blend(rgb, 0xfff9eb, .14 * w * w), fade * (.52 + .48 * w))
            val size = (.047 + .154 * w * w + .15 * far) * m.size * (1 - .6 * m.light.intake)
            c.dust(p, size, tint)
            if (i % 5 == 0) {
                // Tangent of the parcel, including the reversal at the roof.
                val radial = 1.9 * sin(PI * outflow) - 1.35 * sin(PI * inflow)
                val spin = .69 + .8 * far
                val trail = polar(radial, a, sin(PI * rise) - 1.5 * sin(PI * fall))
                    .add(polar(spin, a + PI / 2, .0)).scale((.4 + w) * m.cone)
                    .add(heart.subtract(p).scale(m.light.intake * .17))
                c.line(p, p.subtract(trail), size * .6, tint, .0, rgb)
            }
        }
        if (flare <= .0) return
        embers(c)
        val count = if (m.lean) 8 else 18
        for (j in 0 until count) {
            val u = j.toDouble() / count
            val r = m.radius(u) * m.cone
            val p = m.swallow(m.spine(u))
            val strength = flare * (.096 + .041 * cos(j - .3 * t)) * (1 - u * .63) * m.visibility(p)
            m.halo(c, p, r * 2.25, r * 1.78 + 1, if (j % 5 == 2) 0x276af3 else 0xff4908, strength, 14)
            m.halo(c, p, r * .83, r + 2, 0xffb22c, strength * 1.82, 14)
        }
    }

    private fun embers(c: ProceduralCanvas) {
        for (i in 1..m.samples(5_800)) {
            val k = seed(i + 621)
            val arm = i % 53
            val h = seed(arm + 991)
            val u = unit(seed(i + 540) + t * (.009 + .008 * h))
            val a = arm * 2.399963 + .73 * m.spin + 11 * u + .25 * sin(23 * u - t * .19 + arm)
            val r = m.radius(u) * (.65 + .86 * h + .31 * k + .17 * sin(59 * u + arm - t * .38))
            val p = m.swallow(m.spine(u).add(polar(r, a, k - .5)), 4 * h)
            val size = (.042 + .163 * k * k) * m.size * (1 - .67 * m.light.intake)
            val rgb = if (arm % 3 == 0) pigment(h + .13 * u) else blend(0xff4d08, 0xffe37a, k)
            val alpha = flare * m.visibility(p) * ease(min(u, 1 - u) * 21) * (.41 + .49 * h)
            c.dust(p, size, ink(rgb, alpha))
            if (i % 6 == 0) {
                val tail = p.add(polar(r * .22 * m.cone, a - PI * .53, -(.58 + k) * m.cone))
                c.line(p, tail, size * .72, ink(rgb, alpha), .0, rgb)
            }
        }
    }
}
