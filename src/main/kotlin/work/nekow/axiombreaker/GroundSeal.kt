package work.nekow.axiombreaker

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.glass.EclipseMotion as GlassMotion
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Opposite sectors ignite in pairs. */
internal object SealMotion {
    const val STEP = PI / 6
    const val SPEED = .061
    fun ignition(index: Int) = 6.0 + (index % 6) * 2.8

    fun crest(angle: Double, age: Double): Double {
        val light = maxOf(.0, cos(3 * (angle - SPEED * age)))
        return light * light * light * light
    }

    fun beat(age: Double): Double {
        fun pulse(at: Int) = ease((age - at + 4) / 4) * (1 - ease((age - at) / 10))
        return pulse(SpellTiming.LIFT) + pulse(SpellTiming.CUT) + pulse(SpellTiming.FOLD) + pulse(SpellTiming.CLOSE)
    }
}

/** A frozen snapshot of a live lift in the horizontal coordinates of the seal. */
internal class Tether(val path: LiftPath, val elapsed: Double, val width: Double, val height: Double) {
    val phase = (elapsed / path.duration).coerceIn(.0, 1.0)
    val light = ease(phase * 6) * (1 - ease((phase - .67) / .33))
    val sector = if (path.from.horizontalDistanceSqr() < .04) -1 else
        kotlin.math.floor((kotlin.math.atan2(path.from.z, path.from.x) + 2 * PI) / SealMotion.STEP).toInt() % 12
    fun charge(index: Int) = when (sector) {
        -1 -> .54 * light
        index -> light
        else -> .0
    }
}

/** A shared surface for the inscriptions and the closing wave. The aerial stage
 * still needs the actual collision tops, including the tops of End spikes. */
internal class SealFloor(ground: GroundSurface, rise: Double) {
    private companion object {
        const val SIDE = 39
        const val HALF = SIDE / 2
        const val STEP = 1.25
    }

    private val grid = if (rise <= .0) null else {
        val heights = DoubleArray(SIDE * SIDE) { i ->
            val p = Vec3((i % SIDE - HALF).toDouble(), .0, (i / SIDE - HALF).toDouble())
            val h = ground.floorAt(p, .85, .0)
            if (h > rise + .001) .0 else h
        }
        if (rise > STEP) excludeCliffs(heights)
        // Relax only upwards, retaining the collision height at the lip of each step.
        for (i in heights.indices) {
            if (i % SIDE != 0) heights[i] = maxOf(heights[i], heights[i - 1] - .8)
            if (i >= SIDE) heights[i] = maxOf(heights[i], heights[i - SIDE] - .8)
        }
        for (i in heights.indices.reversed()) {
            if (i % SIDE != SIDE - 1) heights[i] = maxOf(heights[i], heights[i + 1] - .8)
            if (i < heights.size - SIDE) heights[i] = maxOf(heights[i], heights[i + SIDE] - .8)
        }
        heights
    }

    // Follow steps from the casting plane BEFORE smoothing. Otherwise a 25-block
    // pillar seeds an artificial ramp wider than the entire ring. An arbitrarily
    // high staircase is still connected one step at a time.
    private fun excludeCliffs(h: DoubleArray) {
        val seen = BooleanArray(h.size)
        val queue = IntArray(h.size)
        var head = 0
        var tail = 0
        fun visit(i: Int, ceiling: Double) {
            if (!seen[i] && h[i] <= ceiling) {
                seen[i] = true
                queue[tail++] = i
            }
        }
        for (i in h.indices) visit(i, STEP)
        while (head < tail) {
            val i = queue[head++]
            val ceiling = h[i] + STEP
            if (i % SIDE > 0) visit(i - 1, ceiling)
            if (i % SIDE < SIDE - 1) visit(i + 1, ceiling)
            if (i >= SIDE) visit(i - SIDE, ceiling)
            if (i < h.size - SIDE) visit(i + SIDE, ceiling)
        }
        for (i in h.indices) if (!seen[i]) h[i] = .0
    }

