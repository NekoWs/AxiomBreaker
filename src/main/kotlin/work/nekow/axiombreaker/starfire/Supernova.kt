package work.nekow.axiombreaker.starfire

import work.nekow.axiombreaker.*
import work.nekow.axiombreaker.StormTiming as T
import work.nekow.particledrawing.api.procedural.*
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** Both explosions share a focus but not a silhouette. The first burns a
 * monochrome hole in the storm. The second throws a tilted crown of colour. */
internal class Supernova(private val m: Wind) {
    private val t = m.t
    private val l = m.light
    private val echo = t >= T.ECHO
    private val age = t - if (echo) T.ECHO else T.NOVA
    private val back = l.phase(T.RETURN, T.ECHO)
    private val charge = l.phase(T.CORE, 249)
    private val pinch = l.phase(249, T.STILL)
    private val birth = if (t < T.NOVA) charge * (1 - .93 * pinch) else
        l.phase(314, T.ECHO) * (1 - l.phase(T.ECHO, 335))
    private val starRadius = 4.32 * birth
    private val rim = if (echo) 0xffc450 else 0x93e8ff
    private val blaze = if (echo) 0xff6821 else 0xf2fbff
    private val blast = if (age < .0) .0 else 1 - ease(age / if (echo) 20 else 11)
    // Put the optical glint on the near surface of the compressed air.
    // It must clear the bodies being swept past the focus, but still depth
    // test against intervening terrain, including when viewed from above.
    private val glint = heart.subtract(m.axis.scale(min(3.2, .21 * heart.distanceTo(m.eye))))

    fun star(c: ProceduralCanvas) {
        if (t in 270.0..<T.NOVA.toDouble()) {
            // Ink-black negative with a white pinhole, just before the polarity flips.
            val radius = 14.0 * l.black
            for (i in 0 until 96) {
                val a = TAU * i / 96
                val b = TAU * (i + 1) / 96
                fun at(v: Double, r: Double) = glint.add(m.right.scale(cos(v) * r)).add(m.up.scale(sin(v) * r))
                val p = at(a, radius)
                val q = at(b, radius)
                val dot = ink(0x010105)
                c.triangle(glint, p, q, dot, dot, dot)
                c.triangle(p, q, at(.5 * (a + b), radius * (1 + .84 * seed(i + 33))), dot, dot, dot)
            }
            return
        }
        if (birth < .003 && blast < .01) return
        val radius = starRadius + blast * (if (echo) 4.5 else 8.3)
        val n = if (m.lean) 18 else 40
        c.surface(n, n / 2, { u, v ->
            val a = u * TAU - .08 * t
            val b = v * PI
            val r = radius * (1 + .045 * sin(7 * a + 11 * b + .23 * t) * sin(b) + .025 * sin(19 * b - .44 * t))
            heart.add(polar(r * sin(b), a, r * cos(b)))
        }, { u, v ->
            val a = u * TAU - .08 * t
            val normal = polar(sin(PI * v), a, cos(PI * v))
            val contour = abs(normal.dot(m.axis))
            val grain = sin(19 * a + 4 * sin(22 * v) - .25 * t) * sin(48 * v + .34 * t)
            val edge = if (t < T.NOVA) blend(0xff5014, 0xffdf35, .53 + .47 * grain) else rim
            ink(blend(edge, 0xffffff, ease((contour + .16 * grain) * 1.42) + blast))
        })
    }

    fun pressure(c: ProceduralCanvas) {
        if (t < T.NOVA) return
        val radius = T.radius(age, echo)
        val fade = 1 - ease((age - 8) / if (echo) 29 else 23)
        if (fade > .0) {
            // A thin, upturned condensation lip followed by two displaced wakes.
            for (j in 0..2) {
                val r = radius - j * (1.18 + .101 * age)
                if (r < .12) continue
                val n = if (m.lean) 68 else 160
                var foot = Vec3.ZERO
                var crest = Vec3.ZERO
                var trail = Vec3.ZERO
                for (i in 0..n) {
                    val a = TAU * i / n
                    val ripple = .6 * sin(7 * a + age * .39) + .28 * sin(23 * a - .27 * age) + .12 * sin(45 * a)
                    val lip = r + (if (j == 0) .13 else .72) * ripple
                    val x = cos(a) * lip
                    val z = sin(a) * lip
                    val y = m.surface(x, z) + .12
                    val base = Vec3(x, y, z)
                    val height = (if (echo) 3.2 else 2.08) * (1 + .84 * ripple) / (1 + j)
                    val top = polar(lip - .37, a, y + height)
                    val rear = polar(max(.0, lip - 3.8 - .14 * age), a, y + height * .38)
                    val strength = fade * (.71 + .29 * ripple) / (1 + j)
                    if (i > 0) {
                        val tint = ink(if (j == 1) 0x080d24 else rim, strength * .78)
                        c.quad(foot, base, top, crest, tint, tint, rim, rim)
                        c.quad(foot, base, rear, trail, tint, tint, rim, rim)
                        c.line(foot, base, .21 / (j + 1), ink(0xfff9ec, strength))
                    }
                    foot = base
                    crest = top
                    trail = rear
                }
            }
        }
        if (echo || l.vacuum <= .0) return
        // Light grazes the evacuated volume. Leave the centre entirely clear.
        val cavity = 14.4 * (1 - back)
        val strength = l.vacuum * m.visibility(heart)
        for (i in 0 until 112) {
            val a = TAU * i / 112
            val b = TAU * (i + 1) / 112
            fun wall(v: Double, r: Double) = heart.add(m.right.scale(cos(v) * r)).add(m.up.scale(sin(v) * r))
            val p = wall(a, cavity)
            val q = wall(b, cavity)
            val inner = ink(0x080615, strength * .81)
            c.quad(p, q, wall(b, cavity * .65), wall(a, cavity * .65), inner, inner, 0x080615, 0x080615)
            val gloss = ink(0x9defff, strength * (.52 + .39 * sin(4 * a + t * .18)))
            c.quad(p, q, wall(b, cavity * 1.09), wall(a, cavity * 1.09), gloss, gloss, 0x76bbff, 0x76bbff)
        }
    }

