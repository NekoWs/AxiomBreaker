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
import kotlin.math.cos
import kotlin.math.sin

// The seal's local Y axis goes from the captive straight to the terrain.
// Neither the light pass nor the solid column knows the position of the sky.
internal class Descent(private val mesh: CanvasMesh) {
    fun light(age: Double, focusY: Double, ground: SealFloor, distance: Double) {
        val m = EclipseMotion(age)
        val focus = Vec3(.0, focusY, .0)
        val scale = focusScale(distance)
        fun spill(a: Vec3, b: Vec3, width: Vec3, tint: Int, power: Double) {
            // A half-ellipse at either end removes the square ends of a
            // projected strip without changing the actual column's length.
            for (dir in -1..1 step 2) {
                val side = width.scale(dir.toDouble())
                mesh.glow(a, b, b.add(side), a.add(side), tint, power)
                for (end in -1..1 step 2) {
                    val p = if (end < 0) a else b
                    var last = p.add(side)
                    for (i in 1..6) {
                        val angle = i * PI / 12
                        val next = p.add(side.scale(cos(angle))).add(.0, -end * width.length() * .58 * sin(angle), .0)
                        mesh.glow(p, p, last, next, tint, power)
                        last = next
                    }
                }
            }
        }
        // Billboard the glow around the vertical axis, including in profile.
        val angle = kotlin.math.atan2(mesh.eye.x, -mesh.eye.z)
        fun flare(center: Vec3, width: Double, height: Double, tint: Int, power: Double) {
            val c = cos(angle) * scale
            val s = sin(angle) * scale
            var last = center.add(width * c, .0, width * s)
            for (i in 1..24) {
                val a = i * PI / 12
                val x = width * cos(a)
                val y = height * sin(a)
                val next = center.add(x * c, y * scale, x * s)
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
        if (age in 120.72..PrismMotion.lastPass + 1.02) {
            val p = focus.add(.0, .0, -.78 * scale)
            for (i in 0..8) {
                val hit = PrismMotion.impulse(age, PrismMotion.hitAt(i), 1.02)
                if (hit > .0) flare(p, 3.1, 2.1, PrismMotion.tintAt(i), .58 * hit)
            }
        }
        if (m.charge > .0) flare(focus, 4.1, 3.6, ICE, .5 * m.charge)
        if (m.column <= .0) return
        val floor = ground.above(Vec3.ZERO)
        val head = m.front(focus, floor)
        val width = Vec3(cos(angle), .0, sin(angle)).scale(scale * m.column)
        spill(focus, head, width.scale(5.7), GOLD, .52 * m.column)
        spill(focus, head, width.scale(2.8), WHITE, .81 * m.column)
        flare(focus, 6.8, 4.8, GOLD, .74 * m.column)
        flare(head, 5.3 + 8.4 * m.groundStrike, 3.9, 0xffa43a, m.column)
    }

    fun render(age: Double, focusY: Double, ground: SealFloor, distance: Double) {
        val m = EclipseMotion(age)
        val scale = focusScale(distance)
        val focus = Vec3(.0, focusY, .0)
        val floor = ground.above(Vec3.ZERO)
        if (m.charge > .0) gather(m, focus, scale)
        if (m.column > .0) shaft(m, focus, m.front(focus, floor), scale)
        if (m.close >= .0 && m.close < 13) backwash(m.close, ground, scale)
    }

    // A light pressure ring contracts around the suspended target. The
    // centre remains open as the last free fragments drift past it.
    private fun gather(m: EclipseMotion, focus: Vec3, scale: Double) {
        val pinch = ease((m.close + 11) / 8.6)
        val width = m.charge * scale
        val radius = (6.6 - 6.28 * pinch) * scale
        val n = if (mesh.crowded) 48 else 96
        fun point(a: Double, r: Double, y: Double) = focus.add(cos(a) * r, y, sin(a) * r)
        for (i in 0 until n) {
            val a = i * 2 * PI / n
            val b = (i + 1) * 2 * PI / n
            val heat = .5 + .5 * cos(a * 6 + m.close * .46)
            val w = (.06 + .25 * heat * heat) * width
            val p = point(a, radius, .0)
            val q = point(b, radius, .0)
            val y = (.14 + .38 * heat) * width
            mesh.line(p, q, w, if (i % 3 == 0) GOLD else ICE, w, WHITE)
            mesh.glow(p, q, q.add(.0, y, .0), p.add(.0, y, .0), ICE, .56 * m.charge)
            val u = (i * .61803399 + .095 * m.close).mod(1.0)
            val height = (u - 1) * (1 - u) * (3.2 + 2.3 * cos(2.42 * i)) * scale
            val dust = point(a, radius * (.22 + .78 * u), height)
            mesh.grain(dust, .17 * width * sin(u * PI), if (i % 4 == 0) GOLD else WHITE)
        }
    }

    // A continuous, fluted column. Every cross section shares the same X/Z
    // centre. The waist flashes open on impact and collapses from the outside.
    private fun shaft(m: EclipseMotion, top: Vec3, bottom: Vec3, scale: Double) {
        val w = m.column * scale
        val pulse = ease((m.close + .4) / .7) * (1 - ease((m.close - .7) / 3.6))
        val n = if (mesh.crowded || mesh.pixelSamples) 12 else 24
        val radius = w * (1.06 + .76 * pulse)
        val shoulder = top.lerp(bottom, .08)
        val skirt = bottom.lerp(top, .32 * (1 - m.groundStrike))
        mesh.line(top, shoulder, .03 * w, WHITE, radius * 1.46, WHITE)
        mesh.line(shoulder, skirt, radius * 1.46, WHITE, radius * 1.75, WHITE)
        if (m.groundStrike < 1.0) mesh.line(skirt, bottom, radius * 1.75, WHITE, .02 * w, WHITE)
        for (i in 0 until n) {
            val a = 2 * PI * i / n
            val b = 2 * PI * (i + 1) / n
            val ripple = cos(7 * a + m.close * .38)
            val color = if (i % 3 == 0) ICE else GOLD
            val u = Vec3(cos(a), .0, sin(a))
            val v = Vec3(cos(b), .0, sin(b))
            val s = radius * (.87 + .26 * ripple)
            val e = radius * (.88 + .54 * pulse + .13 * ripple)
            val root = shoulder.add(u.scale(s))
            val root2 = shoulder.add(v.scale(s))
            val foot = skirt.add(u.scale(e))
            val foot2 = skirt.add(v.scale(e))
            mesh.panel(top, top, root2, root, color, WHITE)
            mesh.panel(root, root2, foot2, foot, WHITE, blend(WHITE, color, .32 + .28 * ripple))
            if (m.groundStrike < 1.0) mesh.panel(foot, foot2, bottom, bottom, WHITE, ICE)
            mesh.line(root, foot, .076 * w, color, .18 * w, WHITE)
            // A short starburst at the source makes the instant of release
            // visible in profile as well as from the caster's side.
            val flash = w * (1 - ease((m.close - .2) / 2.4))
            if (flash > .01) {
                val reach = (if (i % 3 == 0) 5.35 else 2.85) + 1.3 * ripple
                val point = top.add(u.scale(reach * flash)).add(.0, (.46 + 1.55 * ripple) * flash, .0)
                val base = top.add(u.scale(.64 * flash))
                val side = Vec3(-u.z, .0, u.x).scale(.43 * flash)
                mesh.panel(base, base.add(side), point, base.add(.0, .41 * flash, .0), WHITE, color)
                mesh.line(base, point, .24 * flash, WHITE, .003, color)
            }
            // Narrow descending caustics remain parallel even from behind.
            val d = u.scale(radius * (1.45 + .41 * sin(5 * a)))
            val t = (i * .618034 + .31 * m.close).mod(1.0)
            val end = shoulder.lerp(skirt, t).add(d)
            val start = shoulder.lerp(skirt, maxOf(.0, t - .46)).add(d)
            mesh.line(start, end, .002, color, .17 * w * sin(PI * t), WHITE)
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
            val height = (if (i % 4 == 0) 6.4 else 2.5) * (1 + .46 * noise) * energy
            val p = Vec3(cos(a), .0, sin(a))
            val foot = ground.above(p.scale(radius * (.51 + .12 * noise)))
            val tip = ground.above(p.scale(radius)).add(.0, height, .0)
            val color = if (i % 4 == 0) GOLD else ICE
            val side = Vec3(-p.z, .0, p.x).scale(energy * (.33 + .19 * noise))
            val ridge = foot.lerp(tip, .26).add(p.scale(.68 * energy))
            mesh.panel(foot, foot.add(side), tip, ridge, GOLD, WHITE)
            mesh.panel(foot, ridge, tip, foot.subtract(side), WHITE, color)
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
