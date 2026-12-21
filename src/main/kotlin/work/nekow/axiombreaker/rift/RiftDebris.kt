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
    private class Chip(val origin: Vec3, val color: Int, val index: Int)
    private val chips = buildList {
        for (i in 1..142) {
            val x = (noise(i * 173) - .5) * 2 * RiftPlane.SPREAD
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

    fun render(c: ProceduralCanvas, t: Double, density: Double) {
        for (chip in chips) {
            val i = chip.index
            if (noise(i + 245) > density) continue
            val age = t - noise(i + 71) * 4
            if (age <= 0) continue
            val side = if (i % 2 == 0) 1 else -1
            val force = 1 - exp(-.18 * age)
            val travel = min(1.5, chip.origin.length() / 16)
            val spin = noise(i) * 5 + age * (.11 + .41 * noise(27 + i))
            val scale = (.028 + .17 * noise(i * 91).pow(2)) * travel * ease(age / 2) * (1 - ease((t - 16) / 13))
            if (scale < .002) continue
            val center = chip.origin.add(cut.offset(
                (noise(i + 2) * 4 - .8) * force * travel,
                side * (1.8 + 4.5 * noise(i + 118)) * travel * force,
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
