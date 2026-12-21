package work.nekow.axiombreaker.grasp

import net.minecraft.client.Minecraft
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.axiombreaker.rift.noise
import work.nekow.particledrawing.api.procedural.*
import kotlin.math.*

/** The beam and the blast have different axes. The first follows the real
 * core-to-hit vector. The latter expands around the hit in the world's frame. */
internal class GraspBlast(frame: ProceduralFrame, private val shot: GraspShot) : GraspBrush(frame, shot.end) {
    private val end = shot.end
    private val power = Grasp.power(shot.amount)
    private val radius = Grasp.blastRadius(shot.amount)
    private val scale = radius / 25.0
    private val age = t - 4.7
    private val normal = end.subtract(shot.core).normalize()
    private val x = normal.cross(if (abs(normal.y) > .98) X else Y).normalize()
    private val y = x.cross(normal)
    private val settings = Minecraft.getInstance().options
    private val effects = settings.screenEffectScale().get()
    private val light = if (settings.hideLightningFlash().get()) .42 else 1.0

    fun draw(seconds: Double) {
        if (age in .0..30.0 && effects > .0)
            GlassOptics.grasp(19, end, Vec3.ZERO, Vec3.ZERO, age, power, effects * (.52 + .48 * light))
        if (t < 2.4) {
            val collapse = ease(t / 2.4)
            val span = min(5.5 + 36.0 * power, max(3.0, camera.distanceTo(shot.core) * .36))
            billboard(14, shot.core, span * 2.04 * (1 - .94 * collapse), t, power, 1 - collapse * .36)
        }
        if (t in 2.4..13.0) {
            val u = (t - 2.4) / 10.6
            val span = min(5.5 + 36.0 * power, max(3.0, camera.distanceTo(shot.core) * .36))
            frame.layer("release", glow, ProceduralPriority.OUTLINE) { c ->
                val (right, up) = basis(shot.core)
                val rim = span * (.22 + .94 * ease(u))
                val fade = (1 - u).pow(2.0)
                c.ring(shot.core, right, up, rim, span * .046 * fade, BLUE, .81 * fade, steps = 80)
                c.ring(shot.core, right, up, rim, span * .009 * fade, ICE, fade, steps = 80)
                c.star(shot.core, span * .18 * fade, CYAN, fade, 2.9)
            }
        }
        if (t in 2.4..18.0) {
            frame.layer("channel", alpha, ProceduralPriority.OUTLINE) { beam(it, false) }
            frame.layer("corona", glow, ProceduralPriority.OUTLINE) { beam(it, true) }
        }
        if (age < .0) return
        if (age >= 101.0) return
        val phase = (seconds - .235) / .24
        if (phase in .0..1.0 && light == 1.0 && effects > .0)
            GlassOptics.grasp(17, end, Vec3.ZERO, Vec3.ZERO, phase, power,
                (1 - ease((phase - .28) / .72)) * .94 * effects)
        if (age < 41) frame.layer("fronts", glow, ProceduralPriority.OUTLINE) { fronts(it) }
        if (age < 35) sun()
        if (age < 93) frame.layer("ejecta", glow, ProceduralPriority.DETAIL) { ejecta(it) }
        if (age < 94) frame.layer("cinders", alpha, ProceduralPriority.DETAIL) { cinders(it) }
        plume()
    }

