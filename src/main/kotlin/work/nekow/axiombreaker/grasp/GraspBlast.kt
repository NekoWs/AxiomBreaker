package work.nekow.axiombreaker.grasp

import net.minecraft.client.Minecraft
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.axiombreaker.rift.noise
import work.nekow.particledrawing.api.procedural.*
import kotlin.math.*

/** The projectile and the blast have different axes. The first follows the real
 * core-to-hit vector. The latter expands around the hit in the world's frame. */
internal class GraspBlast(frame: ProceduralFrame, private val shot: GraspShot) : GraspBrush(frame, shot.end) {
    private val end = shot.end
    private val power = Grasp.power(shot.amount)
    private val radius = Grasp.blastRadius(shot.amount)
    private val scale = radius / 25.0
    private val arrival = Grasp.flight(shot.core, end).toDouble()
    private val contact = t - arrival
    private val age = contact - Grasp.IMPLODE
    private val normal = end.subtract(shot.core).normalize().let { if (it.lengthSqr() < 1e-8) Y else it }
    private val x = normal.cross(if (abs(normal.y) > .98) X else Y).normalize()
    private val y = x.cross(normal)
    private val settings = Minecraft.getInstance().options
    private val effects = settings.screenEffectScale().get()
    private val light = if (settings.hideLightningFlash().get()) .42 else 1.0

    fun draw(seconds: Double) {
        if (t >= 2.0 && contact < 6.0) wake()
        if (t < arrival) {
            projectile()
            return
        }
        if (age < 0) {
            enclosure(seconds)
            return
        }
        if (age <= 30 && effects > .0)
            GlassOptics.grasp(19, end, Vec3.ZERO, Vec3.ZERO, age, power, effects * (.52 + .48 * light))
        if (age >= 101.0) return
        if (age < 41) frame.layer("fronts", glow, ProceduralPriority.OUTLINE) { fronts(it) }
        if (age < 35) sun()
        if (age < 93) frame.layer("ejecta", glow, ProceduralPriority.DETAIL) { ejecta(it) }
        if (age < 94) frame.layer("cinders", alpha, ProceduralPriority.DETAIL) { cinders(it) }
        plume()
    }

    private fun projectile() {
        val launch = (t / 2.0).coerceIn(.0, 1.0)
        val progress = ((t - 2.0) / max(1.0, arrival - 2.0)).coerceIn(.0, 1.0)
        val position = shot.core.lerp(end, progress)
        val body = Grasp.coreRadius(shot.amount, 1.0) * (1 + .55 * sin(PI * launch) - .29 * ease(progress * 5))
        val visible = min(body, max(.4, camera.distanceTo(position) * .12))
        val (right, up) = basis(position)
        billboard(14, position, visible / .30, t, 1.0, light)
        frame.layer("projectile", glow, ProceduralPriority.OUTLINE) { c ->
            c.disc(position, right, up, visible * .61, WHITE, light, light * .86, 48)
            c.star(position, visible * .24, ICE, light * .9, 2.2)
            if (t < 2.0) {
                val d = visible * (1 + launch * 3)
                val fade = sin(PI * launch)
                c.ring(position, x, y, d, visible * .18, WHITE, fade * light, steps = 96)
                for (sign in signs) {
                    val tip = position.add(normal.scale(sign * visible * (3.0 + 3.0 * launch)))
                    c.stroke(position, tip, visible * .52, ICE, fade, .0, .0)
                    c.stroke(position, tip, visible * .13, WHITE, fade * light, .0, .0)
                }
                return@layer
            }
            val travel = shot.core.distanceTo(end)
            val passed = travel * progress
            val tail = min(passed, body * 4.5)
            for (i in 0..if (crowded) 39 else 95) {
                val a = TAU * noise(i * 43 + 15)
                val radial = x.scale(cos(a)).add(y.scale(sin(a)))
                val u = noise(i * 71 + 17)
                val d = tail * u
                val p = position.subtract(normal.scale(d)).add(radial.scale(visible * (.54 + u * .9)))
                val tip = p.subtract(normal.scale(min(passed - d, body * (.45 + noise(i + 4) * 1.4))))
                    .add(radial.scale(visible * (.1 + .3 * u)))
                val k = (1 - u) * (.45 + .55 * noise(i * 11))
                c.stroke(p, tip, visible * .035, ICE, k, .0, .0)
                c.stroke(p, tip, visible * .008, WHITE, k, .0, .0)
            }
        }
    }

