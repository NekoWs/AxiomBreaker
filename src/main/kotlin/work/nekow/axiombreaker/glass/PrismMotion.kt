package work.nekow.axiombreaker.glass

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.GroundSurface
import work.nekow.axiombreaker.SpellTiming
import work.nekow.axiombreaker.ease
import kotlin.math.*

/** One material coordinate system from the first reflection through impact.
 * Points are in unscaled stage space, relative to the ground target. */
internal class PrismMotion(val age: Double, val focus: Double, viewScale: Double) {
    val m = EclipseMotion(age)
    private val turn = m.turn
    val opticalAngle = turn + .68 * sin(turn) + .52 * m.roll
    val center = Vec3(.0, focus, .0)
    val scale = viewScale + (1 - viewScale) * ease((age - 132) / 6)
    private val draw = ease((age - 107) / 8)
    private val lock = ease((age - 88) / 17)
    private val converge = ease((age - 136.8) / 2.6)
    private val crush = ease((age - 140) / 7)
    private val spinTime = (age - 139.4).coerceIn(.0, 8.6)
    // Accelerate into a turn and a half. Keep angular velocity through release.
    val spin = -(spinTime * spinTime * (.232 - .012 * spinTime))
    private val spread = ease((age - 139.4) / 3.6)

    inner class Petal(val index: Int) {
        val group = index % 3
        val elapsed = age - hitAt(group)
        val tint = when (group) { 0 -> 0xffc979; 1 -> 0x99efff; else -> 0xd2a5ff }
        val open = ease((age - 55 - (index * 4 % 9) * 1.57) / 12)
        val angle = opticalAngle + index * 2 * PI / 9 + .45 * sin(index * 4.71 + m.fold * .29)
        val crack = age - 138 - group * .22
        val power = open * (.63 + .37 * draw)
        private val entry = lanes[index]
        private val settle = ease((elapsed - 3.0) / 1.85)
        private val align = ease((age - 135) / 4.4)
        // The ice trio shears against the six outer blades. Spread its three
        // overhead entry lanes into a balanced triangle only after the bite.
        val orbit = if (group == 1) -.82 * spin + (index / 3 - 1) * spread * 4 * PI / 9 else spin
        private val axisTilt = (.31 * sin(spin * .7) + if (group == 1) -.82 else .32) * converge
        private val azimuth = entry.angle + (1 - lock) * (.49 * (1 - open) + .075 * sin(age * .13 + index)) +
            align * (entry.slot * PI * 2 / 9 - entry.angle) + orbit
        private val depth = entry.depth * (1 - align) + align * (group - 1) * .48
        private val ca = cos(azimuth)
        private val sa = sin(azimuth)
        private val ct = cos(axisTilt)
        private val st = sin(axisTilt)
        private fun inclined(x: Double, y: Double, z: Double) = Vec3(x, y * ct - z * st, z * ct + y * st)
        private val radial = inclined(ca, sa, depth).normalize()
        private val tangent = inclined(-sa, ca, .0)
        private val normal = radial.cross(tangent)
        private val flip = PI * settle * if (index % 2 == 0) 1 else -1
        val axis = radial.scale(cos(flip)).add(tangent.scale(sin(flip)))
        private val lateral = tangent.scale(cos(flip)).subtract(radial.scale(sin(flip)))
        private val bank = .64 * sin(index * 2.71) + 2.42 * (draw - 1) + 1.12 * settle +
            (.24 * sin(angle) * (1 - lock)) - .87 * align - .13 * orbit
        val edge = lateral.scale(cos(bank)).add(normal.scale(sin(bank)))
        private val ridge = axis.cross(edge)
        private val length = (7.65 + .58 * cos(index * 4.6)) * open * (1 + .36 * converge - .48 * crush)
        private val ready = 9.25 + .82 * sin(2.3 * index)
        // Signed distance along a fixed attack line. The edge stalls at the
        // captive, then the entire blade clears the opposite side before it turns.
        private val signed = when {
            elapsed < -3 -> 5.7 + (ready - 5.7) * draw + (1 - lock) * (2.8 * (1 - open) + .43 * sin(angle))
            elapsed < 0 -> ready * (1 - ((elapsed + 3) / 3).pow(3))
            elapsed < .65 -> -.19 * ease(elapsed / .65)
            else -> -.19 - (EXIT + length - .19) * ease((elapsed - .65) / 2.35)
        }
        private val midpoint = (signed + length * .5) * (1 - converge) +
            (1.36 + 1.36 * crush - .79 * (age - 146.8).coerceIn(.0, 1.2).pow(2) - length * .5) * converge
        private val pivot = radial.scale(midpoint).add(tangent.scale(.76 * converge * (1 - .68 * crush)))
        private fun stage(v: Vec3) = center.add(scale * v.x, scale * v.y * .76, scale * v.z)
        val tip = stage(pivot.subtract(axis.scale(length * .5)))
        val tail = stage(pivot.add(axis.scale(length * .5)))
        // Keep the cut fixed in its original plane while the blade turns away.
        fun lane(r: Double): Vec3 {
            val line = Vec3(cos(entry.angle), sin(entry.angle), entry.depth).normalize()
            return stage(line.scale(r))
        }

        fun at(t: Double, side: Double): Vec3 {
            // Long straight leading edge, a raised spine and clipped shoulders.
            val shoulder = if (t < .72) t / .72 else (1 - t) / .28
            val width = open * (1.40 - .33 * converge) * shoulder * (.84 + .16 * sin(PI * t))
            val across = width * (side + .13 * sin(PI * t) - .62 * converge * (1 - t))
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

    companion object {
        fun hitAt(group: Int) = SpellTiming.FOLD + 4 * group
        private const val EXIT = 6.6
        // Slots run around the final cage. Each triplet occupies a different
        // attack plane until the return, including a nearly axial violet cut.
        private class Lane(degrees: Double, val depth: Double, val slot: Int) {
            val angle = Math.toRadians(degrees)
        }
        private val lanes = arrayOf(
            Lane(152.0, -.32, 4), Lane(66.0, .34, 1), Lane(-22.0, -.93, -1),
            Lane(24.0, .28, 0), Lane(91.0, -.43, 2), Lane(-84.0, 1.36, -2),
            Lane(-161.0, .56, -4), Lane(116.0, .13, 3), Lane(-114.0, -.37, -3)
        )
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
        private val drag = 1.55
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
