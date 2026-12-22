package work.nekow.axiombreaker.grasp

import net.minecraft.client.Minecraft
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.axiombreaker.rift.noise
import work.nekow.particledrawing.api.procedural.*
import kotlin.math.*

/** A silent point opens into an oblique sheet of light. The front outruns
 * the radiating volume, leaving a weightless, slowly rising residue. */
internal class GraspNova(frame: ProceduralFrame, private val at: Vec3, private val power: Double,
                         private val radius: Double, private val age: Double, private val effects: Double,
                         private val light: Double, private val impact: Boolean) : GraspBrush(frame, at) {
    private val surge = 1 - exp(-.49 * age)
    private val focus = at.add(.0, radius * (.08 + .21 * surge), .0)
    // Recover exposure faster when the observer is standing inside the
    // volume. The pressure front and excavation still travel at full scale.
    private val recovery = (1 - ease((camera.distanceTo(at) / radius - .59) / 1.18)) * ease((age - 2) / 6)
    private val normal = Vec3(-.28, 1.0, .16).normalize()
    private val axis = normal.cross(Z).normalize()
    private val across = normal.cross(axis)

    fun draw(flashAge: Double) {
        if (flashAge < 3.3)
            GlassOptics.grasp(30, at, Vec3.ZERO, Vec3.ZERO, flashAge / 3.3, power,
                effects * (1 - ease((flashAge - .56) / 2.74)))
        if (age < 49.0)
            GlassOptics.grasp(19, at, Vec3.ZERO, Vec3.ZERO, age, power,
                effects * (.50 + .50 * light) * (1 - ease((age - 29) / 20)) * (1 - .54 * recovery))
        if (age < 24.0)
            GlassOptics.grasp(36, focus, Vec3.ZERO, Vec3.ZERO, age, radius,
                effects * (1 - ease((age - 7.0) / 17)))
        if (age < 48.0)
            GlassOptics.grasp(16, focus, Vec3.ZERO, Vec3.ZERO, age, radius,
                effects * (.62 + .38 * light) * (1 - ease((age - 18) / 30)) * (1 - .41 * recovery))
        if (impact && age in 1.0..39.0) {
            val mist = ease((age - 1) / 4) * (1 - ease((age - 8) / 31))
            GlassOptics.grasp(31, at, Vec3.ZERO, Vec3.ZERO, age, radius, effects * mist * .62)
        }
        if (age < 24) {
            if (effects > .0) streamers()
            if (light == 1.0) GlassOptics.grasp(37, focus, Vec3.ZERO, Vec3.ZERO, age, radius,
                effects * (1 - ease((age - 3) / 21)) * (1 - .56 * recovery))
            frame.layer("radiance", glow, ProceduralPriority.OUTLINE) { radiance(it) }
        }
        if (age < 90) frame.layer("starlight", glow, ProceduralPriority.DETAIL) { starlight(it) }
    }

    // A small number of long, torn caustics can resolve much finer detail
    // than a volume step. Each is anchored to the same world-space front.
    private fun streamers() {
        val viewer = camera.subtract(focus).normalize()
        for (i in 0 until if (crowded) 7 else 14) {
            val id = 2491 + i * 149
            val seed = noise(id)
            val u = age - 2.7 * noise(id + 1)
            if (u <= .0) continue
            val a = 2.399963 * i + .37
            val rise = if (i % 4 == 0) .81 + .53 * seed else .04 + .33 * (seed - .45)
            val d = axis.scale(cos(a)).add(across.scale(sin(a))).add(normal.scale(rise)).normalize()
            val edge = 1 - ease((abs(viewer.dot(d)) - .55) / .32)
            val k = ease(u / 2.4) * (1 - ease((u - 4) / (10 + 6 * seed))) * edge
            if (k < .008) continue
            val reach = radius * (1.77 + 1.31 * noise(id + 3)) * (1 - exp(-.38 * u))
            val half = d.scale(reach * .5)
            val width = d.cross(viewer).normalize().scale(reach * (.094 + .083 * seed))
            GlassOptics.grasp(18, focus.add(half), half, width, u, seed, effects * k * (.56 + .44 * light))
        }
    }

    private fun radiance(c: ProceduralCanvas) {
        val (right, up) = basis(focus)
        val hot = (1 - ease((age - 3) / 14)) * light * (1 - .69 * recovery)
        val r = radius * (.12 + .88 * surge) * (1 - .40 * recovery)
        c.disc(focus, right, up, r * 1.62, 0x70b6ff, .46 * hot, sides = 64)
        c.disc(focus, right, up, r * .85, 0xd3edff, .90 * hot, sides = 64)
        c.disc(focus, right, up, r * .44, WHITE, hot, sides = 48)
        // Fan out along the same oblique plane as the shader. Real world
        // positions maintain parallax and a luminous fallback with effects off.
        val toEye = camera.subtract(focus).normalize()
        // PD draws an unfiltered ribbon. Below 1.4 pixels, reduce its
        // opacity instead of letting the tip break up into flashing dots.
        val mc = Minecraft.getInstance()
        val minAngle = 2.8 * tan(Math.toRadians(mc.options.fov().get() * .5)) /
            max(1, mc.gameRenderer.mainRenderTarget().height)
        for (i in 0 until if (crowded) 34 else 74) {
            val id = i * 57 + 231
            val seed = noise(id)
            val u = age - 4.6 * noise(id + 1).pow(2)
            if (u <= .0) continue
            val b = TAU * noise(id + 2)
            val d = axis.scale(cos(b)).add(across.scale(sin(b)))
            val tangent = normal.cross(d)
            val side = (noise(id + 3) - .47) * (.17 + .49 * seed)
            val distance = radius * (.85 + 1.28 * seed)
            val length = distance * (1 - exp(-u * .38))
            val facing = abs(d.dot(toEye))
            val k = (1 - ease((u - 1) / (7 + 9 * seed))) * light * (1 - ease((facing - .67) / .30))
            if (k < .005) continue
            val size = max(radius * (.0025 + .011 * noise(id + 5)), camera.distanceTo(focus) * .0016)
            fun point(f: Double) = focus.add(d.scale(length * f))
                .add(normal.scale(length * f * (side + .083 * f)))
                .add(tangent.scale(length * f * f * (.074 + .13 * noise(id + 7))))
            val back = .06 + .94 * ease(u / 19)
            var p = point(back)
            var width = .90 * size
            var floor = minAngle * p.distanceTo(camera)
            val color = if (i % 8 == 0) PEARL else WHITE
            for (j in 1..6) {
                val next = point(back + (1 - back) * j / 6)
                val endWidth = size * (.90 - j * .128)
                val endFloor = minAngle * next.distanceTo(camera)
                val w = max(width, floor)
                val v = max(endWidth, endFloor)
                val halo = max(4.3 * width, floor)
                val rim = max(4.3 * endWidth, endFloor)
                c.stroke(p, next, halo, 0x639fff, .80 * k * width / halo, rim, .80 * k * endWidth / rim)
                c.stroke(p, next, w, color, .70 * k * width / w, v, .70 * k * endWidth / v)
                p = next
                width = endWidth
                floor = endFloor
            }
            c.spark(p, min(size, p.distanceTo(camera) * .0035), WHITE, k)
        }
    }

    private fun starlight(c: ProceduralCanvas) {
        for (i in 0 until if (crowded) 240 else 680) {
            val id = i * 433 + 701
            val seed = noise(id)
            val u = age - 1.0 - 19 * noise(id + 1).pow(3)
            val life = 21.0 + 48 * noise(id + 7)
            if (u !in .0..life) continue
            val a = i * 2.399963 + .46 * noise(id + 2)
            val dir = Vec3(cos(a),.0,sin(a))
            val tangent = dir.cross(Y)
            val lift = (.007 + .02 * seed) * (if (impact || i % 3 != 0) 1.0 else -1.0)
            val reach = .37 + 1.49 * noise(id + 3)
            val speed = .091 + .22 * noise(id + 6)
            fun point(tick: Double): Vec3 {
                val d = reach * (1 - exp(-speed * tick))
                val h = tick * lift + d * (.02 + .83 * seed.pow(3))
                val bend = .044 * d * sin(tick * .13 + i)
                return at.add(dir.scale(radius * d)).add(.0,radius * h,.0).add(tangent.scale(radius * bend))
            }
            val p = point(u)
            val tail = point(max(.0, u - (.17 + .69 * seed)))
            val flicker = .74 + .26 * sin(3.73 * i + u * .24)
            val intensity = (1 - ease((u / life - .27) / .73)) * flicker
            val w = min(radius * (.0016 + .0049 * noise(id + 5).pow(3)), p.distanceTo(camera) * .0035)
            val tint = if (i % 10 == 0) PEARL else 0xc2e4ff
            c.stroke(p, tail, w * 1.3, tint, intensity, .0, .0)
            c.spark(p, w * 1.27, tint, intensity)
            if (i % 19 == 0 && age > 6) {
                val pulse = flicker.pow(7)
                billboard(33, p, w * 24, pulse, noise(id + 11),
                    effects * intensity * (.27 + .67 * pulse) * ease((age - 6) / 8))
            }
        }
    }
}
