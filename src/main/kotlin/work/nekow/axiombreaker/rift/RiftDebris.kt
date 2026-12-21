package work.nekow.axiombreaker.rift

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.material.MapColor
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.blend
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.effectVec
import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import kotlin.math.*

/** Capture the first surface on each ray before the block updates arrive.
 * Rendering the chips never queries or retains a level. */
internal class RiftDebris(level: ClientLevel, private val cut: RiftPlane, val terrain: Boolean) {
    private class Chip(
        val origin: Vec3, val color: Int, val index: Int, val surface: Vec3, reach: Double, depth: Double,
    ) {
        val size = minOf(.5 + origin.length() * .035, 11.0, depth * .055)
        // Match the accelerating first edge in RiftArt, with a little
        // variation for the secondary fragments.
        val delay = 13 * (1 - (1 - (origin.length() / reach).coerceIn(.0, 1.0)).pow(1 / 1.8))
    }

    private val chips = buildList {
        if (!terrain) return@buildList
        for (i in 1..202) {
            val angle = ((i - noise(i * 173)) / 101.0 - 1.0) * atan(RiftPlane.SPREAD)
            val ray = cut.offset(sin(angle), .0, cos(angle)).normalize()
            // Traverse only once on the strike. Repeated samples inside the
            // same voxel do not need another chunk or block lookup.
            var d = RiftPlane.NEAR / cos(angle)

            while (d <= cut.reach) {
                val point = cut.eye.add(ray.scale(d))
                val pos = BlockPos.containing(point)
                if (!level.isLoaded(pos)) break
                val state = level.getBlockState(pos)
                if (!state.isAir && state.fluidState.isEmpty) {
                    val color = state.getMapColor(level, pos)
                    if (color != MapColor.NONE) {
                        val entryX = if (abs(ray.x) < 1e-8) Double.NEGATIVE_INFINITY else
                            (pos.x + if (ray.x < .0) 1.0 else .0).let { (it - cut.eye.x) / ray.x }
                        val entryY = if (abs(ray.y) < 1e-8) Double.NEGATIVE_INFINITY else
                            (pos.y + if (ray.y < .0) 1.0 else .0).let { (it - cut.eye.y) / ray.y }
                        val entryZ = if (abs(ray.z) < 1e-8) Double.NEGATIVE_INFINITY else
                            (pos.z + if (ray.z < .0) 1.0 else .0).let { (it - cut.eye.z) / ray.z }
                        val entry = maxOf(entryX, entryY, entryZ)
                        val surface = when (entry) {
                            entryY -> Vec3(.0, -sign(ray.y), .0)
                            entryX -> Vec3(-sign(ray.x), .0, .0)
                            else -> Vec3(.0, .0, -sign(ray.z))
                        }
                        val contact = ray.scale(max(.0, entry)).add(surface.scale(.035))
                        // A vertical stroke can put nearly every ray on
                        // the floor at the caster's feet. Leave the cleft
                        // visible instead of filling the camera with dust.
                        val depth = contact.dot(cut.forward)
                        if (depth > 1.1 && noise(i * 103) < .15 + .85 * ease((depth - 2) / 10))
                            add(Chip(contact, color.col, i, surface, cut.reach, depth))
                    }
                    break
                }
                // Step to the next voxel boundary; even a grazing corner is visited.
                fun exit(cell: Int, start: Double, direction: Double) = if (abs(direction) < 1e-8)
                    Double.POSITIVE_INFINITY else (cell + if (direction > .0) 1.0 else .0).let { (it - start) / direction }
                d = max(d + 1e-6, minOf(exit(pos.x, cut.eye.x, ray.x), exit(pos.y, cut.eye.y, ray.y), exit(pos.z, cut.eye.z, ray.z)) + 1e-6)
            }
        }
    }

    private var first = Double.NaN

    // Item use can happen on either side of a client level tick. Always
    // show the contact frame once even at the very end of that tick.
    fun age(clock: Double): Double {
        if (first.isNaN()) first = min(clock, 2.0)
        return max(.0, clock - first)
    }

    /** A narrow jagged incision on the sampled face. No terrain reads here. */
    fun scars(c: ProceduralCanvas, t: Double, density: Double) {
        for (chip in chips) {
            val i = chip.index
            if (noise(i * 37) > density) continue
            val age = t - chip.delay
            if (age !in .0..18.0) continue
            val power = (1 - ease((age - 5) / 13)) * ease((age + .2) / 1.2)
            val tangent = chip.surface.cross(cut.normal).normalize()
            if (tangent.lengthSqr() < .9) continue
            val across = tangent.cross(chip.surface)
            val length = min(.9, chip.size * .55)
            val width = (.045 + chip.size * .046) * power
            val dark = ink(blend(chip.color, 0x160d19, .82))
            val lip = ink(blend(chip.color, 0xdd771f, .44 + .28 * exp(-.28 * age)))
            val a = chip.origin.add(tangent.scale(-length)).effectVec()
            val b = chip.origin.add(tangent.scale(length)).effectVec()
            for (side in intArrayOf(-1, 1)) {
                val ridge = chip.origin.add(across.scale(side * width)).effectVec()
                c.triangle(a, b, ridge, dark, dark, lip)
            }
        }
    }

