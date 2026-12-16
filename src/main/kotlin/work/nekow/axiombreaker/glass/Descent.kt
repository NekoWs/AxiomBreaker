package work.nekow.axiombreaker.glass

import work.nekow.axiombreaker.CanvasMesh
import work.nekow.axiombreaker.Manifestation
import work.nekow.axiombreaker.SealFloor
import work.nekow.axiombreaker.SpellTiming
import work.nekow.axiombreaker.blend
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.focusScale
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/** The last ray refracts at the captive and strikes the terrain directly below.
 * Draw in the seal's unscaled local space so both joints stay on their anchors. */
internal class Descent(private val mesh: CanvasMesh) {
    private fun source(skyY: Double) = Vec3(.0, skyY + SolarEclipse.Y * cos(SolarEclipse.PITCH),
        SolarEclipse.DEPTH + SolarEclipse.Y * sin(SolarEclipse.PITCH))

    // Additive pass for the original staff. Keep the falloff local to the
    // advancing stroke, including where it changes direction at the captive.
    fun light(age: Double, skyY: Double, focusY: Double, ground: SealFloor, distance: Double) {
        val m = EclipseMotion(age)
        val focus = Vec3(.0, focusY, .0)
        val scale = focusScale(distance)
        fun spill(a: Vec3, b: Vec3, width: Vec3, tint: Int, power: Double) {
            mesh.glow(a, b, b.add(width), a.add(width), tint, power)
            mesh.glow(a, b, b.subtract(width), a.subtract(width), tint, power)
        }
        fun flare(center: Vec3, width: Double, height: Double, tint: Int, power: Double, angle: Double = .0) {
            val c = cos(angle) * scale
            val s = sin(angle) * scale
            var last = center.add(width * c, width * s, .0)
            for (i in 1..24) {
                val a = i * PI / 12
                val x = width * cos(a)
                val y = height * sin(a)
                val next = center.add(x * c - y * s, x * s + y * c, .0)
                val u = center.lerp(last, .34)
                val v = center.lerp(next, .34)
                mesh.glow(center, center, u, v, tint, power, power * .32)
                mesh.glow(u, v, next, last, tint, power * .32)
                last = next
            }
        }
        if (m.cutHit > .0) {
            val c = cos(EclipseMotion.CUT_ANGLE)
            val s = sin(EclipseMotion.CUT_ANGLE)
            val axis = Vec3(c, s * Manifestation.VERTICAL_SCALE, .0).scale(scale)
            val across = Vec3(-s, c * Manifestation.VERTICAL_SCALE, .0).scale(2.6 * scale)
            val a = focus.add(axis.scale(m.cutTail))
            val b = focus.add(axis.scale(m.cutFront))
            val p = a.lerp(b, .5).add(.0, .0, -2.21 * scale * m.sweep)
            for (side in -1..1 step 2) {
                val edge = p.add(across.scale(side.toDouble()))
                mesh.glow(p, p, edge, a, 0xff9438, .72 * m.cutHit)
                mesh.glow(p, p, edge, b, 0xff9438, .72 * m.cutHit)
            }
            flare(p, 5.2, 3.3, GOLD, .82 * m.cutHit)
        }
        if (age in 121.0..146.0) {
            val p = focus.add(.0, .0, -.78 * scale)
            for (i in 0..8) {
                val hit = PrismMotion.impulse(age, PrismMotion.hitAt(i), 1.02)
                if (hit > .0) flare(p, 3.1, 2.1, PrismMotion.tintAt(i), .58 * hit)
            }
            for (cut in Shear.entries) {
                val hit = PrismMotion.impulse(age, cut.hit, 1.65)
                if (hit <= .0) continue
                val width = 6.5 + 1.15 * cut.ordinal + 3.2 * (1 - hit)
                flare(p, width, 2.48, PrismMotion.tintAt(cut.pane), .96 * hit, cut.angle)
                flare(p, 3.0, 2.7, WHITE, .62 * hit)
            }
        }
        if (m.descent > .0) {
            val sun = source(skyY)
            val floor = ground.above(Vec3.ZERO)
            val width = Vec3(3.1 * scale, .0, .0)
            val power = (.3 + .7 * m.flash) * (1 - ease((m.close - 1) / 6))
            spill(sun, sun.lerp(focus, m.descent), width, GOLD, .57 * power * m.descent)
            spill(focus, focus.lerp(floor, m.groundStrike), width, GOLD, .62 * power * m.groundStrike)
            flare(focus.add(.0, .0, -.61), 9.3, 5.8, GOLD, .87 * m.flash)
            flare(floor, 9.4, 3.6, 0xff9231, power * m.groundStrike)
        }
    }

