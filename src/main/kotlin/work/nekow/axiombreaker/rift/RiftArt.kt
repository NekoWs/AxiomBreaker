package work.nekow.axiombreaker.rift

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.blend
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.effectVec
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.particledrawing.api.procedural.*
import work.nekow.particledrawing.math.Vec3 as Point
import kotlin.math.*

internal fun noise(i: Int): Double {
    var n = i * 0x45d9f3b
    n = (n xor (n ushr 16)) * 0x45d9f3b
    return ((n xor (n ushr 16)) ushr 8).toDouble() / 16777216
}

internal fun advance(u: Double) = 1 - (1 - u.coerceIn(.0, 1.0)).pow(1.8)

internal fun ink(color: Int, strength: Double = 1.0) =
    (color and 0xffffff) or ((strength.coerceIn(.0, 1.0) * 255).roundToInt() shl 24)

/** The optical seam wraps around the observer in the stroke plane. The
 * travelling front and the stone fragments stay inside the actual hit fan. */
internal class RiftArt(
    private val cut: RiftPlane, private val stage: ProceduralFrame, private val debris: RiftDebris?,
) {
    private val held = debris == null
    private val t = debris?.age(stage.age) ?: stage.age
    private val concurrent = ClientProceduralScenes.activeCount("axiombreaker")
    // Reserve room for a complete pair of lips on every stroke. Reduce the
    // sampling density and loose particles first when a crowd casts together.
    private fun count(full: Int, combo: Int, crowd: Int) = when {
        concurrent > 7 -> crowd
        concurrent > 2 -> combo
        else -> full
    }
    private val force = cut.tension
    private val flash = if (held) .0 else 1 - ease((t - .3) / 2.9)
    private val tear = if (held) .0 else ease((t + .4) / 3.8)
    private val seal = if (held) .0 else ease((t - 3.8) / 9.0)
    private val life = if (held) 1.0 else 1 - ease((t - 9) / 7)
    private val gap = if (held) .0015 + .0034 * force else
        (.004 + tear * (.023 + .017 * exp(-.42 * max(.0, t - 3.0)))) * (1 - seal)
    private val steps = count(196, 100, 46)
    private val span = PI
    private val angle = atan(cut.slope)

    // Almost planar in front, receding into the distance at grazing angles.
    // A closed curve has no endpoint, even when turning through ninety degrees.
    private fun p(x: Double, y: Double, depth: Double = FRONT): Point {
        val u = sin(x)
        val v = cos(x)
        val scale = depth / sqrt(.015625 + .984375 * v * max(.0, v))
        val a = cut.along
        val b = cut.normal
        val f = cut.forward
        return Point((a.x * u + b.x * y + f.x * v) * scale, (a.y * u + b.y * y + f.y * v) * scale,
            (a.z * u + b.z * y + f.z * v) * scale)
    }

    private fun rim(x: Double, side: Int): Double {
        val wobble = .099 * sin(14 * x + .19 * t) + .065 * sin(43 * x - .25 * t) + .041 * sin(89 * x + side)
        return side * gap * (1 + wobble)
    }

    fun draw() {
        if (gap > .0001) {
            stage.layer("rift", solid) { c ->
                banks(c)
                if (!held) stars(c)
            }
            optics()
        }
        if (held || t < 18) stage.layer("filaments", alpha, ProceduralPriority.OUTLINE) { c ->
            wires(c)
            if (held) knots(c) else if (debris?.terrain == true) eject(c)
            if (concurrent <= 2 || !held) cracks(c)
        }
        if (life > .0) stage.layer("halation", glow, ProceduralPriority.DETAIL) { c ->
            light(c)
            if (!held) wake(c)
            if (debris?.terrain == true) debris.sparks(c, t, count(100, 46, 16) / 100.0)
        }
        if (debris?.terrain == true) {
            stage.layer("incisions", solid, ProceduralPriority.OUTLINE) { c ->
                debris.scars(c, t, count(100, 52, 23) / 100.0)
            }
            stage.layer("chips", solid, ProceduralPriority.DETAIL) { c ->
                debris.render(c, t, count(100, 50, 18) / 100.0)
            }
            stage.layer("dust", alpha, ProceduralPriority.DETAIL) { c ->
                debris.dust(c, t, count(100, 43, 15) / 100.0)
            }
        }
    }

    private fun optics() {
        val strength = if (held) .015 + .044 * force else
            (.34 + .66 * ease(t / 3.4)) * (1 - ease((t - 3.4) / 8.2))
        val width = if (held) .15 else 1.32
        val reverse = cut.reverseBank != cut.reverseLift
        for (side in signs) {
            fun knot(x: Double, y: Double) = cut.eye.add(cut.offset(x * FRONT, side * y * FRONT, FRONT))
            GlassOptics.shear(knot(-8.0, gap), knot(8.0, gap), knot(-8.0, gap + width),
                knot(8.0, gap + width), strength, if (held) -1.0 else t, reverse)
        }
    }

    /** Keep the opaque void shallow so both lips meet a wall or floor at
     * the same point. The travelling wave beyond it is entirely luminous. */
    private fun banks(c: ProceduralCanvas) {
        val night = ink(0x040212)
        val dark = ink(0x171543)
        val hot = ink(blend(0xff9027, CREAM, .43 + .56 * flash))
        for (side in signs) {
            for (i in 1..steps) {
                val x = (2.0 * (i - 1) / steps - 1) * span
                val y = rim(x, side)
                val nx = (2.0 * i / steps - 1) * span
                val ny = rim(nx, side)
                val lip = p(x, y)
                val tip = p(nx, ny)
                val w = side * (.0016 + .002 * flash + .0023 * noise(i)) * (1 - seal)
                val dusk = ink(blend(0x612646, 0xff7521, .48 + .26 * sin(21 * x + .26 * t)))
                val inner = p(x, y * .79, FRONT + .02)
                val next = p(nx, ny * .79, FRONT + .02)
                c.quad(p(x, .0, FRONT + .045), p(nx, .0, FRONT + .045), next, inner, night, night, dark, dark)
                c.quad(inner, next, tip, lip, dark, dark, dusk, dusk)
                c.quad(lip, tip, p(nx, ny + w), p(x, y + w), hot, hot, ink(0xc64714), ink(0xff9621))
            }
        }
    }

    // Two fronts trace the server's actual fan in world space. Keep the
    // space between them open, including for a spectator inside the cut.
    private fun wake(c: ProceduralCanvas) {
        val limit = atan(RiftPlane.SPREAD)
        val fade = 1 - ease((t - 12) / 10)
        if (fade <= .0) return
        fun at(x: Double, r: Double, h: Double = .0): Point =
            cut.offset(sin(x) * r, h, cos(x) * r).effectVec()

        for (wave in 0..1) {
            val u = (t - wave * 2.8) / 13.0
            if (u !in .0..1.0) continue
            val r = RiftPlane.NEAR + (cut.reach - RiftPlane.NEAR) * advance(u)
            val power = (1 - ease((u - .75) / .25)) * if (wave == 0) 1.0 else .35
            val tint = if (wave == 0) GOLD else ICE
            // World-space dimensions grow with depth so the moving edge
            // remains legible even several hundred blocks from the eye.
            val width = .065 + r * .0025
            val tailLength = 1.0 + r * .036
            var prev = at(-limit, r)
            var tail = at(-limit, max(RiftPlane.NEAR, r - tailLength))
            for (i in 1..steps) {
                val x = (2.0 * i / steps - 1) * limit
                val lead = at(x, r)
                val back = at(x, max(RiftPlane.NEAR, r - tailLength * (.65 + .65 * noise(i))))
                val intensity = power * (1 - ease((abs(x) / limit - .84) / .16))
                val bright = ink(tint, .23 * intensity)
                val clear = ink(tint, .0)
                c.quad(prev, lead, back, tail, bright, bright, clear, clear)
                c.line(prev, lead, width * 2.8, ink(tint, .25 * intensity))
                c.line(prev, lead, width, ink(CREAM, .8 * intensity))
                prev = lead
                tail = back
            }
        }
        for (i in 1..count(345, 100, 44)) {
            val x = (noise(i * 29) * 2 - 1) * limit
            val age = (t - noise(i * 87) * 5) / (7 + 11 * noise(i + 53))
            if (age !in .0..1.0) continue
            val r = RiftPlane.NEAR + (cut.reach - RiftPlane.NEAR) * advance(age)
            val h = (noise(59 + i) - .5) * (1 + 4 * age + .01 * r)
            val tint = if (i % 5 == 0) ICE else GOLD
            val tail = max(RiftPlane.NEAR, r - (1 + noise(i) * 4 + .025 * r) * (1 - age))
            c.line(at(x, r, h), at(x, tail, h),
                (.018 + .054 * noise(i * 17)) * (1 + r * .012), ink(tint, (1 - age) * fade), .0, ink(tint, .0))
        }
    }

    private fun stars(c: ProceduralCanvas) {
        if (gap < .003) return
        for (i in 1..count(1580, 520, 235)) {
            val speed = .007 + noise(i + 113) * .029
            val x = ((noise(i + 301) + speed * t) % 1 - .5) * 2 * span
            val sy = (noise(i + 611) * 2 - 1) * (.65 + .35 * sin(19 * x + .31 * t))
            val y = sy * abs(rim(x, 1)) * .91
            val u = (noise(i * 23) + t * .022) % 1
            val z = FRONT - .07 - .23 * u
            val size = (.00132 + .0033 * noise(i + 34).pow(5)) * z * life
            val a = p(x, y, z)
            val color = ink(blend(0x635ca3, if (i % 7 == 0) GOLD else ICE, noise(i + 1)))
            if (i % 6 == 0) c.line(a, p(x + .057 * (1 - u), y * .9, z + .01), size, color, .0, ink(0x544584))
            else c.point(a.x, a.y, a.z, size, color)
        }
    }

    private fun knots(c: ProceduralCanvas) {
        // The two white points are the first and current sight rays.
        for (side in signs) {
            val x = angle * side
            val w = if (side == 1) .025 else .018
            val at = p(x, .0, 2.5)
            for (s in signs) {
                c.line(at, p(x, s * w * 2.5, 2.5), .021, ink(CREAM), .002, ink(GOLD, .0))
                c.line(at, p(x + s * w * 6, .0, 2.5), .018, ink(CREAM), .0, ink(GOLD, .0))
                for (j in signs) c.line(p(x, w * s, 2.5), p(x + w * j * .62, .0, 2.5), .0065, ink(WHITE))
            }
        }
        for (i in 1..count(270, 100, 60)) {
            val q = (t * (.016 + .035 * noise(i)) + noise(i + 13)) % 1
            val x = (noise(141 + i) * 2 - 1) * span + q * .07
            val y = (noise(i * 51) - .5) * .22 * (1 - q).pow(2.0)
            val z = 2.5 + noise(i + 23) * 11
            val a = p(x, y, z)
            val size = (.002 + .004 * noise(i * 131)) * sin(PI * q)
            c.point(a.x, a.y, a.z, z * size, ink(if (i % 5 == 0) ICE else GOLD, sin(PI * q)))
        }
    }

    /** Wires bridge the cut while held. Each breaks at its own material
     * coordinate. The two ends recoil towards their respective lips. */
    private fun wires(c: ProceduralCanvas) {
        for (i in 1..count(125, 45, 22)) {
            val x = (2 * noise(i * 87) - 1) * span
            val spanX = (noise(i + 57) - .34) * (.42 - .11 * force)
            val recoil = if (held) .0 else ease((t - (noise(i) * 6.4 + x * .95)) / 4.5)
            if (recoil >= 1.0) continue
            val bow = (.008 + .025 * noise(i + 11)) * (1.15 - .72 * force) * sin(.22 * t + 7.1 * i)
            val z = 2.63 + .26 * noise(i * 3)
            val width = (.0024 + noise(i * 9) * .0011) * z
            val tint = if (i % 6 == 0) ICE else GOLD
            fun at(u: Double): Point {
                val xx = x + spanX * (u - .5)
                val yy = rim(xx, -1) * (1 - u) + rim(xx, 1) * u
                return p(xx, yy + bow * sin(PI * u), z + .1 * sin(PI * u))
            }
            for (s in signs) {
                val a = if (s > 0) 1.0 else .0
                val b = .5 + s * recoil * .5
                val base = at(a)
                val mid = at((a + b) * .5)
                val end = at(b)
                c.line(base, mid, width, ink(tint, .82), width * .88, ink(CREAM, .36))
                c.line(mid, end, width * .88, ink(CREAM, .36), width * .8, ink(WHITE, .56))
                if (recoil > .0) {
                    c.point(end.x, end.y, end.z, .021 * (1 - recoil), ink(WHITE))
                }
            }
        }
    }

    private fun cracks(c: ProceduralCanvas) {
        for (i in 1..(if (held) 28 else count(53, 43, 16))) {
            val side = if (i % 2 == 0) 1 else -1
            val grow = if (held) .17 * force else ease((t + .6 - i % 3) / 3.2) * (1 - ease((t - 5 - i % 7) / 6))
            if (grow <= .0) continue
            var x = (noise(i + 97) * 2 - 1) * span
            var y = rim(x, side)
            val dx = (noise(i + 166) - .34) * .27 * grow
            val dy = side * (.03 + .16 * noise(i + 630)) * grow
            var a = p(x, y, 3.14)
            for (j in 0..6) {
                x += dx / 7 + .035 * grow * (noise(i * 19 + j) - .5)
                y += dy / 7 + .018 * grow * (noise(i * 113 + j) - .5)
                val b = p(x, y, 3.14)
                val width = (.0065 + .006 * grow) * (1 - j / 9.0)
                c.line(a, b, width, ink(CREAM, .85), .7 * width, ink(GOLD, .72))
                if (j == 2 || j == 4) c.line(a, p(x - dx * .15, y + dy * .2, 3.14), width, ink(GOLD), .0, ink(GOLD, .0))
                a = b
            }
        }
    }

    private fun eject(c: ProceduralCanvas) {
        for (i in 1..count(950, 320, 126)) {
            val side = if (i % 2 == 0) 1 else -1
            val time = t - noise(i + 90) * 4.1
            if (time < .0) continue
            val age = time / (5.0 + 8 * noise(i + 181))
            if (age >= 1) continue
            val x = (noise(i * 41) * 2 - 1) * 1.65
            val z = 2.4 + 18 * noise(i * 23).pow(2)
            val travel = 1 - exp(-time * .19)
            val speed = .091 + noise(i + 345) * .54
            val rise = .02 + .50 * noise(i + 43).pow(2)
            val u = x + speed * travel
            val v = side * rise * travel + rim(x, side) * (1 - age)
            val tail = (.006 + .18 * noise(i * 67).pow(3)) * (1 - travel)
            val color = if (i % 7 == 0) ICE else if (i % 4 == 0) WHITE else GOLD
            val size = z * (.0027 + .0065 * noise(i + 71).pow(3)) * (1 - age)
            val a = p(u, v, z)
            if (i % 3 != 0 && tail > .0006) {
                c.line(a, p(u - tail, v - tail * side * rise / speed, z + .03),
                    size, ink(color, 1 - age), size * .46, ink(color, .0))
            } else c.point(a.x, a.y, a.z, size, ink(color, 1 - age))
        }
    }

    private fun light(c: ProceduralCanvas) {
        for (side in signs) {
            var a = p(-span, rim(-span, side), 3.1)
            for (i in 1..steps) {
                val x = (2.0 * (i - 1) / steps - 1) * span
                val nx = (2.0 * i / steps - 1) * span
                val b = p(nx, rim(nx, side), 3.1)
                // A fading skirt rather than a uniform additive strip.
                val skirt = side * (if (held) .021 else .045 + .038 * flash)
                val burning = ink(0xff7e18, (if (held) .12 else .21 + .11 * flash) * life)
                val clear = ink(0xff6c19, .0)
                c.quad(a, b, p(nx, rim(nx, side) + skirt, 3.1), p(x, rim(x, side) + skirt, 3.1),
                    burning, burning, clear, clear)
                c.line(a, b, .016 + .024 * flash, ink(0xff7e0c, (.30 + .17 * flash) * life))
                c.line(a, b, .008 + .006 * flash, ink(CREAM, life * .83))
                a = b
            }
        }
        if (held) {
            for (side in signs) flare(c, p(angle * side, .0, 2.5), cut.along, cut.normal, .054, .82)
        } else if (t < 7.0) {
            val x = -1.32 + 2.64 * ease((t + .2) / 7.0)
            for (s in signs) flare(c, p(x, rim(x, s), 2.64), cut.along, cut.normal, .17, 1 - ease((t - 4) / 3))
        }
        val size = if (held) .44 + .15 * sin(.26 * t) else flash
        if (size > .001) {
            c.line(cut.offset(-120.0, .0, 2.55).effectVec(), cut.offset(120.0, .0, 2.55).effectVec(),
                .006 + .013 * size, ink(CREAM, size))
        }
        for (i in 1..count(63, 26, 14)) {
            val x = ((noise(i + 51) + t * (if (held) .0012 else .022)) % 1 - .5) * 2 * span
            val side = if (i % 2 == 0) 1 else -1
            val y = rim(x, side)
            val h = (.7 + .61 * sin(t * .39 + i)) * life
            val a = p(x, y, 2.88)
            for (s in signs) {
                c.line(a, p(x + s * .068 * h, y, 2.88), .018 * h, ink(CREAM, h), .0, ink(GOLD, .0))
                c.line(a, p(x, y + s * .025 * h, 2.88), .010 * h, ink(WHITE, h), .0, ink(GOLD, .0))
            }
        }
    }

    companion object {
        const val FRONT = 3.4
        private const val WHITE = 0xfffffb
        private const val CREAM = 0xffedb9
        private const val GOLD = 0xffb541
        private const val ICE = 0x9be8ff
        private val signs = intArrayOf(-1, 1)
        private val solid = ProceduralStyle()
        private val alpha = ProceduralStyle(pass = ProceduralPass.ALPHA)
        private val glow = ProceduralStyle(pass = ProceduralPass.ADDITIVE)

        fun contact(frame: ProceduralFrame, cut: RiftPlane) {
            // Hold a fine thread until the server returns the cut plane and terrain.
            val intensity = (1 - .6 * ease((frame.age - 1.5) / 3.5)) * (1 - ease((frame.age - 5) / 5))
            frame.layer("contact", glow) { c ->
                val a = cut.offset(-120.0, .0, 2.8).effectVec()
                val b = cut.offset(120.0, .0, 2.8).effectVec()
                c.line(a, b, .06, ink(GOLD, .26 * intensity))
                c.line(a, b, .014, ink(WHITE, intensity))
                flare(c, cut.offset(cut.slope * 2.8, .0, 2.8).effectVec(), cut.along, cut.normal, .11, intensity)
            }
        }

        private fun flare(c: ProceduralCanvas, at: Point, x: Vec3, y: Vec3, size: Double, amount: Double) {
            fun edge(a: Double, radius: Double) = Point(
                at.x + (x.x * cos(a) + y.x * sin(a)) * radius,
                at.y + (x.y * cos(a) + y.y * sin(a)) * radius,
                at.z + (x.z * cos(a) + y.z * sin(a)) * radius)
            for (radius in doubleArrayOf(size, size * 2.9)) {
                val color = if (radius == size) ink(CREAM, .81 * amount) else ink(0xff9b35, .32 * amount)
                val clear = ink(GOLD, .0)
                var last = edge(.0, radius)
                for (i in 1..20) {
                    val next = edge(i * PI / 10, radius)
                    c.triangle(at, last, next, color, clear, clear)
                    last = next
                }
            }
            for (s in signs) {
                c.line(at, edge(.0, s * 5.7 * size), size * .32, ink(CREAM, amount), .0, ink(GOLD, .0))
                c.line(at, edge(PI / 2, s * 2.6 * size), size * .13, ink(WHITE, amount), .0, ink(GOLD, .0))
            }
        }

        fun pin(frame: ProceduralFrame, eye: Vec3, tip: Vec3) {
            val basis = if (abs(tip.y) > .95) Vec3(1.0, .0, .0) else Vec3(.0, 1.0, .0)
            val right = tip.cross(basis).normalize()
            val up = right.cross(tip)
            val at = tip.scale(2.8)
            val center = at.effectVec()
            val pulse = 1.0 + .10 * cos(frame.age * .38)
            fun offset(x: Double, y: Double) = at.add(right.scale(x)).add(up.scale(y))
            frame.layer("pin", glow) { c ->
                flare(c, center, right, up, .092 * pulse, .96)
                for (i in 0..7) {
                    val a = PI * i / 4
                    val r = when (i % 4) { 0 -> .225; 2 -> .113; else -> .048 }
                    c.line(center, offset(cos(a) * r * pulse, sin(a) * r * pulse).effectVec(),
                        .015, ink(CREAM), .0, ink(GOLD, .0))
                }
                for (i in 1..100) {
                    val r = (1.0 - (noise(i) + .023 * frame.age) % 1)
                    val a = i * 2.4 + r * 1.1
                    val p = offset(.54 * cos(a) * r, .54 * sin(a) * r)
                    c.point(p.x, p.y, p.z, .016 * (1 - r), ink(GOLD, 1 - r))
                }
            }
            for (s in signs) {
                fun q(x: Double, y: Double) = eye.add(offset(x, y * s))
                GlassOptics.shear(q(-.18, .0), q(.18, .0), q(-.18, .14), q(.18, .14), .065, -1.0, false)
            }
        }
    }
}