    private fun wake() {
        val progress = (t - 2.0) / (arrival - 2.0)
        val body = Grasp.coreRadius(shot.amount, 1.0)
        frame.layer("mach", glow, ProceduralPriority.OUTLINE) { c ->
            // An expanding cone of visible wake with discrete detached
            // pressure fronts. Each front stays at its traversal point.
            for (i in 0..if (crowded) 3 else 7) {
                val stamp = (i + 1.0) / 10.0
                if (progress <= stamp) continue
                val lifetime = (progress - stamp) * (arrival - 2.0)
                if (lifetime > 6.0) continue
                val fade = exp(-.30 * lifetime) * (1 - ease((lifetime - 4.0) * .5))
                val at = shot.core.lerp(end, stamp)
                val ring = body * (.74 + lifetime * .42)
                val r = min(ring, max(2.0, camera.distanceTo(at) * .33))
                c.ring(at, x, y, r, body * .085 * fade, ICE, .73 * fade, steps = 64)
                c.ring(at, x, y, r, body * .018 * fade, WHITE, .9 * fade, steps = 64)
                if (effects > .0 && i % 2 == 0)
                    GlassOptics.grasp(26, at, x.scale(r / .78), y.scale(r / .78),
                        (lifetime / 6.0).coerceIn(.0, 1.0), power, effects * fade)
            }
        }
    }

    private fun enclosure(seconds: Double) {
        val u = (contact / Grasp.IMPLODE).coerceIn(.0, 1.0)
        val opening = 1 - (1 - ease(u / .30)).pow(3)
        val pull = ease((u - .65) / .35)
        val enclosure = radius * (0.055 + .945 * opening) * (1 - .94 * pull)
        val (right, up) = basis(end)
        if (effects > .0)
            billboard(25, end, enclosure / .85, u, power, effects * (1 - .65 * pull))
        val flash = (seconds - arrival / 20.0) / .16
        if (flash in .0..1.0 && effects > .0 && light == 1.0)
            GlassOptics.grasp(17, end, Vec3.ZERO, Vec3.ZERO, flash, power,
                .72 * effects * (1 - ease(flash)))
        if (contact < 5.7) {
            val shock = ease(contact / 5.7)
            billboard(15, end, radius * (.2 + 1.55 * shock) / .80, contact, power,
                (1 - shock) * effects)
        }
        frame.layer("compression", glow, ProceduralPriority.OUTLINE) { c ->
            // A perturbed spherical envelope with latitude/longitude
            // ripples to give a distinct silhouette from the outgoing shock.
            for (j in 0..2) {
                val a = j * PI / 3.0 + contact * .036
                val axis = right.scale(cos(a)).add(up.scale(sin(a)))
                val other = right.scale(-sin(a) * .23).add(up.scale(cos(a) * .23))
                    .add(right.cross(up).scale(.97))
                fun edge(v: Double): Vec3 {
                    val r = enclosure * (1 + .036 * sin(v * 7 + a * 3 - contact * .3) +
                        .018 * cos(v * 13 + a * 5))
                    return end.add(axis.scale(cos(v) * r)).add(other.scale(sin(v) * r))
                }
                var previous = edge(.0)
                for (i in 1..80) {
                    val next = edge(TAU * i / 80)
                    c.stroke(previous, next, radius * .007 * (1 - pull), ICE, .62)
                    c.stroke(previous, next, radius * .0018 * (1 - pull), WHITE, .83 * light)
                    previous = next
                }
            }
            for (i in 0..if (crowded) 31 else 72) {
                val seed = noise(i * 47 + 9)
                val theta = TAU * noise(i * 71 + 5)
                val v = 2 * noise(i * 137 + 1) - 1
                val h = sqrt(max(.0, 1 - v * v))
                val dir = Vec3(cos(theta) * h, v, sin(theta) * h)
                val phase = (u - .15 - seed * .39) / .45
                if (phase !in .0..1.4) continue
                val blink = sin(PI * phase.coerceIn(.0, 1.0)).pow(2)
                val distance = enclosure * (.34 + .65 * noise(i * 31))
                val at = end.add(dir.scale(distance))
                val size = radius * (.006 + .020 * seed) * (1 - .70 * pull)
                c.star(at, size * (1 + blink), if (i % 7 == 0) PEARL else ICE, blink * light, 1.3)
                if (pull > .0) {
                    val from = end.add(dir.scale(distance * (1 + .3 * pull)))
                    val tip = end.add(dir.scale(distance * (1 - .66 * pull)))
                    c.stroke(from, tip, radius * .013 * blink, WHITE, max(blink, pull) * light, .0, .0)
                }
            }
            if (pull > 0.0) {
                c.disc(end, right, up, enclosure * .68, WHITE, pull * light, .0, 48)
                c.star(end, enclosure * .22, WHITE, pull * light, 2.7)
            }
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