    fun render(age: Double, skyY: Double, focusY: Double, ground: SealFloor, distance: Double) {
        val m = EclipseMotion(age)
        val t = m.close
        val scale = focusScale(distance)
        val sun = source(skyY)
        val focus = Vec3(.0, focusY, .0)
        val floor = ground.above(Vec3.ZERO)
        val weight = scale * (.38 + .62 * m.flash) * (1 - ease((t - 1) / 6))
        if (weight > .001) {
            val edge = sun.lerp(focus, m.descent)
            shaft(sun, edge, weight * m.descent, taper = false)
            if (m.groundStrike > .0) {
                shaft(focus, focus.lerp(floor, m.groundStrike), weight * m.groundStrike, taper = true)
            }
            // Paired vanes run down the ray in perspective, then snap flat at the joint.
            for (i in 0..2) {
                val u = ease((t + 6 - .62 * i) / 5)
                val p = sun.lerp(focus, u)
                val span = (6.7 - 1.35 * i) * weight * sin(PI * u)
                if (span < .02) continue
                for (side in -1..1 step 2) {
                    val tip = p.add(side * span, span * (.68 + .23 * i), .0)
                    val knee = p.add(side * span * .32, .04 * span, .0)
                    mesh.panel(p, knee, tip, knee.add(.0, .21 * span, .0), GOLD, WHITE)
                    mesh.line(tip, knee, .04 * weight, ICE, .25 * weight, WHITE)
                }
            }
        }
        if (t >= .0 && t < 13) backwash(t, ground, scale)
    }

    private fun shaft(start: Vec3, end: Vec3, power: Double, taper: Boolean) {
        if (power < .001) return
        // The view grid scans a bounding rectangle per triangle. Split long
        // oblique strokes so a side view doesn't spend its budget on empty sky.
        fun ray(p: Vec3, q: Vec3, from: Double, to: Double, color: Int, tip: Int) {
            val steps = if (mesh.pixelSamples) ceil(p.distanceTo(q) / 8).toInt() else 1
            if (steps <= 1) return mesh.line(p, q, from, color, to, tip)
            var last = p
            var width = from
            var tint = color
            for (i in 1..steps) {
                val u = i.toDouble() / steps
                val next = p.lerp(q, u)
                val w = from + (to - from) * u
                val ink = blend(color, tip, u)
                mesh.line(last, next, width, tint, w, ink)
                last = next
                width = w
                tint = ink
            }
        }
        val wide = 1.44 * power
        val thin = .41 * power
        val a = if (taper) wide else thin
        val b = if (taper) thin else wide
        ray(start, end, a, b, WHITE, WHITE)
        for (side in -1..1 step 2) {
            val near = start.add(side * a * .88, .0, .0)
            val far = end.add(side * b * .88, .0, .0)
            ray(near, far, a * .29, b * .29, GOLD, WHITE)
            val middle = near.lerp(far, .56).add(side * power, .0, .0)
            ray(near, middle, .0, .12 * power, ICE, GOLD)
            ray(middle, far, .12 * power, .0, GOLD, ICE)
        }
    }

    // Every splinter starts behind the damaging annulus. Its foot and its
    // rising edge follow the same terrain profile as the existing wave.
    private fun backwash(t: Double, ground: SealFloor, scale: Double) {
        val radius = SpellTiming.waveRadius(t)
        val energy = scale * (.58 + .42 * ease(t / 1.4)) * (1 - ease((t - 2) / 11))
        val count = if (mesh.crowded) 24 else 48
        repeat(count) { i ->
            val a = i * 2 * PI / count
            val noise = sin(i * 53.17)
            val height = (if (i % 4 == 0) 5.4 else 2.5) * (1 + .36 * noise) * energy
            val p = Vec3(cos(a), .0, sin(a))
            val foot = ground.above(p.scale(radius * (.51 + .12 * noise)))
            val tip = ground.above(p.scale(radius)).add(.0, height, .0)
            val color = if (i % 4 == 0) GOLD else ICE
            mesh.line(foot, tip, (.24 + .12 * noise) * energy, WHITE, .0, color)
            mesh.grain(tip, .17 * energy, color)
        }
    }

    private companion object {
        const val GOLD = 0xffb64b
        const val WHITE = 0xffffef
        const val ICE = 0x9ae9ff
    }
}
