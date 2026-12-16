package work.nekow.axiombreaker.glass

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.GroundSurface
import work.nekow.axiombreaker.SpellTiming
import work.nekow.axiombreaker.ease
import kotlin.math.*

/** Opposite diagonal cuts leave the panes on the far side of the seam. */
internal enum class Shear(val hit: Double, val angle: Double, val pane: Int, val lead: Double) {
    FALLING(137.6, -.70, 0, 3.55),
    RISING(141.0, .70, 3, 3.25),
    CLAMP(143.7, PI * .5, 4, 2.30);

    // Power into contact, then bite for half a tick before sliding out.
    fun stroke(t: Double): Double = (1 + t / lead).coerceIn(.0, 1.0).pow(2)
}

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
    private val clamp = Shear.CLAMP.stroke(age - Shear.CLAMP.hit)
    private val squeeze = ease((age - Shear.CLAMP.hit - .48) / 2.62)
    private val release = (age - 146.8).coerceIn(.0, 1.2).pow(2)

    inner class Petal(val index: Int) {
        private val entry = lanes[index]
        val elapsed = age - entry.hit
        val tint = tintAt(index)
        val open = ease((age - 55 - (index * 4 % 9) * 1.57) / 12)
        val angle = opticalAngle + index * 2 * PI / 9 + .45 * sin(index * 4.71 + m.fold * .29)
        private val pin = entry.cut == Shear.CLAMP
        private val firstBite = entry.cut.hit + entry.lag
        private val t = age - firstBite
        val crack = t * 10.0 / (SpellTiming.CLOSE - firstBite)
        // The lit band moves over the real facets as they cross the focus.
        val glimmer = when {
            elapsed < 2.0 -> (elapsed + .32) / 2.16
            t < 1.4 -> (t + .53) / 1.88
            else -> (age - Shear.CLAMP.hit + .4) / 1.75
        }.coerceIn(.0, 1.0)
        val power = open * (.63 + .37 * draw)

        // A half-turn along a hook in depth. Each pane starts banking while
        // still moving out. Earlier arrivals take a wider path to their seam.
        private val windup = firstBite - entry.cut.lead - entry.hit
        private val turn = ease((elapsed - 2.15) / 4.35)
        private val brace = ease((elapsed - 3.5) / (windup - 3.5))
        private val sweep = if (pin) .0 else entry.cut.stroke(t)
        private val carry = if (pin) .0 else ease((t - .48) / 1.75)
        private val hand = entry.hand
        private val swing = hand * (.28 * (1 - sweep) - .12 * sweep + .21 * carry - .24 * clamp)
        private val azimuth = entry.angle + (1 - lock) * (.49 * (1 - open) + .075 * sin(age * .13 + index)) +
            turn * (entry.returnAngle - entry.angle + swing)
        private val depth = entry.depth * (1 - turn) + entry.pitch * turn
        private val ca = cos(azimuth)
        private val sa = sin(azimuth)
        private val radial = Vec3(ca, sa, depth).normalize()
        private val tangent = Vec3(-sa, ca, .0)
        private val normal = radial.cross(tangent)
        private val flip = PI * turn * if (pin) 1 else -hand
        val axis = radial.scale(cos(flip)).add(tangent.scale(sin(flip)))
        private val lateral = tangent.scale(cos(flip)).subtract(radial.scale(sin(flip)))
        // Keep the short roll on the same side of the plane during the draw.
        private val bank = (.64 - .38 * draw) * sin(index * 2.71) + 2.42 * (draw - 1) - PI * draw +
            .24 * sin(angle) * (1 - lock) + .19 * sin(PI * turn) + hand * (.18 - .38 * sweep + .22 * carry) * turn
        val edge = lateral.scale(cos(bank)).add(normal.scale(sin(bank)))
        private val ridge = axis.cross(edge)
        private val length = (7.65 + .58 * cos(index * 4.6)) * open * (1 + .17 * brace)
        private val ready = 9.25 + .82 * sin(2.3 * index)

        // Match both position and speed at the target. Only the cutting
        // edges catch on contact during the later scissor strokes.
        private fun pass(): Double {
            if (elapsed < -3) return 5.7 + (ready - 5.7) * draw +
                (1 - lock) * (2.8 * (1 - open) + .43 * sin(angle))
            if (elapsed < 0) return ready * (1 - ((elapsed + 3) / 3).pow(2))
            val u = (elapsed / 3.5).coerceAtMost(1.0)
            return -(length + EXIT) * ease(u) - (2 * ready / 3) * 3.5 * u * (1 - u).pow(2)
        }

        // The first cut keeps moving through the seam as the second closes
        // across it. The final stroke clamps sideways against the ninth pane.
        private val reach = if (pin) -4.2 + 10.2 * clamp + 1.18 * squeeze
            else -2.8 + 7.45 * sweep + 5.65 * carry - 1.73 * clamp - .74 * squeeze
        private val gap = hand * (3.65 * turn - 4.87 * sweep - 2.56 * carry + 4.22 * clamp + .65 * release)
        private val midpoint = (pass() + length * .5) * (1 - brace) + (reach - length * .5) * brace +
            .94 * release
        private val bend = sin(PI * turn)
        private val pivot = radial.scale(midpoint).add(tangent.scale(gap + (if (pin) -2.0 else .94 * hand) * bend))
            .add(normal.scale(2.0 * bend * sin(1.31 * index + .9)))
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
        private const val EXIT = 5.65
        // Passes alternate across the target independently of the glass tint.
        // Opposing panes share a handedness and shear in parallel planes.
        private class Lane(val hit: Double, degrees: Double, val depth: Double,
                           returning: Double, val pitch: Double, val hand: Int, val cut: Shear, val lag: Double = .0) {
            val angle = Math.toRadians(degrees)
            val returnAngle = Math.toRadians(returning)
        }
        private val lanes = arrayOf(
            Lane(121.00,  152.0,  -.32,  154.0, -.18, -1, Shear.FALLING),
            Lane(130.08,   66.0,   .34,   57.0,  .22, -1, Shear.RISING, .43),
            Lane(122.55,  -34.0,  -.41,  -26.0,  .18, -1, Shear.FALLING),
            Lane(125.37,   31.0,   .22,   26.0,  .18,  1, Shear.RISING),
            Lane(124.00,   91.0,  -.43,   90.0, -.34,  0, Shear.CLAMP),
            Lane(127.85,  -76.0,  -.25,  -57.0,  .22,  1, Shear.FALLING, .43),
            Lane(129.00, -161.0,   .56, -154.0, -.18,  1, Shear.RISING),
            Lane(126.65,  116.0,   .13,  123.0, -.22,  1, Shear.FALLING, .43),
            Lane(131.10, -114.0,  -.37, -123.0, -.22, -1, Shear.RISING, .43)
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
        private val scatter = Vec3(cos(id * 2.4), .0, sin(id * 2.4)).scale(1.85 + 1.34 * cos(id * 1.73))
        private val pressure = Vec3(p.x, .0, p.z).normalize().scale(2.2 + 1.6 * sin(id * 1.37)).add(scatter)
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
            val lift = (if (last) 3.6 else 1.6 + 2.14 * sin(id * 1.13)) * impulse * (1 - u * u)
            val pull = landing.subtract(p).subtract(carried)
            val lateral = if (last) ease(u) else u * (2 - u) * ease(t / 4)
            val sway = if (last) 3.4 * sin(PI * u).let { it * it } * sin(2 * PI * u) else .0
            // Break the silhouette promptly while preserving each vertex's
            // inherited velocity at release and its exact ground contact.
            val burst = if (last) .0 else ease(t / 3.5) * (1 - lateral)
            return p.add(drift).add(pull.x * lateral + sway, lift + pull.y * u * u, pull.z * lateral)
                .add(scatter.scale(burst))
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