    private fun beam(c: ProceduralCanvas, lit: Boolean) {
        val leading = ease((t - 2.4) / 2.3)
        val back = ease((t - 4.7) / 5.2)
        val a = shot.core.lerp(end, back)
        val b = shot.core.lerp(end, leading)
        val k = 1 - ease((t - 4.7) / 7.0)
        val w = (.75 + 3.1 * power) * k
        if (!lit) {
            c.stroke(a, b, w * 2.25, 0x063db9, .86 * k)
            c.stroke(a, b, w * 1.62, CYAN, .96 * k)
            c.stroke(a, b, w, WHITE, k)
            return
        }
        c.stroke(a, b, w * 6.9, BLUE, .21 * k)
        c.stroke(a, b, w * 4.4, BLUE, .41 * k)
        c.stroke(a, b, w * 2.1, ICE, .78 * k)
        c.stroke(a, b, w * .73, WHITE, k)
        c.star(a, (2.1 + 1.15 * power) * k, BLUE, k, 1.54)
        c.star(b, (2.7 + 1.9 * power) * k, ICE, k, 1.96)
        for (i in 0..5) {
            val u = (t - i * .48) / 11.5
            if (u !in .0..1.0) continue
            val front = shot.core.lerp(end, min(leading, .013 + i * .13))
            val radius = (.85 + (1 - (1 - u).pow(3)) * (6.6 - i * .47)) * scale
            val tint = if (i % 3 == 1) GOLD else ICE
            c.ring(front, x, y, radius, .44 * (1 - u), BLUE, .67 * (1 - u))
            c.ring(front, x, y, radius, .13 * (1 - u), tint, 1 - u)
        }
        for (i in 1..if (crowded) 45 else 135) {
            val seed = noise(i * 13)
            val u = (noise(8 + i) + .055 * t * (1 + seed)) % 1
            val theta = TAU * seed + t * .054
            val r = scale * (1.0 + 2.8 * noise(i * 34) + .21 * t)
            val offset = x.scale(cos(theta) * r).add(y.scale(sin(theta) * r))
            val tip = a.lerp(b, u).add(offset)
            val tail = a.lerp(b, max(.0, u - .03 - .16 * noise(i + 20))).add(offset.scale(.92))
            c.stroke(tip, tail, .036 + .116 * seed, if (i % 3 == 0) PEARL else ICE,
                sin(PI * u) * k, .0, .0)
        }
    }

    private fun fronts(c: ProceduralCanvas) {
        val (right, up) = basis(end)
        for (j in 0..2) {
            val u = (age - 3.65 * j) / (29 + 2.0 * j)
            if (u !in .0..1.0) continue
            val speed = 1 - (1 - u).pow(3.23)
            val r = (.75 + (57 - 8.7 * j) * speed) * scale
            val fade = (1 - u).pow(1.63)
            val col = if (j == 1) PEARL else GOLD
            val center = end.add(.0, (1.05 + j * 1.34 + 2.7 * speed) * scale, .0)
            val z = Vec3(.0, .075 * sin(j * 2.5), 1.0)
            c.ring(center, X, z, r, scale * 1.86 * fade, 0xff6414, .59 * fade, steps = 135)
            c.ring(center, X, z, r, scale * .39 * fade, col, fade, steps = 135)
            c.ring(center, X, z, .96 * r, scale * .17 * fade, WHITE, .87 * fade, steps = 135)
            for (i in 0..5) {
                c.ring(center, X, z, r * (.89 + .018 * i), scale * .11, col, fade,
                    i * 1.05 + t * .036, .085, 18)
            }
            if (j == 0) {
                val shock = (.55 + 30 * speed) * scale
                c.ring(end, right, up, shock, .31 * fade, ICE, .63 * fade, steps = 140)
                billboard(15, end, shock / .80, age, power, fade * effects)
            }
        }
        val blast = (1 - ease((age - 4.0) / 22.0)) * light
        c.disc(end, right, up, scale * (14.0 + age), GOLD, .58 * blast)
        c.star(end, scale * (7.7 + age * .18), PEARL, blast, 2.15)
    }

    private fun sun() {
        val u = ease(age / 14.0)
        val r = radius * (.018 + 1.07 * u)
        val fade = 1 - ease((age - 11) / 17.0)
        val at = end.add(.0, radius * .32 * u, .0)
        val (right, up) = basis(at)
        billboard(16, at, r * 1.15, age / 20.0, power, fade)
        frame.layer("photosphere", glow, ProceduralPriority.OUTLINE) { c ->
            c.disc(at, right, up, r * 1.6, GOLD, .31 * fade, sides = 72)
            c.disc(at, right, up, r * 1.07, PEARL, .65 * fade, .19 * fade, 72)
            for (i in 0..if (crowded) 48 else 112) {
                val angle = TAU * noise(i * 73)
                val dir = right.scale(cos(angle)).add(up.scale(sin(angle)))
                val outer = radius * (.7 + noise(i * 21 + 82) * 2.8) * u
                val inner = outer * (.2 + .38 * noise(i + 6))
                val k = fade * (1 - ease(age / 19.0))
                c.stroke(at.add(dir.scale(inner)), at.add(dir.scale(outer)), radius * .012 * k,
                    if (i % 3 == 0) WHITE else GOLD, k * .87, .0, .0)
            }
            c.star(at, max(.1, r * .18), PEARL, fade, 2.5)
        }
    }

