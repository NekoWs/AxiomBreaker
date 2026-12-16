package work.nekow.axiombreaker

import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal fun focusScale(distance: Double) = .14 + .86 * (distance / 16).coerceIn(.0, 1.0)

/** Circle of tangency of the sight lines to the black sphere. The luminous
 * edge follows its apparent outline even when viewed across or under the seal. */
internal class UmbraRim(eye: Vec3, radius: Double) {
    private val normal = if (eye.lengthSqr() > 1e-8) eye.normalize() else Vec3(.0, .0, -1.0)
    private val right = if (normal.horizontalDistanceSqr() < 1e-6) Vec3(1.0, .0, .0)
        else Vec3(-normal.z, .0, normal.x).normalize()
    private val up = right.cross(normal)
    private val ratio = radius / maxOf(eye.length(), radius * 1.05)
    private val center = normal.scale(radius * ratio)
    private val size = radius * sqrt(1 - ratio * ratio)

    fun at(angle: Double, width: Double = .0): Vec3 {
        val r = size + width
        return center.add(right.scale(cos(angle) * r)).add(up.scale(sin(angle) * r))
    }
}

/** The target remains in the opening between the wings until the first blow.
 * After the second, the last illuminated edge collapses to a single point. */
internal class Rupture(private val mesh: CanvasMesh) {
    private var scale = 1.0

    fun render(age: Double, distance: Double) {
        scale = focusScale(distance)
        val m = EclipseMotion(age)
        if (m.consume < 1) Seraph(mesh, m, scale).render()
        if (m.fold < -1) halo(m)
        if (m.cut > -7 && m.fold < .0) sever(m)
        if (m.voidRadius > .001) singularity(m)
        if (m.still > .0) mesh.grain(Vec3.ZERO, .27 * m.still * scale, WHITE)
        if (m.scar > .0) scar(m)
    }

    // The stage compresses Y. Circular seals, unlike the horizontal cut,
    // should read as circles in world space.
    private fun point(x: Double, y: Double, z: Double) =
        Vec3(x, y / Manifestation.VERTICAL_SCALE, z).scale(scale)

    private fun halo(m: EclipseMotion) {
        val t = m.age - SpellTiming.LIFT
        val open = ease(t / 13)
        val strength = open * (1 - ease((m.fold + 8) / 7))
        if (strength < .01) return
        val r = (3.16 + .23 * sin(t * .13) + .96 * m.recoil) * (.54 + .46 * strength)
        val rotation = .012 * t + .67 * m.recoil
        fun at(a: Double, distance: Double) =
            point(distance * cos(a), distance * sin(a), 1.78 + .41 * sin(a - rotation))
        val n = if (mesh.crowded) 48 else 96
        for (i in 0 until n) {
            val a = TURN * i / n + rotation
            val b = a + TURN / n
            val width = strength * scale
            val p = at(a, r)
            mesh.line(p, at(b, r), .109 * width, WHITE)
            if (i % (n / 12) != 0) {
                mesh.line(at(a, r + .36), at(b, r + .36), .055 * width, GOLD)
            } else {
                val tip = at(a, r + strength * (if (i % (n / 4) == 0) 2.74 else 1.16))
                mesh.panel(p, at(a + .078, r + .45), tip, at(a - .078, r + .45), WHITE, GOLD)
                mesh.line(p, at(a, r - strength * .72), .134 * width, GOLD, .0, WHITE)
            }
        }
    }

