package work.nekow.axiombreaker

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.material.MapColor
import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** Survey the floor once. Grass, grit and lifted chips inherit its colour.
 * No block changes, block entities or chunk requests during playback. */
internal class RivenGround(level: ClientLevel, origin: Manifestation, private val floor: SealFloor) {
    private class Sample(val i: Int, val r: Double, val a: Double, val rgb: Int, val grass: Boolean)

    private val grains = buildList {
        val f = origin.forward
        for (i in 1..92) {
            val r = 3.4 + 14.1 * salt(i * 13)
            val a = i * 2.39996
            val x = r * cos(a)
            val z = r * sin(a)
            val pos = BlockPos.containing(origin.center.add(x * f.z + z * f.x,
                floor.heightAt(x, z) - .09, z * f.z - x * f.x))
            if (!level.isLoaded(pos)) continue
            val block = level.getBlockState(pos)
            if (block.isAir) continue
            val tint = block.getMapColor(level, pos)
            if (tint == MapColor.NONE || tint == MapColor.WATER) continue
            add(Sample(i, r, a, tint.col, tint == MapColor.GRASS || tint == MapColor.PLANT))
        }
    }

    fun draw(c: ProceduralCanvas, m: GazeMotion, view: Vec3, full: Boolean, lean: Boolean) {
        val t = m.age
        if (t >= 368) return
        val n = if (full) 92 else if (lean) 16 else 33
        val quiet = 1 - m.phase(334, 366)
        val heat = .31 * m.pressure + .37 * m.strain
        val sight = m.mark.subtract(view).normalize()
        for (j in 0 until minOf(grains.size, n)) {
            val s = grains[j]
            val k = salt(s.i * 21)
            val start = 2 + 36 * k
            if (t <= start) continue
            val wind = ease((t - start) / 58)
            val lift = ease((t - 69 - 61 * k) / 105)
            val fall = ease((t - 334 - 8 * k) / 23)
            val wave = .5 + .5 * sin(t * .114 + 5 * k)
            val r = s.r * (1 - (.19 * wind + .28 * lift) * (1 - fall))
            val a = s.a + wind * (.47 + .006 * (t - start)) + lift * (1.83 + .65 * k)
            val x = cos(a) * r
            val z = sin(a) * r
            val y = (.1 + .33 * wind * wave + lift * (1.5 + 5.1 * k + wave) *
                (1 - .71 * m.wide) + m.shock * .75) * (1 - fall * fall)
            val p = Vec3(x, floor.heightAt(x, z) + y, z)
            // Let chips disappear into the haze before they cross the prey.
            val visible = ease((p.subtract(view).cross(sight).length() - 1.46) / 2.3) *
                ease((p.distanceTo(view) - 1.1) / 3)
            val size = (.041 + .112 * salt(s.i + 31)) * ease((t - start) / 9) * (1 - fall) * visible
            val color = blend(s.rgb, 0x0a1a1e, .58 * m.veil)
            val light = blend(blend(color, 0xaad1af, .31), 0xe5994a, heat)
            if (size < .001) continue
            val theta = t * (.047 + .061 * k) + s.i
            val u = Vec3(cos(theta), .0, sin(theta)).scale(size)
            val v = Vec3(-sin(theta), .0, cos(theta)).scale(size)
            val w = Vec3(.0, size, .0)
            if (s.grass || s.i % 4 == 0) {
                val tip = p.add(v.scale(2.8)).add(w.scale(wave * 4 - 2))
                val side = u.scale(.52)
                c.triangle(p.subtract(side), p.add(side), tip, ink(color), ink(light), ink(light))
                c.triangle(p, tip, tip.add(w).add(u), ink(color), ink(light), ink(color))
            } else {
                val roll = theta * 1.7
                val side = v.scale(cos(roll)).add(w.scale(sin(roll)))
                val top = w.scale(.58 * cos(roll)).subtract(v.scale(.58 * sin(roll)))
                val corner = p.subtract(u).subtract(side)
                val face = corner.add(u).add(u)
                val back = face.add(side).add(side)
                val end = corner.add(side).add(side)
                val base = ink(blend(color, 0x030409, .69))
                val edge = ink(light)
                val dark = ink(color)
                fun wall(a: Vec3, b: Vec3, tint: Int) = c.quad(a.subtract(top), b.subtract(top),
                    b.add(top), a.add(top), base, base, tint, tint)
                wall(corner, face, dark)
                wall(face, back, base)
                wall(back, end, dark)
                wall(end, corner, edge)
                c.quad(corner.add(top), face.add(top), back.add(top), end.add(top), edge, dark, dark, edge)
                c.quad(end.subtract(top), back.subtract(top), face.subtract(top), corner.subtract(top), base, base, base, base)
            }
            if (lift < 1) {
                val drift = Vec3(-sin(a), .08 * sin(theta), cos(a)).scale((.15 + 1.23 * wind) * (1 - lift))
                c.line(p, p.subtract(drift), size * .26, ink(light), .0, ink(color))
            }
        }
        if (lean || quiet <= .0) return
        // Branching seams crawl outwards before the coils break the surface.
        for (i in 1..(if (full) 12 else 6)) {
            val reach = ease((t - 23 - salt(i) * 30) / 63) * quiet
            if (reach < .01) continue
            var last = Vec3(.0, floor.heightAt(.0, .0) + .09, .0)
            for (j in 1..16) {
                val a = 2.39996 * i + .38 * sin(.32 * j + i + .024 * t) + .15 * salt(i * 37 + j)
                val r = j * reach * (1 + .12 * sin(i.toDouble()))
                val x = r * cos(a)
                val z = r * sin(a)
                val q = Vec3(x, floor.heightAt(x, z) + .095, z)
                val weight = reach * (1 - j / 17.0)
                val pulse = (.5 + .5 * sin(j * .77 + t * .15 + i)).pow(4)
                val color = ink(blend(0x061415, blend(0x539389, 0xba773d, heat), pulse * .62))
                c.line(last, q, .24 * weight, ink(0x03060a), .13 * weight, color)
                if (j % 3 == 0) c.line(q, q.add(-sin(a), .0, cos(a)), .11 * weight, color, .0, ink(0x03060a))
                last = q
            }
        }
    }
}
