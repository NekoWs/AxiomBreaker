package work.nekow.axiombreaker.glass

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.GroundSurface
import work.nekow.axiombreaker.SpellTiming
import work.nekow.axiombreaker.ease
import kotlin.math.*

/** Opposite diagonal cuts leave the panes on the far side of the seam. */
internal enum class Shear(val hit: Double, val angle: Double, val pane: Int, val lead: Double) {
    FALLING(137.6, -.70, 0, 2.92),
    RISING(141.0, .70, 3, 2.66),
    CLAMP(143.7, PI * .5, 4, 2.28);

    // Power into contact, then bite for half a tick before sliding out.
    fun stroke(t: Double): Double = (1 + t / lead).coerceIn(.0, 1.0).pow(2.28)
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
    private val squeeze = ease((age - Shear.CLAMP.hit - .48) / 2.51)
    private val release = (age - 146.8).coerceIn(.0, 1.2).pow(2)

    inner class Petal(val index: Int, val reversed: Boolean = age >= hitAt(index) + REFORM) {
        private val entry = lanes[index]
        val elapsed = age - entry.hit
        val tint = tintAt(index)
        val separating = !reversed && elapsed > .0
        val open = ease((age - 55 - (index * 4 % 9) * 1.57) / 12)
        val angle = opticalAngle + index * 2 * PI / 9 + .45 * sin(index * 4.71 + m.fold * .29)
        private val pin = entry.cut == Shear.CLAMP
        private val firstBite = entry.cut.hit + entry.lag
        private val t = age - firstBite
        val crack = t * 10.0 / (SpellTiming.CLOSE - firstBite)
        // The lit band moves over the real facets as they cross the focus.
        val glimmer = when {
            elapsed < 2.0 -> (elapsed + .32) / 2.16
            elapsed < REFORM + .34 -> 1 - (elapsed - 4.26) / 2.26
            t < 1.4 -> (t + .53) / 1.88
            else -> (age - Shear.CLAMP.hit + .4) / 1.75
        }.coerceIn(.0, 1.0)
        val power = open * (.63 + .37 * draw)

        // A pane has two complete poses. Only separated facets can travel
        // between them. The second pose is already pointing into the cut.
        private val sweep = if (pin) .0 else entry.cut.stroke(t)
        private val carry = if (pin) .0 else ease((t - .49) / 1.54)
        // Early arrivals keep loading while the later blades are still being
        // assembled. Finish the last part of the draw just before the strike.
        private val drawTime = firstBite - entry.cut.lead - entry.hit - REFORM
        private val tension = ease((elapsed - REFORM) / drawTime)
        private val snap = ease((t + entry.cut.lead + 1.66) / 1.66)
        private val pull = (.55 * tension + .45 * snap) * (1 - if (pin) clamp else sweep)
        private val hand = entry.hand
        private val swing = hand * (.27 - .41 * sweep + .24 * carry - .25 * clamp + .12 * pull)
        private val azimuth = if (reversed) entry.returnAngle + swing
            else entry.angle + (1 - lock) * (.49 * (1 - open) + .075 * sin(age * .13 + index))
        private val depth = if (reversed) entry.pitch else entry.depth
        private val ca = cos(azimuth)
        private val sa = sin(azimuth)
        private val radial = Vec3(ca, sa, depth).normalize()
        private val tangent = Vec3(-sa, ca, .0)
        private val normal = radial.cross(tangent)
        val axis = if (reversed) radial.scale(-1.0) else radial
        private val lateral = if (reversed) tangent.scale(-1.0) else tangent
        private val bank = (.64 - .38 * draw) * sin(index * 2.71) + 2.42 * (draw - 1) - PI * draw +
            .24 * sin(angle) * (1 - lock) + if (reversed) hand * (.18 - .38 * sweep + .22 * carry) else .0
        val edge = lateral.scale(cos(bank)).add(normal.scale(sin(bank)))
        private val ridge = axis.cross(edge)
        private val pressure = if (reversed && !pin) 1 - .48 * squeeze else 1.0
        private val extension = when {
            !reversed -> 1.0
            pin -> 1.19 + .32 * clamp
            else -> 1.19 * pressure
        }
        private val length = (7.65 + .58 * cos(index * 4.6)) * open * extension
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

        // Pull the jaws apart, bite, then cut all the way across. The ninth
        // pane drives up through the two seams as the others close around it.
        private val reach = if (pin) -3.85 - 1.12 * pull + 11.8 * clamp + 1.98 * squeeze
            else -4.34 - 1.24 * pull + 9.55 * sweep + 6.53 * carry - 5.48 * clamp
        private val gap = hand * (4.12 + .66 * pull - 5.39 * sweep - 3.28 * carry + 5.4 * clamp)
        private val pivot = if (reversed) {
            radial.scale(reach * pressure - length * .5 + 1.39 * release)
                .add(tangent.scale(gap * pressure + hand * .86 * release))
        } else radial.scale(pass() + length * .5)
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
            val width = open * (if (reversed) 1.72 else 1.40) * shoulder * (.84 + .16 * sin(PI * t))
            val across = width * (side + .13 * sin(PI * t) - (if (reversed) .36 * (1 - t) else .0))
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

    /** Fracture advances from the point to the heel. Each facet keeps its
     * three material coordinates, so the bevels meet again without a cut. */
    inner class Passage(val incoming: Petal) {
        val receiver = Petal(incoming.index, reversed = true)
        val source = incoming.nodes()
        val target = receiver.nodes()
        private val forward = incoming.lane(-1.0).subtract(center).normalize()
        private val across = Vec3(-forward.y, forward.x, .0).normalize()
        private val depth = forward.cross(across)

        fun piece(k: Int): Piece {
            val face = faces[k]
            val seed = k * 2.39996 + incoming.index * 4.61
            val row = (face.a / 3 + face.b / 3 + face.c / 3) / (3.0 * STEPS)
            val start = 1.46 * row
            // The broad heel locks first. The last pieces meet at the new point.
            val end = REFORM - 1.24 * row - .26 * (.5 + .5 * cos(seed * 1.61))
            val u = (incoming.elapsed - start) / (end - start)
            if (u <= .0) return Piece(face.triangle(source), .0)
            if (u >= 1.0) return Piece(face.triangle(target), .0)
            val free = ease(u / .36) * (1 - ease((u - .48) / .52))
            val assembly = ease((u - .27) / .73)
            val a = face.triangle(source)
            val b = face.triangle(target)
            val outward = .65 + 2.81 * (.5 + .5 * cos(seed * 2.13))
            val scatter = across.scale(cos(seed) * outward).add(depth.scale(sin(seed) * outward))
                .add(forward.scale(.36 + 1.44 * sin(seed * 1.33)))
            val pivot = a.center.lerp(b.center, assembly).add(scatter.scale(free))

            // Blend into the *negated* destination first, then spin just this
            // triangle around its centre. Direct vertex lerps fold it to a line.
            fun local(x: Vec3, y: Vec3) = x.subtract(a.center).lerp(b.center.subtract(y), assembly)
            val x = local(a.a, b.a)
            val y = local(a.b, b.b)
            val n = x.cross(y).normalize()
            val turn = PI * ease((u - .14 - .13 * sin(seed * 3.33)) / .64) * if (k % 2 == 0) 1 else -1
            val c = cos(turn)
            val s = sin(turn)
            fun place(v: Vec3) = pivot.add(v.scale(c)).add(n.cross(v).scale(s))
            return Piece(Triangle(place(x), place(y), place(x.add(y).scale(-1.0))), free)
        }
    }

    data class Piece(val triangle: Triangle, val free: Double)

    companion object {
        const val REFORM = 6.25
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