    private fun sever(m: EclipseMotion) {
        val fade = 1 - ease((m.cut - 4) / 10)
        val hit = m.cutHit
        val split = ease((m.cut + .6) / 5) * fade
        val reach = m.sweep * fade
        // Pull both ends in with the wings before the tips cross in front.
        val lead = m.cutFront * fade
        val end = m.cutTail * fade
        fun along(x: Double, dy: Double, z: Double) = point(x, x * EclipseMotion.CUT_ANGLE + dy, z)
        val charge = ease((m.cut + 7) / 4) * (1 - ease((m.cut + 2) / 2))
        if (charge > .0) {
            val a = along(lead, .0, -.66)
            mesh.line(a, along(lead, 3.9 * charge, -.66), .23 * scale * charge, WHITE, .0, GOLD)
            mesh.line(a, along(lead, -3.9 * charge, -.66), .23 * scale * charge, WHITE, .0, GOLD)
        }
        if (reach <= .001) return
        // The pixel grid preserves hairlines even at sub-pixel widths. Cool
        // the trace to embers so it cannot flash white again as it closes.
        val heat = if (mesh.pixelSamples) ease(fade * 1.75) else 1.0
        val white = blend(BLACK, WHITE, heat)
        val gold = blend(BLACK, GOLD, heat)
        val n = if (mesh.crowded) 32 else 60
        // As the cut develops, what was a line becomes a hole with two
        // independently torn edges. The black interior outlasts the glare.
        for (side in -1..1 step 2) {
            fun plane(x: Double) = -.39 + .0056 * x * x * split
            var last = along(lead, .0, plane(lead))
            var edge = last
            for (i in 1..n) {
                val u = i.toDouble() / n
                val x = lead + (end - lead) * u
                val belly = sin(PI * u).pow(.64)
                val noise = sin(x * 2.19 + side) * .31 + sin(x * 7.65) * .13
                val depth = (1.12 * hit + (2.13 + noise) * split) * belly
                val p = along(x, .0, plane(x))
                val q = along(x, side * depth, plane(x) + depth * .23)
                mesh.panel(last, p, q, edge, BLACK, 0x240f17)
                mesh.line(edge, q, scale * (.24 * hit + .14 * split), gold, .07 * scale * reach, white)
                if (i % 2 == 0) {
                    val spark = along(x - 4.8 * split, side * depth * (1.4 + noise), plane(x) + noise * 3)
                    mesh.line(spark, spark.add(4.6 * scale * reach, .14, .0), .108 * scale * reach, white, .0, gold)
                }
                last = p
                edge = q
            }
        }
        val shoulder = along(lead + (end - lead) * (.12 + .38 * m.sweep), .0, -.72)
        val w = (.18 * reach + .86 * hit) * scale
        mesh.line(along(lead, .0, -.72), shoulder, .0, white, w, white)
        mesh.line(shoulder, along(end, .0, -.72), w, white, .0, gold)
        if (hit > .0) for (i in 0..15) {
            val a = i * 2.39996
            val p = along(lead, .0, -.72)
            mesh.line(p, p.add(-cos(a) * 4 * hit * scale, 5 * sin(a) * hit * scale, .0),
                .17 * scale * hit, WHITE, .0, GOLD)
        }
    }

    private fun singularity(m: EclipseMotion) {
        val r = m.voidRadius
        val energy = (r / 5).coerceAtMost(1.0) * m.rimLight
        val n = if (mesh.crowded) 56 else 96
        fun ring(a: Double, radius: Double, z: Double = .0) =
            point(cos(a) * radius, sin(a) * radius, z)
        // The shell stays in world space as viewers circle around it.
        val sectors = if (mesh.crowded) 28 else 48
        val rows = if (mesh.crowded) 10 else 16
        var last = Array(sectors) { point(.0, .0, -r) }
        for (row in 1..rows) {
            val latitude = PI * row / rows
            val radius = sin(latitude) * r
            val z = -cos(latitude) * r
            val next = Array(sectors) { ring(TURN * it / sectors, radius, z) }
            for (i in last.indices) {
                val j = (i + 1) % sectors
                mesh.panel(last[i], last[j], next[j], next[i], BLACK)
            }
            last = next
        }
        if (energy <= .001) return
        val eye = Vec3(mesh.eye.x, mesh.eye.y * Manifestation.VERTICAL_SCALE, mesh.eye.z).scale(1 / scale)
        val outline = UmbraRim(eye, r)
        fun limb(a: Double, width: Double = .0): Vec3 {
            val v = outline.at(a, width)
            return point(v.x, v.y, v.z)
        }
        for (i in 0 until n) {
            val a = TURN * i / n
            val b = TURN * (i + 1) / n
            val sheen = (.5 + .5 * sin(3 * (a - m.orbit))).pow(3)
            val p = limb(a)
            val q = limb(b)
            val edge = (.071 + .33 * sheen + .22 * m.foldHit) * energy
            val rim = blend(0xed6a18, WHITE, sheen)
            mesh.panel(p, q, limb(b, edge), limb(a, edge), WHITE, rim)
            val k = sin(i * 41.37)
            val end = limb(a + .16, energy * (1.53 + 1.36 * k + 2 * m.foldHit))
            mesh.line(p, end, (.065 + .084 * sheen) * energy * scale, GOLD, .0, rim)
        }
        // Each wing leaves a hooked remnant. Its torn outside edge coils
        // around the void, then the entire strip goes through the rim.
        val steps = if (mesh.crowded) 14 else 26
        val crest = WingFold(m, 1, 1, .5).at(.5).length()
        val base = maxOf(.95 * r, crest * (1 - m.compression))
        val winding = (.76 + .62 * m.consume + .8 * m.compression) * m.rimLight
        repeat(6) { band ->
            val start = band * TURN / 6 + m.orbit
            val sweep = if (band % 2 == 0) 1.0 else .76
            var inside = ring(start, base)
            var outside = inside
            for (i in 1..steps) {
                val u = i.toDouble() / steps
                val a = start - u * winding
                val noise = sin(i * 8.3 + band * 11.7)
                val stretch = (.62 + .54 * m.foldHit) * sweep * u * u + .13 * u
                val d = minOf(base + r * stretch * m.rimLight, 10.7 / maxOf(.01, -sin(a)))
                val z = sin(start * 3 + 2.63 * u) * u * r * .77 * m.rimLight
                val belly = sin(u * PI) * energy
                val width = (.74 + .37 * noise + .31 * m.foldHit) * belly
                val p = ring(a, d, z)
                val q = ring(a, d + width, z - width * .56)
                mesh.panel(inside, outside, q, p, 0x170b10, blend(0x933317, BLACK, u))
                mesh.line(inside, p, (.14 + .19 * m.foldHit) * belly * scale, WHITE, .074 * belly * scale, GOLD)
                if (i % 3 != 0) mesh.line(outside, q, .11 * belly * scale, GOLD, .0, 0xff711a)
                inside = p
                outside = q
            }
        }
        val count = if (mesh.crowded) 64 else 148
        repeat(count) { i ->
            val t = (i * .618034 + (m.fold + 6) * (.034 + .011 * cos(i * 9.11))) % 1
            val a = i * 2.39996 + 1.71 * t * t
            val tailAngle = a - .23 * t
            val space = 11.8 / maxOf(.01, -sin(a), -sin(tailAngle)) - r
            val d = (1 - t) * minOf(6.5 + 4.8 * sin(i * 2.74), space * .78) * energy
            val z = cos(7.14 * i) * d
            val p = ring(a, r + d, z)
            val tail = ring(tailAngle, r + minOf(space, d + 2.65 * energy), z * 1.22)
            mesh.line(p, tail, (.112 + .079 * sin(i * 8.32)) * scale * energy * sin(PI * t),
                if (i % 4 == 0) WHITE else GOLD, .0, 0x9d3419)
        }
    }

