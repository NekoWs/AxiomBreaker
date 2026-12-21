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
internal class RiftDebris(level: ClientLevel, private val cut: RiftPlane) {
    private class Chip(val origin: Vec3, val color: Int, val index: Int) {
        val size = min(1.65, origin.length() / 17)
        val delay = .045 * origin.length() + noise(index + 71) * 2.8
    }

    private val chips = buildList {
        for (i in 1..202) {
            val x = tan(((i - noise(i * 173)) / 101.0 - 1.0) * atan(RiftPlane.SPREAD))
            val ray = cut.offset(x, (noise(i + 98) - .5) * .024, 1.0).normalize()
            var d = RiftPlane.NEAR
            while (d < RiftPlane.RANGE) {
                val pos = BlockPos.containing(cut.eye.add(ray.scale(d)))
                if (!level.isLoaded(pos)) break
                val state = level.getBlockState(pos)
                if (!state.isAir && state.fluidState.isEmpty) {
                    val color = state.getMapColor(level, pos)
                    if (color != MapColor.NONE) add(Chip(ray.scale(d - .7), color.col, i))
                    break
                }
                d += .62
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
            val power = (1 - ease((age - 1) / 9)) * d
            val color = if (i % 6 == 0) 0xa4e6ff else 0xff9029
            val span = (1.5 + 6 * noise(i * 71)) * d
            val reach = sign * (1.3 + 6.8 * noise(375 + i).pow(2)) * d
            fun tip(u: Double) = chip.origin.add(cut.offset(u * span, u * reach, -u * 2 * d)).effectVec()
            val end = tip(push)
            val tail = tip(max(.0, push - .45 * (1 - push)))
            c.line(end, tail, .056 * power, ink(0xffecc3, power), .005, ink(color, .0))
            c.line(end, tail, .21 * power, ink(color, .38 * power), .0, ink(color, .0))
            val center = chip.origin
            val a = center.add(cut.along.scale((-1.9 + push) * d)).effectVec()
            val b = center.add(cut.along.scale(1.1 * d)).effectVec()
            c.line(a, b, .34 * power, ink(color, .28 * power), .04, ink(color, .0))
        }
    }

    /** Pulverized stone billows once at contact, then again as the two
     * faces settle. Each puff is a soft, irregular fan in the local cut basis. */
    fun dust(c: ProceduralCanvas, t: Double, density: Double) {
        for (chip in chips) {
            val i = chip.index
            if (noise(i * 61) > density) continue
            val second = i % 3 == 0
            val age = t - chip.delay - if (second) 12.2 else 1.6
            val u = age / (if (second) 20.0 else 23.0 + noise(i + 37) * 8)
            if (u !in .0..1.0) continue
            val side = if (i % 2 == 0) 1 else -1
            val blast = 1 - exp(-age * .19)
            val size = chip.size
            val drift = (if (second) 3.4 else .0) + (noise(i + 97) * 6.7 - 2) * blast
            val lift = side * blast * (.35 + 3.1 * noise(i * 59).pow(2)) * (if (second) .55 else 1.0)
            val center = chip.origin.add(cut.offset(drift * size, lift * size, -size * blast * (1.0 + 3 * noise(i + 11))))
                .add(.0, size * (.44 * u - 1.85 * u * u * noise(i)), .0)
            val radius = size * (.63 + noise(i + 173) * 1.83) * (.21 + .66 * blast + .56 * u)
            val fade = ease(age / 3.1) * (1 - ease((u - .25) / .75))
            val tint = blend(chip.color, if (i % 4 == 0) 0x362632 else 0x998276, .72)
            val body = ink(blend(tint, 0xffb35d, (if (second) .17 else .82) * exp(-.19 * age)), .48 * fade)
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
            val scale = (.035 + .28 * noise(i * 91).pow(2.6)) * travel * ease(age / 2) * (1 - ease((t - 19) / 14))
            if (scale < .002) continue
            val center = chip.origin.add(cut.offset(
                (noise(i + 2) * 7 - 1.1) * force * travel,
                side * (1.1 + 5.9 * noise(i + 118)) * travel * force,
                -force * travel * (1 + noise(i) * 3)
            )).add(.0, -.016 * age * age, .0)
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
