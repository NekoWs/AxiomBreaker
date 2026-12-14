package work.nekow.axiombreaker.glass

import work.nekow.axiombreaker.CanvasMesh
import work.nekow.axiombreaker.SealMotion
import work.nekow.axiombreaker.SpellMesh
import work.nekow.axiombreaker.SpellTiming
import work.nekow.axiombreaker.blend
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.effectVec
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A working celestial globe. Its twelve stained glass leaves open around the halo. */
internal object Firmament {
    private const val TURN = 2 * PI
    private const val BLUE = 0x244790
    private const val NIGHT = 0x0d1038
    private const val ICE = 0x9deeff
    private const val BRASS = 0xaa6227
    private const val GOLD = 0xffc360
    private const val IVORY = 0xfffee1
    private const val Y = 10.2

    private fun polar(a: Double, r: Double, z: Double) = Vec3(r * cos(a), Y + r * sin(a), z)

    fun render(mesh: CanvasMesh, age: Double) = with(mesh) {
        if (age < 2) return@with
        val birth = ease((age - 2) / 21)
        val opening = ease((age - 25) / 33)
        val radius = 24.0 * birth
        if (age < 67) {
            vault(age, radius, opening)
            for (i in 0..11) window(age, radius, i)
        }
        if (age < 68) {
            val drift = ease((age - 44) / 24)
            dial(age, radius, drift)
            for (i in 0..2) orbit(age, radius, i, drift)
        }
        if (age <= 43) {
            val flare = ease((age - 2) / 7) * (1 - ease((age - 29) / 14))
            star(Vec3(.0, Y, -1.6), (4.3 + 1.4 * cos(age * .27)) * flare, .25 + age * .028, GOLD)
            star(Vec3(.0, Y, -1.9), 9.4 * flare, .0, IVORY)
        }
    }

    private fun SpellMesh.star(p: Vec3, size: Double, turn: Double, color: Int) {
        if (size < .01) return
        repeat(4) { index ->
            val angle = turn + index * PI / 2
            val extent = if (index % 2 == 0) .71 else 1.0
            fun point(a: Double, r: Double) = p.add(cos(a) * size * r, sin(a) * size * r, .0)
            panel(point(angle, extent), point(angle + PI / 4, .117), p.add(.0, .0, -.14),
                point(angle - PI / 4, .117), color, IVORY)
        }
    }

    private fun SpellMesh.vault(age: Double, radius: Double, opening: Double) {
        val space = 1 - ease((age - 40) / 27)
        val r = radius * space * (1 + .23 * opening)
        if (r < .1) return
        val turn = age * .014
        val plane = 9.1 + 22.0 * sin(opening * 2.56)
        repeat(96) { i ->
            val a = i * TURN / 96
            val b = a + TURN / 96
            val mid = blend(BLUE, 0x552d80, .5 + .5 * cos(a * 4 + turn))
            panel(polar(a, .0, plane), polar(b, .0, plane), polar(b, r * .64, plane), polar(a, r * .64, plane), NIGHT, mid)
            panel(polar(a, r * .64, plane), polar(b, r * .64, plane), polar(b, r, plane), polar(a, r, plane), mid, NIGHT)
        }
        repeat(320) { i ->
            val u = sqrt((i + .5) / 320)
            val a = i * 2.399963 + turn * (2 - u)
            val p = polar(a, u * r, plane - .2)
            val weight = .13 + .082 * cos(i * 43.3 + age * .4)
            if (i % 17 == 0) star(p, weight * 6, .0, ICE)
            else stroke(p, polar(a + .015 + .11 * opening, u * r, plane - .2), weight, GOLD, .03, IVORY)
        }
    }