    private fun scar(m: EclipseMotion) {
        val width = m.scar
        val length = 32.0 * (1 - ease((m.close - 3) / 13))
        for (side in -1..1 step 2) {
            val mid = point(.0, .0, -1.3)
            val knee = point(side * 4.7 * width, .0, -1.3)
            val end = point(side * length, .0, -1.3)
            mesh.line(mid, knee, (2.27 * m.flash + .15 * width) * scale, WHITE, .26 * width * scale, WHITE)
            mesh.line(knee, end, .26 * width * scale, WHITE, .0, GOLD)
        }
    }

    fun afterimage(elapsed: Double, ground: SealFloor) {
        val radius = SpellTiming.waveRadius(elapsed)
        val fade = 1 - ease((elapsed - 16) / 5)
        val wake = minOf(radius - .1, 4.8 * fade)
        val steps = if (mesh.crowded) 96 else 144
        fun bed(a: Double, r: Double, up: Double): Vec3 {
            val x = r * cos(a)
            val z = r * sin(a)
            return Vec3(x, ground.heightAt(x, z) + up, z)
        }
        // The leading edge stays on the same radius as the expanding damage.
        // The shadow is a moving annulus, never a replacement ground plane.
        for (i in 0 until steps) {
            val a = TURN * i / steps
            val b = TURN * (i + 1) / steps
            val p = bed(a, radius, .26)
            val q = bed(b, radius, .26)
            val inner = radius - wake * (.78 + .22 * sin(i * 11.42))
            val d = .47 * fade
            mesh.panel(p, q, bed(b, inner, .15), bed(a, inner, .15), BLACK, 0x402023)
            mesh.panel(p, q, bed(b, radius - d, .31), bed(a, radius - d, .31), WHITE, GOLD)
            val length = (2.4 + 2.1 * cos(i * 91.35)) * fade
            if (length > .05) {
                val tip = bed(a, maxOf(.0, radius - length), .42)
                mesh.line(p, tip, .135 * fade, WHITE, .0, GOLD)
                mesh.grain(p.add(.0, .41 * length, .0), .116 * fade, GOLD)
            }
        }
    }

    private companion object {
        const val TURN = 2 * PI
        const val WHITE = 0xfffce3
        const val BLACK = 0x030207
        const val GOLD = 0xffb244
    }
}