    fun heightAt(localX: Double, localZ: Double): Double {
        val heights = grid ?: return .0
        val x = (localX + HALF).coerceIn(.0, (SIDE - 1).toDouble())
        val z = (localZ + HALF).coerceIn(.0, (SIDE - 1).toDouble())
        val i = x.toInt().coerceAtMost(SIDE - 2)
        val j = z.toInt().coerceAtMost(SIDE - 2)
        fun row(k: Int) = heights[k] + (heights[k + 1] - heights[k]) * (x - i)
        val a = row(j * SIDE + i)
        val b = row((j + 1) * SIDE + i)
        return a + (b - a) * (z - j)
    }

    fun above(p: Vec3): Vec3 = p.add(.0, .24 + heightAt(p.x, p.z), .0)
}

/** The perimeter marks the capture radius. Each lift borrows a gate, then the whole
 * seal copies the cut, the nine-fold iris and the inward stroke of the eclipse. */
internal class GroundSeal(
    private val mesh: CanvasMesh, private val age: Double, private val ground: SealFloor,
    private val field: Double, private val lifts: List<Tether>
) {
    private val cut = age - SpellTiming.CUT
    private val fold = age - SpellTiming.FOLD
    private val close = age - SpellTiming.CLOSE
    private val open = ease(age / 16)
    private val split = ease((cut + 1.5) / 4) * (1 - ease((fold + 6) / 6))
    private val curl = ease((fold + 6) / 6)
    private val glass = mesh.glass
    private val cutAngle = if (glass) GlassMotion.CUT_ANGLE else EclipseMotion.CUT_ANGLE
    private val accent = if (glass) 0x70dcff else 0xffe4a3
    private val pull = if (glass) ease((close + 14) / 14) else ease((fold + 1) / 18)
    private val finish = 1 - if (glass) ease((close + 2.5) / 2.5) else ease((close + 12) / 5)
    private val weight = (.81 + .18 * SealMotion.beat(age)) * finish
    private val grainSize = .061 * sqrt(finish)
    private fun bed(p: Vec3) = ground.above(p)

    private fun polar(angle: Double, r: Double, up: Double = .0) =
        bed(Vec3(cos(angle) * r * field, up, sin(angle) * r * field))

    // Long cuts and transfer lines need intermediate terrain samples even on a straight chord.
    private fun trace(a: Vec3, b: Vec3, width: Double, color: Int) {
        if (width < .004) return
        val n = ceil(a.distanceTo(b) / 1.1).toInt().coerceAtLeast(1)
        var last = bed(a)
        for (j in 1..n) {
            val next = bed(a.lerp(b, j.toDouble() / n))
            line(last, next, width, color)
            last = next
        }
    }

    fun render(crownHeight: Double) {
        if (age <= 0 || finish <= .0) return
        repeat(12, ::gate)
        if (age < 21) {
            val r = 17.6 * open
            val w = .105 * (1 - ease((age - 14) / 7))
            for (j in 0 until 72) line(polar(j * PI / 36, r), polar((j + 1) * PI / 36, r), w, accent)
        }
        for (lift in lifts) capture(lift)
        if (crownHeight > .0) crown(crownHeight)
        iris()
        if (cut > -7 && fold < 0) incision()
    }

    private fun gate(i: Int) {
        val write = ease((age - SealMotion.ignition(i)) / 5)
        if (write <= .0) return
        val a = (i + .5) * SealMotion.STEP
        val answer = lifts.maxOfOrNull { it.charge(i) } ?: .0
        val charge = maxOf(answer, 1 - ease((age - SealMotion.ignition(i) - 4) / 8),
            ease((cut + 10) / 10) * (1 - ease(cut / 4)))
        val side = if (sin(a - cutAngle) >= .0) 1.0 else -1.0
        val bank = 1.0 - split * (.057 + .049 * side)
        val radius = (17.9 - 2.7 * curl) * bank * (1 - pull)
        val height = .18 * charge + (.49 + .28 * side) * split + .48 * curl * (1 - pull)
        val tilt = a + .05 * side * split + .31 * curl + pull * 1.2
        fun p(u: Double, inset: Double = .0, up: Double = .0) =
            polar(tilt + u * (.238 - .08 * curl) * write, radius - inset * (1 - pull), height + up)
        val ink = if (glass) blend(0x5798cf, 0x9cfaff, charge) else blend(0x916842, 0xffebac, charge)
        val gold = blend(0xb88855, GOLD, charge)
        for (j in -4 until 4) {
            val u = j / 4.0
            line(p(u), p(u + .25), .077 + charge * .08, ink)
            if (j == -1 || j == 0) continue
            line(p(u, .66), p(u + .25, .66), .052, gold)
        }
        // The inward-pointing keystone lights the matching vertical inlay.
        val deep = 1.54 + 1.1 * charge
        // As the moon crosses the disc, six pairs of gates feed the centre in order.
        // The last pair arrives just before the first cut, even on an empty cast.
        val phase = (age - SpellTiming.LIFT - (i % 6) * 5.5) / 22
        fun current(t: Double) = polar(a + .44 * sin(PI * t), 15.8 - 13.22 * t, .08 + .33 * sin(PI * t))
        val circuit = ease((age - SealMotion.ignition(i) - 6) / 15) * (1 - ease((cut + 5) / 5))
        if (circuit > .0) {
            val active = ease(phase * 1.4)
            val trace = if (glass) blend(0x274469, 0x937551, active) else blend(0x694334, 0xb58642, active)
            var last = current(.0)
            for (k in 1..12) {
                val next = current(circuit * k / 12)
                if (k != 6) line(last, next, .048 + .023 * active, trace)
                last = next
            }
            val u = .46 * circuit
            val knot = current(u)
            val d = .53 * circuit
            val wing = Vec3(-sin(a) * d, .0, cos(a) * d)
            for (side in -1..1 step 2) {
                val tip = knot.add(wing.scale(side.toDouble()))
                line(current(u - .06 * circuit), tip, .074, trace)
                line(tip, current(u + .06 * circuit), .081, blend(if (glass) 0x609acf else 0xb4804f, GOLD, active))
            }
            if (phase > .92) star(last, .33 * ease((phase - .92) * 8) * circuit, GOLD)
        }
        if (phase > .0 && phase < 1.0) {
            val head = ease(phase)
            val tail = ease((phase - .36) / .64)
            val amount = sin(PI * phase)
            var last = current(tail)
            for (k in 1..14) {
                val u = k / 14.0
                val next = current(tail + (head - tail) * u)
                line(last, next, (.07 + .104 * u) * amount, blend(if (glass) 0x37669a else 0xa66432, accent, u * u))
                last = next
            }
            star(last, .52 * amount, WHITE)
        }
        for (sign in listOf(-1.0, 1.0)) {
            val knee = p(.24 * sign, 1.12)
            line(p(.46 * sign, .66), knee, .101, gold)
            line(knee, p(.0, deep, .14 * charge), .097, blend(ink, WHITE, charge))
            line(p(.82 * sign), p(.82 * sign, .4), .095, ink)
            if (charge > .05) {
                val head = p(sign * (1 - write), .32, .19)
                star(head, .29 * charge, GOLD)
            }
        }
    }

    private fun capture(lift: Tether) {
        val power = lift.light
        if (power <= .001) return
        val source = lift.path.from
        val foot = source.add(.0, .18, .0)
        if (lift.sector >= 0) {
            val a = (lift.sector + .5) * SealMotion.STEP
            val start = Vec3(cos(a) * field * 15.35, .29, sin(a) * field * 15.35)
            val end = Vec3(foot.x, .1, foot.z)
            val head = ease(lift.phase * 3.6)
            val tail = ease((lift.phase - .42) * 2.1)
            if (tail < head) {
                trace(start.lerp(end, tail), start.lerp(end, head), .115 * power, GOLD)
                star(bed(start.lerp(end, head)), .35 * power, WHITE)
            }
        }
        val t = lift.phase
        val base = lift.path.at(lift.elapsed)
        val radius = .59 + lift.width * .53
        // The foot seal opens into a nimbus. Its long points stay vertical
        // while the short ones climb through the ascending silhouette.
        val rise = ease((t - .04) / .5)
        val halo = base.add(.0, .11 + rise * (lift.height + .29), .0)
        val span = radius * (1.18 - .42 * rise)
        val count = if (mesh.crowded) 16 else 32
        fun rim(j: Int): Vec3 {
            val a = 2 * PI * j / count + .54 * t
            return halo.add(span * cos(a), span * .19 * sin(a), span * sin(a))
        }
        for (j in 0 until count) {
            val p = rim(j)
            line(p, rim(j + 1), .102 * power, if (j % 4 == 0) WHITE else GOLD)
            if (j % (count / 4) == 0) {
                val depth = (1 - rise) * .15 + rise * .66
                line(p, p.add(.0, -depth * power, .0), .061 * power, WHITE)
                mesh.grain(p, .126 * power, WHITE)
            }
        }
        // The pinions descend from outside the silhouette, clamp shut in pairs,
        // then trail the moving shoulders. Leave the body visible between the tips.
        val open = ease((t - .08) / .34) * (1 - ease((t - .47) / .44))
        val shoulders = base.add(.0, lift.height * .63, .0)
        for (side in -1..1 step 2) {
            for (k in 0..3) {
                val start = t - .026 * k
                val snap = ease(start / .19)
                val feather = ease(start / .09) * (1 - ease((start - .50) / .31))
                if (feather < .015) continue
                val size = (1.65 + minOf(lift.height, 3.0) * .32) * feather
                val gap = (1 - snap) * 1.83
                val tip = shoulders.add(side * (.48 * lift.width + gap), (.20 - .14 * k) * lift.height + gap, -.17 * lift.width)
                val elbow = tip.add(side * .34 * size, .27 * size, .16 * size)
                val quill = tip.add(side * (1.16 - .13 * k) * size, (1.10 - .23 * k) * size, .46 * size)
                line(quill, elbow, .084 * feather, GOLD)
                line(elbow, tip, .177 * feather, WHITE)
                line(elbow.add(.0, .23 * size, .0), tip, .068 * feather, GOLD)
                mesh.grain(tip, (.14 + .17 * (1 - ease((start - .19) / .16))) * feather, WHITE)
            }
        }
        // Distinct vertical filaments, trailing the real path instead of spinning round the mob.
        val quantity = if (mesh.crowded) 14 else 32
        for (j in 0 until quantity) {
            val u = (j * .618034 + t * 1.27) % 1
            val a = j * 2.39996
            val r = radius * (.65 + .58 * u + .28 * sin(9.73 * j))
            val p = lift.path.at(lift.elapsed - 6 * (1 - u)).add(
                cos(a) * r, .13 + u * (lift.height + .56), sin(a) * r)
            val strength = sin(PI * u) * power
            val color = if (j % 3 == 0) accent else if (j % 3 == 1) GOLD else WHITE
            mesh.grain(p, (.093 + .039 * open) * strength, color)
            if (j % 4 == 0) line(p, p.add(.0, (.47 + .7 * open) * strength, .0), .056 * strength, color)
        }
    }

    // A single suspended crown receives the entire procession. Before the cut,
    // it tips into the same oblique plane as the incision and closes to a point.
    private fun crown(height: Double) {
        val entrance = ease((age - SpellTiming.FIRST_TRANSFER + 11) / 14)
        val close = ease((cut + 11) / 10)
        val visible = entrance * (1 - close)
        if (visible <= .01) return
        val r = (1.62 + .25 * sin(.115 * age)) * entrance * (1 - close * close)
        val angle = cutAngle * close
        fun point(i: Int, dy: Double = .0): Vec3 {
            val a = i * PI / 24 + .028 * age
            val x = r * cos(a)
            val z = r * sin(a) * (1 - close)
            return Vec3(x * cos(angle), height - 1.35 * close + dy + x * sin(angle) + z * .17, z)
        }
        for (i in 0 until 48) {
            val p = point(i)
            if (i % 4 != 3) line(p, point(i + 1), .084 * visible, 0xffdfa0)
            if (i % 4 != 0) continue
            val h = (.34 + .47 * (.5 + .5 * cos(i * PI / 6))) * visible
            line(p, point(i, h), .077 * visible, GOLD)
            star(point(i, h), .21 * visible, WHITE)
        }
    }

    private fun incision() {
        val axis = Vec3(cos(cutAngle), .0, sin(cutAngle))
        val ink = ease((cut + 7) / 7)
        val recoil = ease(cut / 8)
        val tip = 17.35 * ink * field
        for (side in listOf(-1.0, 1.0)) {
            val edge = Vec3(-axis.z * side * split, .18 + .23 * split, axis.x * side * split)
            val peak = edge.add(axis.scale(tip * side))
            trace(edge.add(axis.scale(tip * recoil * side)), peak, (.044 + .16 * ink) * (1 - recoil), WHITE)
            star(bed(peak), .56 * ink * (1 - recoil), GOLD)
        }
    }

    private fun iris() {
        val progress = ease((age - SpellTiming.GATE) / 11)
        if (progress <= 0) return
        val lock = ease((cut + 11) / 9)
        val r = (2.25 + .18 * sin(age * .14) + 2.45 * lock + 5.65 * curl) * (1 - pull)
        val turn = .016 * age + .46 * lock + 1.62 * pull
        val ink = blend(if (glass) 0x5f96c7 else 0xd18a48, accent, lock * (1 - .68 * curl))
        val pulse = lifts.maxOfOrNull { it.light * ease((it.phase - .4) * 3) } ?: .0
        repeat(9) { blade ->
            val a = blade * 2 * PI / 9 + turn
            val side = if (sin(a - cutAngle) > 0) 1.0 else -1.0
            fun p(t: Double, edge: Double): Vec3 {
                val bend = sin(PI * t)
                val angle = a + .64 * t + curl * (1.25 * t + edge * .28 * bend)
                val length = r * (1 + .35 * curl * t - .28 * pull * t) - .42 * pulse * bend
                return polar(angle, length, .08 + split * (.52 + .41 * side) + .73 * curl * bend)
            }
            for (sign in -1..1 step 2) {
                if (sign > 0 && curl <= .0) continue
                var last = p(.0, sign.toDouble())
                for (k in 1..8) {
                    val t = progress * k / 8
                    val point = p(t, sign.toDouble())
                    val color = if (sign > 0) 0x91633f else blend(ink, WHITE, pulse + pull)
                    line(last, point, .092 + .044 * pulse, color)
                    last = point
                }
            }
            line(p(.0,.0), polar(a, r * .81, .21), .12, blend(0xb77d44, WHITE, pulse))
        }
    }

    // Ground lines need thickness even when viewed almost parallel to the floor.
    // Sample along each moving stroke directly so the square grains move with the pen.
    private fun line(a: Vec3, b: Vec3, width: Double, color: Int) {
        val w = width * weight
        if (w < .004 || a.distanceToSqr(b) < 1e-8) return
        val tint = blend(color, 0x182141, .08 + .46 * pull)
        val delta = b.subtract(a)
        if (mesh.pixelSamples) {
            val count = ceil(delta.length() / (Field.SEAL.pitch * mesh.spacing)).toInt()
            // Keep the last grains visible as the winding strokes meet at the focus.
            val size = (grainSize + w * .98) * sqrt(mesh.spacing)
            for (k in 0 until count) {
                val t = k.toDouble() / count
                mesh.grain(a.x + delta.x * t, a.y + delta.y * t, a.z + delta.z * t, size, tint)
            }
        } else {
            mesh.line(a, b, w, tint)
        }
    }

    private fun star(p: Vec3, s: Double, color: Int) {
        if (s < .03) return
        line(p.add(-s, .0, .0), p.add(s, .0, .0), .31 * s, color)
        line(p.add(.0, -s * .35, .0), p.add(.0, s * 1.62, .0), .4 * s, WHITE)
    }

    private companion object {
        const val GOLD = 0xffbb49
        const val WHITE = 0xfffeef
    }
}