    /** The hot leading edge races across the actual surface. Raking jets
     * emerge from the material rather than from a fixed distance in the air. */
    fun sparks(c: ProceduralCanvas, t: Double, density: Double) {
        for (chip in chips) {
            val i = chip.index
            if (noise(i * 37) > density) continue
            val age = t - chip.delay - i * .009
            if (age !in .0..10.0) continue
            val sign = if (i % 2 == 0) 1 else -1
            val push = 1 - exp(-.25 * age)
            val d = chip.size
            val power = 1 - ease((age - 1) / 9)
            val color = if (i % 6 == 0) 0xa4e6ff else 0xff9029
            val span = (1.5 + 6 * noise(i * 71)) * d
            val reach = sign * (1.3 + 6.8 * noise(375 + i).pow(2)) * d
            fun tip(u: Double) = chip.origin.add(cut.offset(u * span, u * reach, -u * 2 * d)).effectVec()
            val end = tip(push)
            val tail = tip(max(.0, push - .45 * (1 - push)))
            c.line(end, tail, .13 * d * power, ink(0xffecc3, power), .005, ink(color, .0))
            c.line(end, tail, .38 * d * power, ink(color, .38 * power), .0, ink(color, .0))
            val center = chip.origin
            val a = center.add(cut.along.scale((-1.9 + push) * d)).effectVec()
            val b = center.add(cut.along.scale(1.1 * d)).effectVec()
            c.line(a, b, .65 * d * power, ink(color, .28 * power), .04, ink(color, .0))
        }
    }

    /** A single contact plume shears away with the cut. */
    fun dust(c: ProceduralCanvas, t: Double, density: Double) {
        for (chip in chips) {
            val i = chip.index
            if (noise(i * 61) > density) continue
            val age = t - chip.delay - .6
            val u = age / (11.0 + noise(i + 37) * 5)
            if (u !in .0..1.0) continue
            val side = if (i % 2 == 0) 1 else -1
            val blast = 1 - exp(-age * .19)
            val size = chip.size
            val drift = (noise(i + 97) * 6.7 - 2) * blast
            val lift = side * blast * (.35 + 3.1 * noise(i * 59).pow(2))
            val center = chip.origin.add(cut.offset(drift * size, lift * size, -size * blast * (1.0 + 3 * noise(i + 11))))
                .add(chip.surface.scale(size * (.55 + 1.6 * blast)))
            val radius = size * (.63 + noise(i + 173) * 1.83) * (.21 + .66 * blast + .56 * u)
            val fade = ease(age / 3.1) * (1 - ease((u - .25) / .75))
            val tint = blend(chip.color, if (i % 4 == 0) 0x362632 else 0x998276, .72)
            val body = ink(blend(tint, 0xffb35d, .82 * exp(-.19 * age)), .48 * fade)
            val clear = ink(tint, .0)
            val pivot = center.effectVec()
            fun edge(k: Int): work.nekow.particledrawing.math.Vec3 {
                val a = (k % 8) * PI / 4 + .09 * age * side + i
                val r = radius * (.76 + .48 * noise(i * 157 + k % 8))
                return center.add(cut.offset(r * 1.36 * cos(a), r * sin(a), .0)).effectVec()
            }
            var prev = edge(0)
            for (k in 1..8) {
                val next = edge(k)
                c.triangle(pivot, prev, next, body, clear, clear)
                prev = next
            }
        }
    }

    fun render(c: ProceduralCanvas, t: Double, density: Double) {
        for (chip in chips) {
            val i = chip.index
            if (noise(i + 245) > density) continue
            val age = t - chip.delay
            if (age <= 0) continue
            val side = if (i % 2 == 0) 1 else -1
            val force = 1 - exp(-.18 * age)
            val travel = chip.size
            val spin = noise(i) * 5 + age * (.11 + .41 * noise(27 + i))
            val scale = (.035 + .28 * noise(i * 91).pow(2.6)) * travel * ease(age / 2) * (1 - ease((age - 4) / 9))
            if (scale < .002) continue
            val center = chip.origin.add(cut.offset(
                (noise(i + 2) * 7 - 1.1) * force * travel,
                side * (1.1 + 5.9 * noise(i + 118)) * travel * force,
                -force * travel * (1 + noise(i) * 3)
            )).add(chip.surface.scale(travel * 1.3 * force))
            val a = cut.offset(cos(spin) * scale, sin(spin) * scale, .24 * scale)
            val b = cut.offset(-sin(spin) * scale, cos(spin) * scale, .0)
            val z = a.cross(b).normalize().scale(.65 * scale)
            val left = center.subtract(a).subtract(b).effectVec()
            val right = center.add(a).subtract(b).effectVec()
            val top = center.add(a).add(b).effectVec()
            val end = center.subtract(a).add(b).effectVec()
            val tip = center.add(z).effectVec()
            val back = center.subtract(z).effectVec()
            val deep = ink(blend(chip.color, 0x140d20, .65))
            val lit = ink(blend(chip.color, 0xffbf67, .8 * exp(-.16 * age)))
            val face = ink(chip.color)
            for (pole in listOf(tip, back)) {
                c.triangle(left, right, pole, deep, deep, face)
                c.triangle(right, top, pole, deep, face, face)
                c.triangle(top, end, pole, lit, lit, face)
                c.triangle(end, left, pole, face, deep, deep)
            }
            c.line(top, end, .19 * scale, lit)
        }
    }
}
