package work.nekow.axiombreaker

import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** After the hush the light has no visible emitter. It tears straight down
 * the world axis through the suspended body to the actual floor of the seal. */
internal class Descent(private val mesh: CanvasMesh) {
    fun render(age: Double, skyY: Double, focusY: Double, ground: SealFloor, distance: Double) {
        val m = EclipseMotion(age)
        if (m.descent <= .0) return
        val scale = focusScale(distance)
        val top = skyY + 32
        val floor = ground.above(Vec3.ZERO)
        val t = m.close
        val y = top + (focusY - top) * m.descent + (floor.y - focusY) * m.groundStrike
        val power = scale * m.descent * m.blaze
        if (power > .001) {
            // Draw an uninterrupted incandescent centre with a ragged sheath.
            // As the core cuts out, the outer filaments keep moving upwards.
            val n = if (mesh.crowded) 10 else 18
            val height = top - y
            fun core(u: Double) = Vec3(.0, y + height * u, .0)
            fun width(u: Double) = power * (.62 + 2.27 * (1 - u).pow(4) + .9 * m.flash)
            for (i in 0 until n) {
                val u = i.toDouble() / n
                val v = (i + 1.0) / n
                val a = core(u)
                val b = core(v)
                mesh.line(a, b, width(u), WHITE, width(v), WHITE)
                for (side in -1..1 step 2) {
                    fun hem(f: Double): Vec3 {
                        val wave = .32 * sin(47 * f + side * 2.4 + t * 1.16)
                        return core(f).add(side * width(f) * (.71 + wave * .53), .0, wave)
                    }
                    mesh.line(hem(u), hem(v), .36 * width(u), GOLD, .18 * width(v), WHITE)
                }
            }
            val rays = if (mesh.crowded) 12 else 28
            repeat(rays) { i ->
                val angle = 2.39996 * i
                val noise = sin(i * 34.81)
                val u = (i * .618034 + (t + 4) * (.062 + .018 * noise)) % 1
                val r = (2.06 + 2.18 * u + .94 * noise) * scale
                val a = core(u * .69).add(r * cos(angle), .0, r * sin(angle))
                val b = a.add(.12 * r * cos(angle), height * (.14 + .09 * noise), .12 * r * sin(angle))
                val tint = if (i % 3 == 0) WHITE else GOLD
                mesh.line(a, b, (.23 + .12 * noise) * power * sin(PI * u), tint, .0, WHITE)
            }
        }
        if (t < .0 || t >= 13) return
        val spread = 1 - (1 - t / 13).pow(4)
        val fade = 1 - ease((t - 3) / 10)
        val energy = scale * fade
        // A crown of broken dark matter at the impact, not a second blast.
        // It rides the shock front and breaks up into individual embers.
        val r = SpellTiming.waveRadius(t)
        val count = if (mesh.crowded) 36 else 78
        repeat(count) { i ->
            val a = 2 * PI * i / count
            val noise = sin(i * 14.97)
            val direction = Vec3(cos(a), .0, sin(a))
            val foot = ground.above(direction.scale(r * (.48 + .26 * noise)))
            val lip = ground.above(direction.scale(r))
            val height = (if (i % 5 == 0) 9.7 else 4.4) * (.84 + .45 * noise)
            val tip = lip.add(.0, height * energy * (.37 + .63 * spread), .0)
            val tint = if (i % 3 == 0) GOLD else WHITE
            mesh.line(foot, tip, (.34 + .14 * noise) * energy, tint, .0, GOLD)
            if (i % 2 == 0) {
                val chip = tip.add(.0, height * spread * .6, .0)
                mesh.spike(chip, chip.subtract(direction.scale(1.31 * energy)).add(.0, -energy, .0),
                    (.23 + .09 * noise) * energy, 0x160913, GOLD)
            }
            mesh.grain(tip, .146 * energy, tint)
        }
    }

    // The glow shares the hard geometry's timing and depth; no screen overlay.
    fun light(age: Double, skyY: Double, focusY: Double, ground: SealFloor, distance: Double) {
        val m = EclipseMotion(age)
        val scale = focusScale(distance)
        val focus = Vec3(.0, focusY, .0)
        fun flare(center: Vec3, width: Double, height: Double, tint: Int, power: Double) {
            if (power <= .003) return
            var last = center.add(width * scale, .0, .0)
            for (i in 1..32) {
                val a = i * PI / 16
                val next = center.add(width * cos(a) * scale, height * sin(a) * scale, .0)
                val u = center.lerp(last, .32)
                val v = center.lerp(next, .32)
                mesh.glow(center, center, u, v, tint, power, power * .28)
                mesh.glow(u, v, next, last, tint, power * .28)
                last = next
            }
        }
        if (m.fold < -1) {
            val light = ease((age - SpellTiming.LIFT) / 22) * (1 - ease((m.fold + 9) / 8))
            for (side in -1..1 step 2) {
                flare(focus.add(side * 9.3 * scale, 4.2 * scale, 1.65), 13.1, 9.5, GOLD, .34 * light)
            }
            flare(focus.add(.0, .0, 2.3), 5.2, 6.5, 0xff9041, .62 * light)
        }
        if (m.cutHit > .0) {
            val a = focus.add(m.cutTail * scale, m.cutTail * scale * EclipseMotion.CUT_ANGLE, -.92 * scale)
            val b = focus.add(m.cutFront * scale, m.cutFront * scale * EclipseMotion.CUT_ANGLE, -.92 * scale)
            val center = a.lerp(b, .5)
            for (side in -1..1 step 2) {
                val edge = center.add(.0, 3.7 * scale * side, .0)
                mesh.glow(center, center, edge, a, 0xff8431, .94 * m.cutHit)
                mesh.glow(center, center, edge, b, 0xff8431, .94 * m.cutHit)
            }
        }
        if (m.voidRadius > .001 && m.rimLight > .0) {
            val r = m.voidRadius * scale
            val rim = UmbraRim(Vec3(mesh.eye.x, mesh.eye.y - focusY, mesh.eye.z), r)
            var p = focus.add(rim.at(.0))
            var outer = focus.add(rim.at(.0, .67 * r))
            for (i in 1..80) {
                val a = i * PI / 40
                val q = focus.add(rim.at(a))
                val next = focus.add(rim.at(a, .67 * r))
                mesh.glow(p, q, next, outer, 0xff6816, (.59 + .33 * m.foldHit) * m.rimLight)
                p = q
                outer = next
            }
        }
        if (m.descent <= .0) return
        val floor = ground.above(Vec3.ZERO)
        val top = Vec3(.0, skyY + 32, .0)
        val head = top.lerp(focus, m.descent).lerp(floor, m.groundStrike)
        for (side in -1..1 step 2) {
            val d = Vec3(side * 6.3 * scale, .0, .0)
            mesh.glow(top, head, head.add(d), top.add(d), 0xffb34f, .82 * m.blaze * m.descent)
        }
        flare(focus.add(.0, .0, -1.46), 24.0, 3.2, GOLD, .92 * m.flash)
        flare(floor, 15.2, 9.2, 0xff8327, m.blaze * m.groundStrike)
    }

    private companion object {
        const val GOLD = 0xffb341
        const val WHITE = 0xffffef
    }
}
