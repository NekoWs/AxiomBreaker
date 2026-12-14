package work.nekow.axiombreaker.starfire

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.material.MapColor
import work.nekow.axiombreaker.*
import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** Only the original colour and position survive the terrain survey. A cast
 * can neither remove real blocks nor keep a chunk loaded. */
internal class Upheaval(level: ClientLevel, origin: Manifestation, floor: SealFloor) {
    private class Chip(val id: Int, val radius: Double, val azimuth: Double, val rgb: Int, val cap: Int)

    private val chips = buildList {
        val f = origin.forward
        for (i in 1..226) {
            val a = i * 2.399963
            val r = 2.5 + 15.6 * sqrt(seed(i + 71))
            val x = r * cos(a)
            val z = r * sin(a)
            val pos = BlockPos.containing(origin.center.add(x * f.z + z * f.x, floor.heightAt(x, z) - .09, z * f.z - x * f.x))
            if (!level.isLoaded(pos)) continue
            val surface = level.getBlockState(pos).getMapColor(level, pos)
            if (surface == MapColor.WATER || surface == MapColor.NONE) continue
            val top = surface.col
            val side = if (surface == MapColor.GRASS) 0x855a40 else blend(top, 0x322231, .29)
            add(Chip(i, r, a, side, top))
        }
    }

    fun rocks(c: ProceduralCanvas, m: Wind) {
        for (j in 0 until min(chips.size, m.samples(226))) {
            val chip = chips[j]
            val k = seed(chip.id + 45)
            val w = seed(chip.id + 673)
            val age = m.t - 1 - 31 * k - .71 * (chip.radius - 3)
            if (age <= .0) continue
            val breakFree = ease(age / 12)
            val fly = ease((age - 4) / (44 + 24 * w))
            val orbit = ease((age - 15) / 86)
            val a = chip.azimuth + fly * 1.42 + max(.0, age - 32) * (.038 + .062 * k) * fly
            val r = chip.radius * (1 - .53 * fly) + orbit * (2 + 3 * sin(.083 * age + chip.id))
            val x = cos(a) * r
            val z = sin(a) * r
            val bounce = .36 * sin(.38 * age) + .19 * sin(.72 * age)
            val y = m.surface(x, z) + breakFree * (1.1 + .67 * k + bounce) +
                fly * (2 + 5 * w) + orbit * (8 + 7 * sin(.047 * age + chip.id))
            val p = m.swallow(Vec3(x, y, z))
            val scale = (.073 + .43 * w.pow(3)) * breakFree * m.visibility(p) * sqrt(m.cone)
            if (scale < .013) continue
            val pitch = (.056 + .15 * k) * age
            val u = polar(scale, a, .0)
            val across = polar(scale, a + PI / 2, .0)
            val v = across.scale(cos(pitch)).add(.0, scale * sin(pitch), .0)
            val top = across.scale(-sin(pitch)).add(.0, scale * cos(pitch), .0).scale(.6 + .38 * k)
            val lit = blend(chip.cap, 0xffb84b, .37 * m.fire + .55 * m.light.impact)
            val dark = blend(chip.rgb, 0x0b0815, .37 + .41 * m.fire)
            val edge = blend(chip.rgb, 0xff5314, (.19 + .41 * w) * m.fire)
            val b = p.subtract(u).subtract(v)
            val d = p.add(u).subtract(v)
            val e = p.add(u).add(v)
            val g = p.subtract(u).add(v)
            fun wall(from: Vec3, to: Vec3, base: Int, rim: Int) {
                c.quad(from.subtract(top), to.subtract(top), to.add(top), from.add(top), ink(base), ink(base), ink(rim), ink(rim))
            }
            wall(b, d, dark, chip.rgb)
            wall(d, e, dark, dark)
            wall(e, g, dark, edge)
            wall(g, b, edge, lit)
            c.quad(b.add(top), d.add(top), e.add(top), g.add(top), ink(lit))
            c.quad(b.subtract(top), d.subtract(top), e.subtract(top), g.subtract(top), ink(dark))
            if (m.full && w > .52) {
                val shift = top.scale(1.006)
                val start = b.add(shift).lerp(d.add(shift), .21)
                val crack = p.add(shift).add(u.scale(.35))
                c.line(start, crack, .05 * scale, ink(dark))
                c.line(crack, e.add(shift), .09 * scale, ink(edge))
            }
        }
    }

    fun sand(c: ProceduralCanvas, m: Wind) {
        val t = m.t
        val start = m.light.phase(0, 13)
        val hot = m.fire
        val brightness = start * (1 - m.light.phase(236, 265))
        if (brightness <= .0) return
        val n = m.samples(2680)
        for (i in 1..n) {
            val w = seed(i + 80)
            val k = seed(i + 38)
            val v = unit(seed(i) + (.007 + .011 * k) * t)
            val r = 1.7 + (1 - v) * (15 + 12 * w)
            val angle = i * 2.399963 + 2.8 * v * v + .23 * m.spin
            val x = r * cos(angle)
            val z = r * sin(angle)
            val y = m.surface(x, z) + .14 + (v * v * v * (1 + hot * 8) + .7 * k) * (.45 + w)
            val p = m.swallow(Vec3(x, y, z))
            val intensity = brightness * ease(min(v, 1 - v) * 6) * m.visibility(p)
            val color = blend(0xd19e71, if (i % 7 == 0) 0x33c9ff else 0xff9b18, hot)
            c.dust(p, (.05 + k * .13) * m.size, ink(color, intensity))
            if (i % 6 == 0) {
                val trail = polar(.19 + .91 * v, angle + 2.35, .34 * v)
                c.line(p, p.subtract(trail.scale(m.cone)), .087 * m.size, ink(color, intensity), .0, color)
            }
        }
        // Thin advancing seams turn into a molten, broken spiral under the wind.
        for (i in 1..m.samples(23)) {
            val length = 10.0 + seed(i) * 9
            val a = i * 2.399963
            var last = Vec3(.0, m.floor.heightAt(.0, .0) + .1, .0)
            for (j in 1..24) {
                val v = j / 24.0
                val b = a - 1.6 * v * hot + .085 * sin(j * 3.2 + i) + .25 * m.spin
                val r = length * v * ease((t - 8 * seed(i)) / 25)
                val x = r * cos(b)
                val z = r * sin(b)
                val p = m.swallow(Vec3(x, m.surface(x, z) + .11, z))
                val power = brightness * (1 - v) * (.5 + .5 * sin(8 * v + .3 * t + i))
                c.line(last, p, .18 * m.cone, ink(0xff8528, power), .12 * m.cone, ink(0xffdf68, power))
                if (!m.lean) c.line(last, p, .95 * m.cone, ink(0xff3514, .29 * power))
                last = p
            }
        }
    }
}
