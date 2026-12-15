package work.nekow.axiombreaker.glass

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.GroundSurface
import work.nekow.axiombreaker.SpellTiming
import work.nekow.axiombreaker.ease
import kotlin.math.*

/** Client facets and the server's dust recipe share each contact and spray direction. */
internal enum class Shear(val hit: Double, val angle: Double, val pane: Int,
                          private val lead: Double, private val recoil: Double, private val recovery: Double = 1.0) {
    DIAGONAL(137.6, .58, 0, 2.45, 2.38),
    UPRIGHT(141.0, -.38, 7, 2.35, 1.79),
    CLAMP(143.7, 1.45, 4, 1.85, 2.58, .16);

    // Accelerate to a hard stop. The final bite stays loaded until the facets break free.
    fun stroke(age: Double): Double {
        val t = age - hit
        return if (t < 0) (1 + t / lead).coerceAtLeast(.0).pow(2)
        else 1 - recovery * ease((t - .52) / recoil)
    }

    fun drawBack(age: Double): Double {
        val t = age - hit + lead
        return ease((t + 1.5) / 1.5) * (1 - ease(t / 1.25))
    }
}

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
    private val diagonal = Shear.DIAGONAL.stroke(age)
    private val upright = Shear.UPRIGHT.stroke(age)
    private val clamp = Shear.CLAMP.stroke(age)
    private val release = (age - 146.8).coerceIn(.0, 1.2).pow(2)

    inner class Petal(val index: Int) {
        private val entry = lanes[index]
        val elapsed = age - entry.hit
        val tint = tintAt(index)
        val open = ease((age - 55 - (index * 4 % 9) * 1.57) / 12)
        val angle = opticalAngle + index * 2 * PI / 9 + .45 * sin(index * 4.71 + m.fold * .29)
        private val firstBite = entry.cut.hit
        val crack = (age - firstBite) * 10.0 / (SpellTiming.CLOSE - firstBite)
        val power = open * (.63 + .37 * draw)
        private val settle = ease((elapsed - 3) / 1.45)
        // Each pane clears the target before it turns. It can start bracing
        // while the next pane is still passing through on a different lane.
        private val brace = ease((elapsed - 4.45) / 2.45)
        private val cut = when (entry.cut) {
            Shear.DIAGONAL -> diagonal
            Shear.UPRIGHT -> upright
            Shear.CLAMP -> .0
        }
        private val bite = max(cut, clamp)
        private val azimuth = entry.angle + (1 - lock) * (.49 * (1 - open) + .075 * sin(age * .13 + index)) +
            brace * (entry.returnAngle - entry.angle + entry.hand * (.14 * (1 - bite) - .16 * clamp))
        private val depth = entry.depth * (1 - brace) + entry.pitch * brace
        private val ca = cos(azimuth)
        private val sa = sin(azimuth)
        private val radial = Vec3(ca, sa, depth).normalize()
        private val tangent = Vec3(-sa, ca, .0)
        private val normal = radial.cross(tangent)
        private val flip = PI * settle * if (index % 2 == 0) 1 else -1
        val axis = radial.scale(cos(flip)).add(tangent.scale(sin(flip)))
        private val lateral = tangent.scale(cos(flip)).subtract(radial.scale(sin(flip)))
        // Keep the broad refracting face toward the caster as the edges cross.
        private val bank = (.64 - .32 * settle) * sin(index * 2.71) + 2.42 * (draw - 1) +
            .24 * sin(angle) * (1 - lock) + .26 * sin(PI * settle) + entry.hand * (.22 - .48 * bite) * brace
        val edge = lateral.scale(cos(bank)).add(normal.scale(sin(bank)))
        private val ridge = axis.cross(edge)
        private val length = (7.65 + .58 * cos(index * 4.6)) * open * (1 + .33 * brace)
        private val ready = 9.25 + .82 * sin(2.3 * index)
        // Signed distance along a fixed attack line. The edge stalls at the
        // captive, then the entire blade clears the opposite side before it turns.
        private val signed = when {
            elapsed < -3 -> 5.7 + (ready - 5.7) * draw + (1 - lock) * (2.8 * (1 - open) + .43 * sin(angle))
            elapsed < 0 -> ready * (1 - ((elapsed + 3) / 3).pow(3))
            elapsed < .65 -> -.19 * ease(elapsed / .65)
            else -> -.19 - (EXIT + length - .19) * ease((elapsed - .65) / 2.35)
        }
        // The tangent changes sign across an opposing pair. Sliding past zero
        // carries both edges through the seam and out on opposite sides.
        private val thrust = if (entry.cut == Shear.CLAMP) 9.0 * clamp else max(7.25 * cut, 5.7 * clamp)
        private val reach = -3.45 - entry.cut.drawBack(age) + thrust - 1.04 * release
        private val gap = entry.hand * (2.52 - 3.68 * bite + .37 * clamp + .38 * release)
        private val midpoint = (signed + length * .5) * (1 - brace) + (reach - length * .5) * brace
        private val pivot = radial.scale(midpoint).add(tangent.scale(gap * brace))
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
            val width = open * (1.40 + .24 * brace) * shoulder * (.84 + .16 * sin(PI * t))
            val across = width * (side + .13 * sin(PI * t) - .36 * brace * (1 - t))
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
        private const val EXIT = 6.6
        // Passes alternate across the target independently of the glass tint.
        // Opposing panes share a handedness and shear in parallel planes.
        private class Lane(val hit: Double, degrees: Double, val depth: Double,
                           returning: Double, val pitch: Double, val hand: Int, val cut: Shear) {
            val angle = Math.toRadians(degrees)
            val returnAngle = Math.toRadians(returning)
        }
        private val lanes = arrayOf(
            Lane(121.00,  152.0,  -.32,  156.0, -.18, -1, Shear.DIAGONAL),
            Lane(130.08,   66.0,   .34,   55.0,  .17, -1, Shear.UPRIGHT),
            Lane(122.55,  -22.0,  -.93,  -24.0,  .18, -1, Shear.DIAGONAL),
            Lane(125.37,   24.0,   .28,   24.0,  .18,  1, Shear.DIAGONAL),
            Lane(124.00,   91.0,  -.43,   90.0, -.46,  0, Shear.CLAMP),
            Lane(127.85,  -84.0,  1.36,  -55.0,  .17,  1, Shear.UPRIGHT),
            Lane(129.00, -161.0,   .56, -156.0, -.18,  1, Shear.DIAGONAL),
            Lane(126.65,  116.0,   .13,  125.0, -.17,  1, Shear.UPRIGHT),
            Lane(131.10, -114.0,  -.37, -125.0, -.17, -1, Shear.UPRIGHT)
        )
        fun tintAt(index: Int) = when (index % 3) { 0 -> 0xffc979; 1 -> 0x99efff; else -> 0xd2a5ff }
        val lastPass = lanes.maxOf { it.hit }
        fun hitAt(index: Int) = lanes[index].hit
        fun impulse(age: Double, hit: Double, duration: Double): Double {
            val t = age - hit
            return ease((t + .28) / .28) * (1 - ease(t / duration))
        }
        fun shearImpulse(age: Double) = Shear.entries.maxOf { impulse(age, it.hit, 1.65) }
        fun passImpulse(age: Double) = lanes.maxOf { impulse(age, it.hit, 1.02) }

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
