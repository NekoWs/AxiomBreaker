package work.nekow.axiombreaker.grasp

import net.minecraft.client.Minecraft
import net.minecraft.world.phys.AABB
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
    private val body = Grasp.coreRadius(shot.amount, 1.0)
    private val arrival = shot.flight.toDouble()
    private val contact = t - arrival
    private val age = contact - Grasp.IMPLODE
    private val normal = end.subtract(shot.core).normalize().let { if (it.lengthSqr() < 1e-8) Y else it }
    private val x = normal.cross(if (abs(normal.y) > .98) X else Y).normalize()
    private val y = x.cross(normal)
    private val settings = Minecraft.getInstance().options
    private val effects = settings.screenEffectScale().get()
    private val light = if (settings.hideLightningFlash().get()) .42 else 1.0

    fun draw(flashAge: Double) {
        if (contact < 10) GlassOptics.cloudSpan(AABB(shot.core, end).inflate(body),
            1 - ease(contact / 10))
        if (contact >= .0 && age < 52) GlassOptics.cloudSpan(AABB(end, end).inflate(radius).expandTowards(.0, radius, .0),
            ease(contact / 5) * (1 - ease((age - 20) / 32)))
        if (contact < 2.0 && t >= .0 && light == 1.0) {
            // Anchor the rushing air to the destination. The floating island
            // often starts high above or even behind the player's camera.
            val force = (.74 + .26 * power) * (1 - ease((contact + 1.3) / 3.3))
            GlassOptics.grasp(27, end, Vec3.ZERO, Vec3.ZERO, t, power, effects * force)
        }
        if (t < arrival) projectile()
        if (t > 2.0 && contact < 10.0) wake()
        if (contact < .0) return
        if (age < .0) enclosure(flashAge)
        else GraspNova(frame, end, power, radius, age, effects, light, shot.impact).draw(flashAge)
    }

    private val travel get() = shot.core.distanceTo(end)
    // Front-load the speed so even a high, rearward source crosses
    // the player's view for more than a single frame before impact.
    private val progress get() = ((t - 2.0) / (arrival - 2.0)).coerceIn(.0, 1.0).let {
        it * (1.8 - .8 * it)
    }
    private fun passed(at: Double) = t - 2.0 -
        (arrival - 2.0) * (1.8 - sqrt(3.24 - 3.2 * at)) / 1.6

    private fun projectile() {
        val launch = ease(t / 2.0)
        val pos = shot.core.lerp(end, progress)
        val release = if (t < 2) .0 else exp(-(t - 2.0) * 1.8)
        val envelope = if (t < 2) 1.0 - .82 * launch else 1.05 + .51 * release
        val r = min(body * envelope, max(.48, camera.distanceTo(pos) * .16))
        // The white emitter, hot corona and very brief optical overexposure
        // all share the actual trajectory. No independent screen geometry.
        billboard(14, pos, r / .30, t, 1.0, effects * (.76 + .24 * light))
        if (light == 1.0) GlassOptics.grasp(32, pos, Vec3.ZERO, Vec3.ZERO, t, r, effects)
        frame.layer("projectile", glow, ProceduralPriority.OUTLINE) { c ->
            val (right, up) = basis(pos)
            c.disc(pos, right, up, r * 2.24, 0x91caff, .58 * light, sides = 48)
            c.disc(pos, right, up, r, WHITE, 1.0, .97, 48)
            if (t >= 2.0) {
                val back = pos.subtract(normal.scale(min(travel * progress, 9.0 * r)))
                c.stroke(pos, back, r * 1.35, 0x9dd5ff, .72 * light, .0, .0)
                c.stroke(pos, back, r * .66, WHITE, 1.0, .0, .0)
            }
            // Fine luminous matter is compressed into the emitter, then
            // driven off-axis by the outgoing pressure. Keep the trails
            // shorter than the optical wake so the ball has a clear head.
            for (i in 0 until if (crowded) 36 else 90) {
                val a = TAU * noise(i * 43 + 15)
                val radial = x.scale(cos(a)).add(y.scale(sin(a)))
                val seed = noise(i * 71 + 17)
                val flicker = .57 + .43 * noise(i * 11 + floor(t * 2.0 + seed * 4).toInt())
                if (t < 2.0) {
                    val d = body * (.36 + 1.65 * seed) * (1 - .83 * launch)
                    val p = pos.add(radial.scale(d)).subtract(normal.scale(d * noise(i + 91)))
                    c.spark(p, body * (.012 + .024 * seed), WHITE, flicker * launch)
                    val q = p.add(radial.scale(body * .16 * launch))
                    c.stroke(q, p, body * .009, 0xdbefff, .0, endAlpha = .68 * flicker * launch)
                    continue
                }
                val u = seed * seed
                val d = min(travel * progress, body * 6.5) * u
                val spread = r * (.38 + u * (1.15 + noise(i + 4)))
                val p = pos.subtract(normal.scale(d)).add(radial.scale(spread))
                val length = min(travel * progress - d, body * (.15 + .95 * seed))
                val tip = p.subtract(normal.scale(length)).add(radial.scale(r * u * .24))
                val k = (1 - u) * flicker * (.42 + .58 * release)
                c.spark(p, max(.026, r * (.009 + .026 * seed)), WHITE, k)
                c.stroke(p, tip, r * .010, if (i % 7 == 0) 0xb8dcf8 else WHITE, k * .68, .0, .0)
            }
        }
    }

    private fun wake() {
        val length = travel * progress
        if (length < .01) return
        val head = shot.core.lerp(end, progress)
        val mid = shot.core.lerp(head, .5)
        val transverse = normal.cross(camera.subtract(mid)).let { if (it.lengthSqr() < .001) x else it.normalize() }
        val heat = 1 - ease((contact + .35) / 6.8)
        // A broad refractive compression wake follows the real world path.
        // Only a few disconnected pressure fronts persist behind the head.
        GlassOptics.grasp(28, mid, normal.scale(.5 * length), transverse.scale(body * 3.45),
            t, power, heat * effects * (.67 + .33 * light))
        val stamps = if (crowded) 3 else if (travel > 90.0) 6 else 4
        for (i in 0 until stamps) {
            val stamp = .025 + (.88 * i / stamps) + .055 * noise(71 + i * 113)
            val life = passed(stamp)
            if (life !in .0..10.0) continue
            val fade = exp(-.19 * life) * (1 - ease((life - 6.0) / 4.0))
            val at = shot.core.lerp(end, stamp)
            val ring = body * (1.04 + life * (.61 + .21 * noise(i * 46)))
            val r = min(ring, max(2.0, camera.distanceTo(at) * .43))
            GlassOptics.grasp(26, at, x.scale(r / .78), y.scale(r / .78),
                life / 10, power, effects * fade)
        }
        // In the immediate wake, sparse droplets of light evaporate in
        // turbulence. The atmospheric shader carries the broad volume.
        frame.layer("mach", glow, ProceduralPriority.DETAIL) { c ->
            c.stroke(head, shot.core, body * .42, WHITE, heat, body * .056, .14 * heat)
            for (i in 0 until if (crowded) 38 else 94) {
                val seed = noise(19 + i * 29)
                val u = noise(i * 71 + 3)
                val life = passed(u)
                if (life !in .0..9.0) continue
                val a = TAU * noise(i * 37 + 8)
                val radial = x.scale(cos(a)).add(y.scale(sin(a)))
                val at = shot.core.lerp(end, u)
                    .add(radial.scale(body * (.36 + .46 * seed) * (1 + .12 * life)))
                val k = exp(-.24 * life) * (.35 + .65 * seed) * heat
                c.spark(at, body * (.011 + .028 * seed), WHITE, k)
                c.stroke(at, at.subtract(normal.scale(min(travel * u, body * (.34 + 1.6 * seed)))),
                    body * .026, 0xd7eaff, k, .0, .0)
            }
        }
    }

    private fun enclosure(flashAge: Double) {
        val u = (contact / Grasp.IMPLODE).coerceIn(.0, 1.0)
        val opening = 1 - (1 - ease(u / .38)).pow(2)
        val pull = ease((u - .46) / .46).pow(1.57)
        val enclosure = radius * (.07 + .97 * opening) * (1 - .974 * pull)
        if (effects > .0)
            GlassOptics.grasp(25, end, Vec3.ZERO, Vec3.ZERO, u, enclosure, effects)
        val flash = flashAge / 1.82
        if (flash < 1.0)
            GlassOptics.grasp(17, end, Vec3.ZERO, Vec3.ZERO, flash, power,
                effects * (1 - ease((flash - .28) / .72)))
        if (contact < 5.7) {
            val shock = ease(contact / 5.7)
            billboard(15, end, radius * (.2 + 1.55 * shock) / .80, contact, power,
                (1 - shock) * effects)
        }
        frame.layer("compression", glow, ProceduralPriority.OUTLINE) { c ->
            // The field sweeps up motes in depth, then spins them into a
            // common focal point. Hold the point before the main discharge.
            val (right, up) = basis(end)
            val point = radius * (.026 + .061 * (1 - pull)) * (.45 + .55 * opening)
            c.disc(end, right, up, point * 4.7, 0x87bfff, .54 * light, sides = 48)
            c.star(end, point, 0xc4e0ff, .93, 1.5 + 1.7 * pull)
            for (i in 0 until if (crowded) 132 else 290) {
                val seed = noise(i * 43 + 9)
                val a = TAU * noise(i * 71 + 5)
                val v = 2 * noise(i * 137 + 1) - 1
                val h = sqrt(max(.0, 1 - v * v))
                val dir = Vec3(cos(a) * h, v, sin(a) * h)
                val birth = .023 + .31 * noise(i * 73 + 4)
                val ignition = ease((u - birth) / .14)
                if (ignition <= .001) continue
                val pointPull = ease((u - .43 - .15 * seed) / (.48 - .11 * seed))
                val r = radius * (.24 + .73 * noise(i * 31)) * opening * (1 - .99 * pointPull)
                val flutter = radius * .013 * (1 - pointPull) * sin(contact * .17 + i * 3.76)
                val phase = .37 * u + (1.2 + seed) * pointPull
                val p = end.add(dir.yRot(phase.toFloat()).scale(r)).add(Y.scale(flutter))
                val shimmer = .55 + .45 * cos(contact * (1.1 + seed * .5) + i * 7.43).pow(6)
                val opacity = ignition * shimmer * (1 - .75 * pointPull) * light
                val size = max(.023, radius * (.0018 + .010 * seed * seed) * (1 - .70 * pointPull))
                if (seed > .72) {
                    // Composite diffraction after the shell. Refraction can
                    // otherwise split a subpixel star into isolated RGB dots.
                    val glint = ignition * (1 - pointPull) * light
                    val pulse = shimmer.pow(3)
                    val hot = seed > .915
                    val extent = size * (if (hot) 17.0 else 10.5) * (.74 + .62 * pulse)
                    billboard(33, p, extent, pulse, noise(i * 19 + 67),
                        glint * (.45 + .55 * pulse) * effects)
                    if (hot) c.star(p, size * 1.41, 0xd6ebff, glint * pulse, 1.54)
                }
                c.spark(p, size * 2.1, if (i % 9 == 0) 0xc6e6ff else WHITE, opacity * .19)
                c.spark(p, size, WHITE, opacity)
                if (pointPull > .02) {
                    val tail = dir.yRot((phase - .29 * pointPull).toFloat())
                    val q = end.add(tail.scale(r * (1 + .87 * pointPull))).add(Y.scale(flutter))
                    c.stroke(p, q, size * .63, WHITE, opacity * .91, .0, .0)
                }
            }
        }
        if (pull > .0)
            billboard(14, end, max(radius * .081, enclosure * .38), contact, 1.0, pull * light * effects)
    }
}