    private fun ejecta(c: ProceduralCanvas) {
        val count = if (crowded) 210 else (530 + 345 * power).toInt()
        for (i in 1..count) {
            val seed = noise(i + 419)
            val t = age - 5.6 * noise(i * 3)
            val life = 18.0 + 63 * noise(i + 516)
            val f = t / life
            if (f !in .0..1.0) continue
            val angle = TAU * noise(i * 57)
            val fast = i % 3 == 0
            val dx = cos(angle)
            val dz = sin(angle)
            val radius = (9 + 32 * noise(124 + i)) * scale
            val rise = scale * (if (fast) 6.5 + 31 * seed else 2.5 + 20 * seed)
            fun at(u: Double): Vec3 {
                val drag = 1 - exp(-u * if (fast) 7.7 else 3.75)
                val dist = radius * drag
                return end.add(dx * dist, rise * drag - (rise + 3.0) * u * u, dz * dist)
            }
            val p = at(f)
            val trail = at(max(.0, f - (if (fast) .079 else .031)))
            val w = (.046 + .12 * noise(i * 21)) * scale
            val k = (1 - f) * (.58 + .42 * seed)
            val color = if (i % 5 == 0 || age < 9) ICE else if (i % 4 == 0) PEARL else GOLD
            c.stroke(p, trail, w * 3.5, if (color == ICE) BLUE else 0xff5b0c, .47 * k, .0, .0)
            c.stroke(p, trail, w, color, k, .0, .0)
            c.spark(p, w * 1.82, WHITE, k)
            if (i % 19 == 0) c.star(p, w * 2.38, color, k)
        }
    }

    private fun cinders(c: ProceduralCanvas) {
        for (i in 1..if (crowded) 180 else 630) {
            val t = age - noise(i * 43) * 19.0
            val u = t / (27.0 + noise(321 + i) * 46.0)
            if (u !in .0..1.0) continue
            val theta = TAU * noise(i * 23) + u * .45
            val d = (4.0 + 23 * noise(i + 222)) * scale * (1 - exp(-u * 7))
            val h = ((1 - exp(-u * 4)) * (7 + 17 * noise(i + 82)) - u * u * 12) * scale
            val p = end.add(d * cos(theta), h, d * sin(theta))
            val size = (.067 + .18 * noise(i + 105)) * (1.0 - u)
            c.spark(p, size, if (i % 3 == 1) 0x33262c else 0xffac4e, 1 - u)
        }
    }

    private fun plume() {
        val u = age / 20.0
        val z = if (shot.impact) 1.0 else .88
        val hot = 1.0 - ease((u - .66) / 1.62)
        val height = scale * (1.55 + 12.3 * (1 - exp(-u * 1.2)))
        val center = end.add(.0, height, .0)
        val radius = scale * (2.3 + 13.1 * (1 - exp(-u * 5))) * z
        billboard(18, center, radius, u * .88, .0, hot * (.82 + .18 * light))
        // Independent convection cells rise, roll over the crown and drift
        // apart. Vary their depth, expansion, cooling rate and noise origin.
        for (i in 1..if (crowded) 17 else 37) {
            val seed = noise(83 * i)
            val s = u - .16 - .52 * noise(i + 93)
            if (s < .0) continue
            val foot = i % 3 == 0
            val angle = TAU * noise(i * 51) + s * .18
            val roll = 1 - exp(-s * 1.95)
            val radiusOut = if (foot) 9.0 + 22.0 * seed else 6.0 + 16 * seed
            val d = scale * (1.6 + radiusOut * roll)
            val h = scale * (if (foot) .8 + 4.8 * roll else
                3.2 + (17.6 + 12.8 * noise(i + 6)) * roll + 5.8 * s + 2.5 * sin(angle + s * 1.7))
            val p = end.add(d * cos(angle) + s * .68, h, d * sin(angle))
            val size = scale * (.48 + roll * (if (foot) 5.6 else 8.5)) * (.75 + .48 * noise(i + 47))
            val life = ease(s / .22) * (1 - ease((s - .72) / (2.35 + .86 * seed)))
            billboard(18, p, size, s * (.66 + .24 * seed), seed + i * 1.45, life * (if (foot) .72 else .92))
        }
    }
}
