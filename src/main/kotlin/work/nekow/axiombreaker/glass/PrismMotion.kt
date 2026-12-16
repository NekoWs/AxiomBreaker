package work.nekow.axiombreaker.glass

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.ease
import kotlin.math.*

/** One material coordinate system from the first reflection through impact.
 * Points are in unscaled stage space, relative to the ground target. */
internal class PrismMotion(val age: Double, val focus: Double, viewScale: Double) {
    val m = EclipseMotion(age)
    val opticalAngle = m.turn + .68 * sin(m.turn) + .52 * m.roll
    val center = Vec3(.0, focus, .0)
    // Resolve the near-camera framing during the long draw, so the glass
    // keeps a stable world scale throughout the crossing and fracture.
    val scale = viewScale + (1 - viewScale) * ease((age - 73) / 45)
    private val draw = ease((age - 107) / 8)
    private val lock = ease((age - 88) / 17)

    inner class Petal(val index: Int) {
        private val entry = lanes[index]
        val elapsed = age - entry.hit
        val tint = tintAt(index)
        val separating = elapsed > .0
        val open = ease((age - 55 - (index * 4 % 9) * 1.57) / 12)
        val angle = opticalAngle + index * 2 * PI / 9 + .45 * sin(index * 4.71 + m.fold * .29)
        // Light travels down the rib only once, as the faces separate.
        val crack = elapsed * 6.2
        val glimmer = ((elapsed + .32) / 2.16).coerceIn(.0, 1.0)
        val power = open * (.63 + .37 * draw)

        private val azimuth = entry.angle + (1 - lock) * (.49 * (1 - open) + .075 * sin(age * .13 + index))
        val axis = Vec3(cos(azimuth), sin(azimuth), entry.depth).normalize()
        private val tangent = Vec3(-sin(azimuth), cos(azimuth), .0)
        private val bank = (.64 - .38 * draw) * sin(index * 2.71) + 2.42 * (draw - 1) - PI * draw +
            .24 * sin(angle) * (1 - lock)
        val edge = tangent.scale(cos(bank)).add(axis.cross(tangent).scale(sin(bank)))
        private val ridge = axis.cross(edge)
        private val length = (7.65 + .58 * cos(index * 4.6)) * open
        private val ready = 9.25 + .82 * sin(2.3 * index)

        // Match speed at contact, then let the fragments coast out of the cut.
        private fun pass(): Double {
            if (elapsed < -3) return 5.7 + (ready - 5.7) * draw +
                (1 - lock) * (2.8 * (1 - open) + .43 * sin(angle))
            if (elapsed < 0) return ready * (1 - ((elapsed + 3) / 3).pow(2))
            val u = (elapsed / 3.5).coerceAtMost(1.0)
            return -(length + EXIT) * ease(u) - (2 * ready / 3) * 3.5 * u * (1 - u).pow(2)
        }

        private val pivot = axis.scale(pass() + length * .5)
        private fun stage(v: Vec3) = center.add(scale * v.x, scale * v.y * .76, scale * v.z)
        val tip = stage(pivot.subtract(axis.scale(length * .5)))
        val tail = stage(pivot.add(axis.scale(length * .5)))
        // The passing glints stay on the incoming axis.
        fun lane(r: Double): Vec3 {
            val line = Vec3(cos(entry.angle), sin(entry.angle), entry.depth).normalize()
            return stage(line.scale(r))
        }

        fun at(t: Double, side: Double): Vec3 {
            // Long straight leading edge, a raised spine and clipped shoulders.
            val shoulder = if (t < .72) t / .72 else (1 - t) / .28
            val width = open * 1.40 * shoulder * (.84 + .16 * sin(PI * t))
            val across = width * (side + .13 * sin(PI * t))
            val relief = width * (.36 * (1 - abs(side)) + .18 * side * (t - .5))
            return stage(pivot.add(axis.scale((t - .5) * length)).add(edge.scale(across)).add(ridge.scale(relief)))
        }

        fun nodes(): Array<Vec3> = Array((STEPS + 1) * 3) { k ->
            val row = k / 3
            val side = k % 3 - 1
            val interior = row in 1 until STEPS
            val t = (row + if (interior) .26 * sin(18.73 * k + index) else .0) / STEPS
            val offset = if (interior && side == 0) .23 * sin(k * 5.13 + index) else side.toDouble()
            at(t, offset)
        }
    }

