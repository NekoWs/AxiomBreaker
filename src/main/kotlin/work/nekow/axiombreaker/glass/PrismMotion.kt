package work.nekow.axiombreaker.glass

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.GroundSurface
import work.nekow.axiombreaker.Manifestation
import work.nekow.axiombreaker.SpellTiming
import work.nekow.axiombreaker.ease
import kotlin.math.*

/** One material coordinate system from the first reflection through impact.
 * Points are in unscaled stage space, relative to the ground target. */
internal class PrismMotion(val age: Double, val focus: Double, viewScale: Double) {
    val m = EclipseMotion(age)
    private val turn = m.turn
    val opticalAngle = turn + .68 * sin(turn) + .52 * m.roll
    private val unfurl = ease((age - 105) / 16)
    private val pinch = ease((age - 138) / 8)
    private val rebound = ((age - 146) / 5).coerceIn(.0, 1.0)
    // Stop adapting to the viewer before release. Even a moving spectator sees
    // the same ballistic paths, and seeking straight into the tail needs no history.
    val scale = (viewScale + (1 - viewScale) * ease((age - 125) / 13)) *
        (1 - .46 * pinch + .64 * rebound * rebound)
    private val tilt = -.42 + .72 * ease((m.fold + 3) / 12) + .76 * ease((m.fold - 9) / 10) - .88 * pinch
    private val cant = .27 * cos(m.fold * .16) - .31 * ease((m.fold - 8) / 10)
    private val c = cos(cant)
    private val s = sin(cant)
    private val ct = cos(tilt)
    private val st = sin(tilt)
    val center = Vec3(.0, focus, .0)