    fun light(c: ProceduralCanvas) {
        if (t < T.NOVA) {
            if (t >= 264) {
                val p = glint.subtract(m.axis.scale(.075))
                val light = l.phase(264, T.STILL)
                m.halo(c, p, .85, .85, 0xffffff, light)
                m.halo(c, p, .43, .43, 0xffffff, light)
                m.halo(c, p, 8.0, .15, 0xffffff, light)
                m.halo(c, p, .12, 3.0, 0xffffff, light)
                if (t >= 270) {
                    // Draw the white slivers in front of the dark corona.
                    // Coplanar opaque triangles would fight for depth here.
                    for (i in 1..44) {
                        val a = i * 2.399963
                        val ray = m.right.scale(cos(a)).add(m.up.scale(sin(a)))
                        val k = seed(i * 111)
                        val r = l.black * (8 + 16 * k)
                        val inner = p.add(ray.scale((.11 + .4 * seed(i)) * r))
                        val tip = p.add(ray.scale(r))
                        c.line(inner, tip, .0, 0xffffff, .044 + .22 * k, ink(0xffffff, .55 + .4 * k))
                    }
                    return
                }
            }
            // Elliptical flares shear off the photosphere then curl back in.
            for (i in 1..m.samples(46)) {
                val a = i * 2.39996 + t * .084
                val k = seed(i + 51)
                var last = heart
                val n = if (m.lean) 11 else 19
                for (j in 0..n) {
                    val v = j.toDouble() / n
                    val loop = sin(v * PI)
                    val b = (k - .5) * 2.8 + .28 * cos(v * PI)
                    val r = starRadius * (.84 + (.41 + .56 * k + .27 * sin(.32 * t + i)) * loop)
                    val p = heart.add(polar(cos(b) * r, a + .9 * v, r * sin(b)))
                    val rgb = if (i % 4 == 0) 0x37cdff else 0xff8e21
                    if (j > 0) c.line(last, p, (.06 + .14 * k) * birth, ink(rgb, .34 + .55 * loop))
                    last = p
                }
            }
        }
        val power = max(birth, blast)
        if (power > .0) {
            val r = starRadius + (if (echo) 6 else 12) * blast
            m.halo(c, heart, 4.4 * r, 3.75 * r, if (t < T.NOVA) 0xff6614 else blaze, power * .52)
            m.halo(c, heart, 2.5 * r, 2.3 * r, if (t < T.NOVA) 0xffcd4c else rim, power * .8)
            m.halo(c, heart, 1.5 * r, 1.5 * r, 0xffffff, .86)
            val span = 37 * power + 86 * blast
            m.halo(c, heart, span, .23 + .7 * power, 0xfffaf0, .97)
            m.halo(c, heart, span * .79, .06 + .16 * power, 0xffffff, 1.0)
            m.halo(c, heart, .3 * power, span * .52, 0xfff9d7, .94)
        }
        if (age < .0 || age > 31) return
        val n = if (m.lean) 80 else 176
        val fade = 1 - ease((age - 6) / 24)
        val r = T.radius(age, echo)
        // Counter-tilted shock discs slice through the luminous ejecta.
        for (j in 0..2) {
            val tilt = (j - 1) * (if (echo) .56 else .19)
            val radius = r * (1.1 + j * .27)
            fun edge(a: Double, f: Double): Vec3 {
                val x = cos(a) * radius * f
                val z = sin(a) * radius * f
                return heart.add(x, (x * .72 + z * .61) * tilt + .18 * sin(a * 12 + .4 * t), z)
            }
            var a = edge(.0, 1.0)
            var b = edge(.0, .86)
            for (i in 1..n) {
                val angle = TAU * i / n
                val p = edge(angle, 1.0)
                val q = edge(angle, .86)
                val rgb = if (j == 0) 0x53c5ff else rim
                val tint = ink(rgb, .74 * fade)
                c.quad(a, p, q, b, tint, tint, rgb, rgb)
                c.line(a, p, .17 + .2 * fade, ink(0xffffff, fade))
                a = p
                b = q
            }
        }
    }