    /** The original faces fan out in the direction of travel. The common
     * motion brakes first, leaving each fragment to drift and tumble alone. */
    inner class Passage(val incoming: Petal) {
        val source = incoming.nodes()
        private val forward = incoming.lane(-1.0).subtract(center).normalize()
        private val across = Vec3(-forward.y, forward.x, .0).normalize()
        private val depth = forward.cross(across)

        fun piece(k: Int): Piece {
            val face = faces[k]
            val original = face.triangle(source)
            val row = (face.a / 3 + face.b / 3 + face.c / 3) / (3.0 * STEPS)
            val t = incoming.elapsed - 1.46 * row
            if (t <= .0) return Piece(original, .0, 1.0)
            val seed = k * 2.39996 + incoming.index * 4.61
            val life = 12.6 + 3.4 * sin(seed * 1.61)
            val power = 1 - ease((t - life * .33) / (.67 * life))
            if (power <= .0) return Piece(original, 1.0, .0)

            // Both velocity and spin start at zero relative to the intact face.
            val free = ease(t / 2.1)
            val drift = t * t / (t + 1.8)
            val fan = 1 - exp(-drift * .49)
            val reach = (2.1 + 1.5 * cos(seed * 2.13)) * (fan + .070 * drift)
            val out = (1.72 + 1.25 * sin(seed * 1.33)) * (fan + .058 * drift)
            val a = seed + .053 * drift * sin(seed * 2.71)
            val spread = across.scale(cos(a) * reach).add(depth.scale(sin(a) * reach))
            val lift = drift * (.24 + .15 * sin(seed * .67))
            val pos = original.center.add(forward.scale(out)).add(spread).add(.0, lift, .0)
            // Let the lower stream skim the seal even when viewed from below.
            val pivot = pos.add(.0, max(.0, focus - 11.15 - pos.y), .0)
            val spin = (.21 + .31 * cos(seed * 3.21)) * drift + 1.42 * sin(seed) * free
            val n = Vec3(cos(seed), sin(seed), .44 * sin(seed * 1.94)).normalize()
            val c = cos(spin)
            val s = sin(spin)
            val size = (.38 + .62 * power) * (1 - ease((t - life * .72) / (.28 * life)))
            fun place(point: Vec3): Vec3 {
                val v = point.subtract(original.center)
                val rotated = v.scale(c).add(n.cross(v).scale(s)).add(n.scale(n.dot(v) * (1 - c)))
                return pivot.add(rotated.scale(size))
            }
            return Piece(Triangle(place(original.a), place(original.b), place(original.c)), free, power)
        }
    }

    data class Piece(val triangle: Triangle, val free: Double, val power: Double)

    companion object {
        const val FADED = 17.5
        private const val EXIT = 5.65
        private class Lane(val hit: Double, degrees: Double, val depth: Double) {
            val angle = Math.toRadians(degrees)
        }
        private val lanes = arrayOf(
            Lane(121.00,  152.0, -.32),
            Lane(130.08,   66.0,  .34),
            Lane(122.55,  -34.0, -.41),
            Lane(125.37,   31.0,  .22),
            Lane(124.00,   91.0, -.43),
            Lane(127.85,  -76.0, -.25),
            Lane(129.00, -161.0,  .56),
            Lane(126.65,  116.0,  .13),
            Lane(131.10, -114.0, -.37)
        )
        fun tintAt(index: Int) = when (index % 3) { 0 -> 0xffc979; 1 -> 0x99efff; else -> 0xd2a5ff }
        val lastPass = lanes.maxOf { it.hit }
        fun hitAt(index: Int) = lanes[index].hit
        fun impulse(age: Double, hit: Double, duration: Double): Double {
            val t = age - hit
            return ease((t + .28) / .28) * (1 - ease(t / duration))
        }
        fun passImpulse(age: Double) = lanes.maxOf { impulse(age, it.hit, 1.02) }

        const val STEPS = 9
        // Unique tips, alternating diagonals and a wandering medial seam. The
        // branch edges used to light the fracture are also the separation planes.
        val faces = buildList {
            for (row in 0 until STEPS) for (side in 0..1) {
                val a = row * 3 + side
                val b = a + 1
                val c = a + 3
                val d = b + 3
                when {
                    row == 0 -> add(Face(1, c, d))
                    row == STEPS - 1 -> add(Face(a, b, STEPS * 3 + 1))
                    (row + side) % 2 == 0 -> { add(Face(a, b, d)); add(Face(a, d, c)) }
                    else -> { add(Face(a, b, c)); add(Face(b, d, c)) }
                }
            }
        }
    }

    data class Face(val a: Int, val b: Int, val c: Int) {
        fun triangle(nodes: Array<Vec3>) = Triangle(nodes[a], nodes[b], nodes[c])
    }

    data class Triangle(val a: Vec3, val b: Vec3, val c: Vec3) {
        val center: Vec3 = a.add(b).add(c).scale(1.0 / 3)
    }
}