    inner class Petal(val index: Int) {
        val tint = when (index % 3) { 0 -> 0xffc979; 1 -> 0x99efff; else -> 0xd2a5ff }
        val open = ease((age - 55 - (index * 4 % 9) * 1.57) / 12)
        val phase = index * 2 * PI / 9 + m.azimuth
        private val curl = ease((m.fold + .92 - 1.5 * (index % 3)) / 14)
        private val spine = sin(index * 4.71 + m.fold * .29)
        val angle = opticalAngle + index * 2 * PI / 9 + .45 * spine
        val crack = age - 136 - (index % 3) * .56
        val power = open * (.57 + .43 * unfurl)
        private val sweep = .5 + .5 * sin(angle * 2)
        private val arcStart = phase + (1 - unfurl) * (.55 * sin(turn + index) - .3)

        fun at(t: Double, side: Double): Vec3 {
            val belly = sin(PI * t)
            val arc = arcStart + (1 - t) * (.92 - curl * 1.81) * unfurl + .17 * belly
            val twist = (1 - t) * 1.36 - curl * 2.4 + .29 * spine + (1 - unfurl) * .68 * sin(angle)
            val w = (2.29 + .34 * spine) * belly * side * (.5 + .5 * unfurl)
            val drawn = 2.78 + .98 * curl + (9.69 + 1.26 * spine) * t +
                (1.62 - 2.84 * m.thrust) * (1 - t) * (1 - curl)
            val folded = 7.2 + sweep + (t - .5) * (3.7 + 1.6 * sweep)
            val r = (folded + (drawn - folded) * unfurl) * (.6 + .4 * open)
            val a = arc + w * cos(twist) * open / r
            val h = 2.15 * sin(phase + t * PI) + 1.25 * belly +
                (w * sin(twist) + .37 * belly * (1 - abs(side))) * open
            val x = scale * cos(a) * r
            val y = scale * (sin(a) * r * ct - h * st)
            val z = scale * (sin(a) * r * st + h * ct)
            return Vec3(x * c - y * s, focus + (x * s + y * c) * Manifestation.VERTICAL_SCALE, z)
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

    companion object {
        const val STEPS = 9
        const val LAST = 187
        private const val SAMPLE = .05
        private val contacts = intArrayOf(164, 169, 172, 176, 179, 182)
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

    /** Freeze both the original vertices and their velocity at the instant of separation. */
    class Flight(val petal: Int, val face: Int, val initial: Triangle, private val before: Triangle, ground: GroundSurface) {
        val last = petal == 2 && face == 14
        private val id = petal * faces.size + face
        private val beat = contacts[(id * 5 + face / 6) % contacts.size]
        val contact = if (last) LAST.toDouble() else beat + if (face % 7 == 0) .0 else 1.12 * sin(id * 2.63)
        private val life = contact - SpellTiming.CLOSE
        private val p = initial.center
        private val velocity = p.subtract(before.center).scale(1 / SAMPLE)
        private val axis = Vec3(sin(id * 3.61), cos(id * 2.37), .53).normalize()
        private val speed = (if (last) .064 else .09 + .16 * (.5 + .5 * sin(id * 2.73))) * if (id % 2 == 0) 1 else -1
        private val drag = 2.9
        private val carried = velocity.scale(drag * (1 - exp(-life / drag)))
        private val pressure = Vec3(p.x, .0, p.z).normalize().scale(1.8 + 1.6 * sin(id * 1.37))
        private val fade = if (last) 1.4 else 4.0 + 2 * cos(id * 4.3)
        val supported: Boolean
        val landing: Vec3

        init {
            var target = p.add(carried).add(pressure)
            fun surface(at: Vec3) = ground.floorAt(at, .28, Double.NEGATIVE_INFINITY)
            if (last) {
                // If the intended foreground point is over a drop, work back toward the seal.
                target = (4 downTo 0).map { Vec3(.0, .0, -.8 * it) }
                    .firstOrNull { surface(it) >= -2.0 } ?: Vec3.ZERO
            }
            val floor = surface(target)
            supported = floor.isFinite()
            landing = Vec3(target.x, (if (supported) floor else .0) + .065, target.z)
        }

        fun strength(age: Double) = ease((contact - age) / fade)

        fun position(age: Double): Vec3 {
            val t = (age - SpellTiming.CLOSE).coerceIn(.0, life)
            val u = t / life
            val drift = velocity.scale(drag * (1 - exp(-t / drag)))
            val impulse = 1 - (1 + t * .34) * exp(-t * .34)
            val lift = (if (last) 3.6 else 1.65 + sin(id * 1.13)) * impulse * (1 - u * u)
            val pull = landing.subtract(p).subtract(carried)
            val lateral = if (last) ease(u) else u * (2 - u) * ease(t / 4)
            val sway = if (last) 3.4 * sin(PI * u).let { it * it } * sin(2 * PI * u) else .0
            return p.add(drift).add(pull.x * lateral + sway, lift + pull.y * u * u, pull.z * lateral)
        }

        fun triangle(age: Double): Triangle {
            val t = (age - SpellTiming.CLOSE).coerceIn(.0, life)
            val center = position(age)
            val size = 1 - ease(t / life) * (if (last) .08 else .59)
            // Carry the individual vertex velocities before the shard settles
            // into rigid tumbling. Both the spin and impact impulse start at rest.
            val carry = t * exp(-t * 1.2)
            val spin = speed * t * ease(t / 3)
            val c = cos(spin)
            val s = sin(spin)
            fun rotate(v: Vec3, previous: Vec3): Vec3 {
                val local = v.subtract(p)
                val drift = local.subtract(previous.subtract(before.center)).scale(carry / SAMPLE)
                val r = local.add(drift).scale(size)
                val offset = r.scale(c).add(axis.cross(r).scale(s)).add(axis.scale(axis.dot(r) * (1 - c)))
                return center.add(offset.x, offset.y * (1 - ease((t - life + 2) / 2)), offset.z)
            }
            return Triangle(rotate(initial.a, before.a), rotate(initial.b, before.b), rotate(initial.c, before.c))
        }
    }

    fun flights(ground: GroundSurface): List<Flight> {
        require(m.close == .0)
        val previous = PrismMotion(age - SAMPLE, focus, 1.0)
        return buildList {
            repeat(9) { i ->
                val now = Petal(i).nodes()
                val before = previous.Petal(i).nodes()
                faces.forEachIndexed { j, face -> add(Flight(i, j, face.triangle(now), face.triangle(before), ground)) }
            }
        }
    }
}