    fun ejecta(c: ProceduralCanvas) {
        if (age < .0) return
        if (age < 30) dustFront(c)
        val phase = if (echo) 1.46 else .0
        val strength = if (echo) 1 - ease((age - 21) / 39) else 1 - ease((age - 49) / 5)
        val amount = m.samples(if (echo) 16_300 else 14_600)
        for (i in 1..amount) {
            val k = seed(i + 119)
            val v = seed(i + 381)
            val arm = i % 211
            val a = arm * 2.399963 + phase + (k - .5) * .091
            val y = if (echo) .81 * sin(arm * 5.17) + .17 * cos(arm * 11.32) else
                (if (arm % 3 == 0) .082 else .91) * sin(arm * 11.31)
            val dy = (y + .16 * (v - .5)).coerceIn(-.998, .998)
            val dir = polar(sqrt(1 - dy * dy), a, dy)
            val rgb = if (!echo && age < 6) 0xffffff else if (arm % 4 == 0) pigment(k)
                else if (echo) blend(0xff5616, 0xffef9c, v) else blend(0x5c86ff, 0xcfffff, k)
            val p: Vec3
            val trail: Vec3
            val glow: Double
            if (echo) {
                val speed = .54 + 2.27 * seed(arm) * v
                val range = 2.0 + speed * age / (1 + .018 * age)
                val gravity = .009 * age * age * (.3 + k)
                p = heart.add(dir.scale(range)).add(.0, -gravity, .0)
                trail = dir.scale(speed * (1 - ease(age / 37))).add(.0, -.014 * age * k, .0)
                glow = .51 + .49 * sin(.22 * age + i).pow(2)
            } else {
                // Stop against the shell. Re-use the very same particles as
                // converging streamers, with different times of departure.
                val pull = ease((t - T.RETURN - 8 * k) / (T.ECHO - T.RETURN - 8 * k))
                val shell = 16 + 41 * v * v + 6 * seed(arm)
                val outward = 1 - (1 - (age / (10 + 10 * v)).coerceIn(.0, 1.0)).pow(2)
                val range = (1.4 + (shell - 1.4) * outward) * (1 - pull)
                val curve = polar(1.0, a + PI * .5, .0)
                p = heart.add(dir.scale(range)).add(curve.scale(range * .37 * sin(PI * pull)))
                val motion = (1 - ease(age / 13)) * (1.1 + 3.8 * k) - 4.1 * sin(PI * pull)
                trail = dir.scale(motion).add(curve.scale(.67 * sin(PI * pull)))
                glow = .87 - .65 * l.vacuum + .12 * cos(k * 7 + .32 * t)
            }
            if (p.y < -.1) continue
            val opacity = strength * glow * m.visibility(p)
            val tint = ink(rgb, opacity)
            val size = (.049 + .176 * v * v) * m.size * (.72 + .28 * strength)
            c.dust(p, size, tint)
            if (i % 3 == 0 && trail.lengthSqr() > .01)
                c.line(p, p.subtract(trail.scale(1.65)), size * .7, tint, .0, rgb)
        }
        val rays = m.samples(235)
        if (blast > .0) for (i in 1..rays) {
            val a = i * 2.399963
            val y = seed(i + 501) * 2 - 1
            val dir = polar(sqrt(1 - y * y), a, y)
            val q = heart.add(dir.scale((14 + 66 * seed(i)) * (.55 + .45 * ease(age / 5))))
            val core = heart.add(dir.scale(age * 1.2))
            c.line(core, q, (.12 + .64 * seed(i + 87)) * blast, ink(if (i % 5 == 0) rim else blaze, blast), .0, blaze)
        }
    }

    // The pressure front breaks loose a skirt of grit. Heavier particles lag
    // on short arcs while the fine bright edge runs on ahead of them.
    private fun dustFront(c: ProceduralCanvas) {
        val front = T.radius(age, echo)
        val fade = ease(age / 3) * (1 - ease((age - 12) / 18))
        for (i in 1..m.samples(3100)) {
            val k = seed(i + 197)
            val weight = seed(i + 71)
            val a = i * 2.399963 + .017 * age * k
            val r = front * (1 - .22 * weight) - .71 * k
            val x = r * cos(a)
            val z = r * sin(a)
            val h = (.43 + 3.3 * k * k) * sin(PI * weight) * (.81 + .4 * sin(9 * a + .17 * age))
            val p = Vec3(x, m.surface(x, z) + .12 + h, z)
            val rgb = blend(rim, 0xfffeed, k)
            val opacity = fade * (.35 + .65 * k) * m.visibility(p)
            c.dust(p, (.054 + .13 * k) * m.size, ink(rgb, opacity))
            if (i % 6 == 0) {
                val trail = polar(.9 + k, a, .23 * h)
                c.line(p, p.subtract(trail), .11 * m.size, ink(rgb, opacity), .0, rgb)
            }
        }
    }
}