    private fun SpellMesh.window(age: Double, radius: Double, i: Int) {
        val f = ease((age - 25 - i % 3 * 2.2) / 28)
        val released = ease((age - 41 - i % 3 * 2) / 22)
        val bloom = ease((age - 7 - i % 4 * 1.4) / 12)
        if (released == 1.0 || bloom == .0) return
        val a = i * TURN / 12 + .33 * (1 - bloom) + age * .007 + f * .53
        val hinge = radius * (.96 + .38 * released)
        val length = radius * .78 * (1 - released) * bloom
        val tilt = 2.76 * f
        // Rotate about each leaf's tangent. The tip folds away from the viewer
        // while the golden ribs stay attached to the edge of the dial.
        fun point(t: Double, lateral: Double, relief: Double): Vec3 {
            val r = hinge - cos(tilt) * length * t
            val depth = 6.7 + sin(tilt) * length * t + relief + released * 8
            val width = lateral * radius * .237 * (1 - released) * bloom
            return polar(a, r, depth).add(-sin(a) * width, cos(a) * width, .0)
        }
        val glass = if (i % 2 == 0) 0x2982b1 else 0x6766b6
        val ink = ((age - 6 - (i % 6) * 1.6) / 22).coerceIn(.0, 1.0)
        for (side in -1..1 step 2) {
            val foot = point(.0, .0, .0)
            val corner = point(.14, side * .91, .0)
            val waist = point(.57, side * .53, -.52)
            val jewel = point(.34, .0, -2.14)
            val tip = point(1.0, .0, .0)
            panel(foot, corner, waist, jewel, BLUE, glass)
            panel(jewel, waist, tip, tip, glass, ICE)
            stroke(foot, corner, .26, GOLD, .19, IVORY)
            stroke(corner, waist, .19, IVORY, .22, GOLD)
            stroke(waist, tip, .22, GOLD, .05, IVORY)
            stroke(jewel, corner, .13, ICE, .075, IVORY)
            val inset = point(.57, side * .29, -1.55)
            stroke(jewel, inset, .12, BRASS, .085, GOLD)
            stroke(inset, point(.86, .0, -.76), .085, GOLD)
            if (ink > .0 && ink < 1.0) {
                val head = if (ink <= .5) corner.lerp(waist, ink * 2) else waist.lerp(tip, 2 * ink - 1)
                star(head.add(.0, .0, -.12), .89 * sin(PI * ink), a + ink * PI, IVORY)
            }
        }
        star(point(.29, .0, -2.3), 1.6 * (1 - released) * bloom, a, GOLD)
    }

    private fun SpellMesh.dial(age: Double, radius: Double, drift: Double) {
        val r = radius * (1.035 + .74 * drift)
        val phase = age * .012 + .39 * ease((age - SpellTiming.GATE) / 17) + .66 * drift * drift
        val scale = 1 - drift
        repeat(144) { i ->
            val a = i * TURN / 144 - phase
            val b = a + scale * TURN / 144
            val light = SealMotion.crest(a, age)
            val z = 7.3 + 4 * drift * sin(a * 5) - 1.24 * light
            fun band(r0: Double, w: Double, light: Int, edge: Int) {
                panel(polar(a, r0, z), polar(b, r0, z), polar(b, r0 + w, z), polar(a, r0 + w, z), light, edge)
            }
            band(r, (.54 + .29 * light) * scale, blend(BRASS, ICE, light), GOLD)
            band(r + 1.82, .15 * scale, GOLD, IVORY)
            if (i % 12 == 0) {
                val end = r + 2.5 + (3.6 + 2.9 * light) * scale
                val node = polar(a, end, z)
                stroke(polar(a, r + .61, z), node, .25 * scale, GOLD)
                star(node, (1.85 + 1.39 * light) * scale, a + age * .031, IVORY)
                val next = polar(a + TURN / 12, end, z)
                val bend = polar(a + PI / 12, r + 2.33, z)
                stroke(node, bend, .095 * scale, GOLD)
                stroke(bend, next, .095 * scale, GOLD)
            } else {
                val h = (if (i % 3 == 0) 2.95 else 1.44) + 1.82 * light
                stroke(polar(a, r + .65, z), polar(a, r + h, z), .21 * scale, GOLD, .055 * scale, IVORY)
            }
        }
    }

    private fun CanvasMesh.orbit(age: Double, radius: Double, i: Int, drift: Double) {
        val phase = i * TURN / 3 + age * .026
        val tilt = .82 + .52 * sin(i * 1.77 + age * .061)
        val r = radius * (1.22 + i * .18 + drift * .8)
        val scale = 1 - drift
        val color = if (i == 1) ICE else GOLD
        fun point(t: Double): Vec3 {
            val u = r * cos(t)
            val v = r * sin(t) * cos(tilt)
            return Vec3(u * cos(phase) - v * sin(phase), Y + u * sin(phase) + v * cos(phase),
                6 + r * sin(tilt) * sin(t))
        }
        val offset = age * (.079 - .013 * i)
        if (pixelSamples && scale > .01 && r > .1) {
            // A single closed path keeps the tiny orbital grains finer than the glass behind them.
            orbitGrains(List(144) { point(it * TURN / 144 + offset).effectVec() }, color, IVORY, scale)
        }
        for (j in 0 until 144 step (if (pixelSamples) 48 else 1)) {
            val a = j * TURN / 144 + offset
            val start = point(a)
            if (j % 48 == 0) {
                val size = (1.31 - i * .24) * scale
                spike(start.add(.0, -size, .0), start.add(.0, size, .0), size * .72, BRASS, IVORY, .5)
                star(start.add(.0, .0, -1.1), size * 2, phase, color)
            }
            if (!pixelSamples) stroke(start, point(a + TURN / 144), (.09 + (j % 48) * .002) * scale, color, .12 * scale, IVORY)
        }
    }
}
