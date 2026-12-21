package work.nekow.axiombreaker.grasp

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.axiombreaker.rift.noise
import work.nekow.particledrawing.api.procedural.*
import kotlin.math.*

/** Dust, ejecta and radiance share an origin but propagate at different
 * speeds. Only the incandescent interior follows the excavation radius. */
internal class GraspNova(frame: ProceduralFrame, private val at: Vec3, private val power: Double,
                         private val radius: Double, private val age: Double, private val effects: Double,
                         private val light: Double, private val impact: Boolean) : GraspBrush(frame, at) {
    fun draw(flash: Boolean) {
        if (age < 3.8 && flash)
            GlassOptics.grasp(30, at, Vec3.ZERO, Vec3.ZERO, age / 3.8, power,
                effects * (1 - ease((age - .92) / 2.88)))
        if (age < 49.0)
            GlassOptics.grasp(19, at, Vec3.ZERO, Vec3.ZERO, age, power,
                effects * (.50 + .50 * light) * (1 - ease((age - 29) / 20)))
        if (age < 57.0)
            GlassOptics.grasp(16, at, Vec3.ZERO, Vec3.ZERO, age, radius,
                effects * (.64 + .36 * light) * (1 - ease((age - 30) / 26)))
        if (impact && age in 1.0..52.0) {
            val dust = ease((age - 1) / 4) * (1 - ease((age - 10) / 42))
            GlassOptics.grasp(31, at, Vec3.ZERO, Vec3.ZERO, age, radius, effects * dust)
        }
        // Keep a luminous fallback when refraction or screen effects are off.
        if (age < 19) frame.layer("radiance", glow, ProceduralPriority.OUTLINE) { radiance(it) }
        if (age < 94) {
            if (impact) frame.layer("cinders", alpha, ProceduralPriority.DETAIL) { cinders(it) }
            frame.layer("ejecta", glow, ProceduralPriority.DETAIL) { ejecta(it) }
        }
    }

    private fun radiance(c: ProceduralCanvas) {
        val expansion = 1.0 - exp(-.65 * age)
        val center = at.add(.0, radius * (.19 + .45 * expansion), .0)
        val (right, up) = basis(center)
        val hot = 1.0 - ease((age - 1.2) / 10.4)
        val r = radius * (.22 + .89 * expansion)
        c.disc(center, right, up, r * 1.84, 0xffbe73, .40 * hot * light, .0, 60)
        c.disc(center, right, up, r, PEARL, .88 * hot * light, .0, 54)
        c.disc(center, right, up, r * .55, WHITE, hot * light, .0, 48)
    }

    // A handful of cooler clumps give the faster incandescent spray a
    // scale reference. Break them into fans of grit with ballistic arcs.
    private fun cinders(c: ProceduralCanvas) {
        for (i in 0 until if (crowded) 9 else 17) {
            val id = i * 433 + 701
            val time = (age - 1.1 - 4.7 * noise(id)) * .05
            if (time <= .0) continue
            val angle = i * 2.399963 + .46 * noise(id + 2)
            val arc = .16 + 1.37 * noise(id + 3)
            val speed = .94 + 1.48 * noise(id + 4)
            for (j in 0..11) {
                val key = id + 23 * j
                val s = time - .13 * noise(key + 5)
                if (s <= .0) continue
                val theta = angle + .37 * (noise(key + 6) - .5)
                val velocity = Vec3(speed * cos(theta), arc + .55 * (noise(key + 7) - .5), speed * sin(theta))
                    .scale(radius * (.70 + .55 * noise(key + 8)))
                val drag = 1.67 + 2.44 * noise(key + 9)
                val u = exp(-s * drag)
                val atHeight = radius * .12 - 4.9 * s * s
                val head = at.add(velocity.scale(1.0 - u)).add(.0, atHeight, .0)
                val width = radius * (.0037 + .014 * noise(key + 10).pow(4))
                val tail = head.subtract(velocity.scale(.008 * drag * u)).add(.0, .0784 * s, .0)
                val depth = camera.distanceTo(head)
                val fade = ease(s * 8) * ease(depth / 13) * (1 - ease(s / (1.3 + 2.1 * noise(key + 11))))
                c.stroke(head, tail, width, 0x251a18, .85 * fade, width * .51, fade * .38)
            }
        }
    }

    /** Unsteady jets of ejecta share a launch vector with their fine sparks.
     * Drag slows the hot fragments quickly. Gravity takes over as they cool. */
    private fun ejecta(c: ProceduralCanvas) {
        val count = if (crowded) 15 else 28
        val toEye = camera.subtract(at).normalize()
        for (i in 0 until count) {
            val id = i * 47 + 107
            val seed = noise(id)
            val seconds = (age - .73 - 4.6 * noise(id+3)) * .05
            if (seconds < .0) continue
            val angle = i * 2.399963 + .39 * noise(id+4)
            val dir = Vec3(cos(angle), .0, sin(angle))
            val lateral = dir.cross(Y)
            val distance = radius * (.74 + 2.24 * noise(id+5))
            val rise = radius * (.19 + 1.91 * seed * seed) * (if (impact || i % 3 != 0) 1.0 else -.87)
            val velocity = dir.scale(distance).add(.0, rise, .0)
            val facing = velocity.normalize().dot(toEye)
            val clear = 1 - ease((abs(facing) - .55) / .38)
            val birth = at.add(dir.scale(.17 * radius)).add(.0, .11 * radius, .0)
            if (effects > .0 && seconds < 2.2 && clear > .01) {
                val u = seconds / (1.29 + .91 * noise(id+21))
                val fade = ease(u / .19) * (1 - ease((u - .28) / .72))
                val length = (1 - exp(-4.4 * seconds)) * (.79+.09*seed)
                val end = birth.add(velocity.scale(length)).add(.0, seconds * .13 * radius, .0)
                val from = birth.add(velocity.scale(.16 * length)).add(.0, seconds * .19 * radius, .0)
                val half = end.subtract(from).scale(.5)
                val normal = half.cross(camera.subtract(from)).normalize()
                val width = radius * (.093 + .32 * u) * (.69 + .88 * noise(id+6))
                // Rear plumes only emerge from behind the incandescent gas.
                // Avoid a foreshortened dark patch across the centre of the star.
                GlassOptics.grasp(18, from.add(half), half, normal.scale(width), u, seed,
                    effects * fade * clear * (.51 + .39 * noise(id+7)), behindFire = facing < .27)
            }
            for (j in 0 until if (crowded) 13 else 24) {
                val key = 113 * id + j * 61
                val elapsed = seconds - .39 * noise(key + 17)
                val life = .53 + 3.46 * noise(key)
                if (elapsed !in .0..life) continue
                val ratio = elapsed / life
                val scatter = .019 + .27 * noise(key + 2).pow(3)
                val spray = velocity.scale(.59+ .60 * noise(key+1))
                    .add(lateral.scale(radius * scatter * (noise(key+3) - .5) * 2.0))
                    .add(.0, radius * scatter * (noise(key+4) - .5) * 2.0, .0)
                val drag = 2.1 + 2.86 * noise(key+7)
                fun point(s: Double) = birth.add(spray.scale(1.0 - exp(-s * drag)))
                    .add(.0, -4.9*s*s, .0)
                val tip = point(elapsed)
                val tail = point(max(.0, elapsed - (.009 + .021*noise(key+8))))
                val gain = (1 - ease((ratio - .26) / .74)) * (.36+.64*noise(key+5))
                val heat = if (ratio < .13) 0xffb755 else if (ratio < .53) 0xff7328 else 0xf44314
                val width = radius * (.0022 + .0041*noise(key+6).pow(3))
                c.stroke(tip, tail, width*2.5, heat, gain*.35, width*.42, .0)
                c.stroke(tip, tail, width, if (ratio < .22) PEARL else heat, gain*.81, width*.34, .0)
                c.spark(tip, width*(1.09+1.4*noise(key+10)), heat, gain)
            }
        }
    }
}
