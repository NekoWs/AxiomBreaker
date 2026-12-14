package work.nekow.axiombreaker

import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** A shallow tide spreading from the seal. Only specular reflections depend
 * on the observer. The eye and all the attacks live in the target's frame. */
internal class Undertide(
    private val m: GazeMotion, private val eye: AbyssEye, private val ground: SealFloor,
    private val view: Vec3, private val full: Boolean
) {
    private val t = m.age * .73
    private val radius = 48 * (1 - (1 - m.phase(32, 148)).pow(2)) * (1 - m.phase(GazeTiming.RELEASE, 378))
    private val water = .048
    private val h = view.y - water
    private val flash = m.drain * .48 + .34 * m.wide * (1 - m.extinguish)
    private val strength = m.veil * ease(h / .76)
    private val tide = blend(0x348185, 0xd07a36, .84 * m.pressure + m.discover)

    fun surface(c: ProceduralCanvas) {
        if (radius < .25 || strength <= .0) return
        val n = if (full) 57 else 32
        c.surface(n, if (full) 9 else 5, { u, v ->
            val a = u * 2 * PI
            val r = radius * v
            val x = r * cos(a)
            val z = r * sin(a)
            Vec3(x, water + ground.heightAt(x, z) * (1 - ease((r - 15) / 5)), z)
        }, { u, v ->
            val a = 2 * PI * u
            val k = .52 + .21 * sin(27 * a + 2 * v) + .24 * cos(17 * a - t * .046 + v * 4)
            val undertow = m.phase(118, GazeTiming.GRIP)
            val swirl = 7 * a + 25 * v + t * .23 + 1.1 * cos(4 * a + 12 * v)
            val ring = (.5 + .5 * cos(26 * v - t * .37)).pow(3) * (1 - undertow) +
                undertow * (.5 + .5 * sin(swirl)).pow(3) * 1.55
            val light = .02 + k * (.04 + .095 * ring + .19 * flash) + .26 * v.pow(9)
            val edge = v + (.077 * sin(9 * a + 3 * v + t * .04) + .05 * cos(15 * a - t * .08)) * v
            ink(blend(0x01050a, tide, light), strength * .88 * (1 - ease((edge - .70) / .30)))
        })
    }

    // Intersect the ray to a virtual point below the water with the surface.
    // Modulate in world space so the ripples do not turn with the viewer.
    private fun mirror(p: Vec3): Vec3 {
        val k = h / (h + max(.1, p.y - water))
        val x = view.x + (p.x - view.x) * k
        val z = view.z + (p.z - view.z) * k
        val ripple = .038 * sin(4 * x + 14 * z - .17 * t) + .021 * sin(29 * z + .29 * t)
        return Vec3(x + ripple * 1.4, water + .016, z + .33 * ripple)
    }

    private fun extent(q: Vec3) = strength * ease((radius - q.horizontalDistance()) / 6)

    fun light(c: ProceduralCanvas) {
        if (strength <= .0 || radius < .25 || view.horizontalDistance() > 83) return
        val visage = min(m.opening, 1.0)
        if (visage > .17 && full) {
            c.surface(62, 5, { u, v ->
                mirror(eye.reflection(2 * PI * u, v))
            }, { u, v ->
                val a = u * 2 * PI
                val k = .49 + .28 * sin(23 * a + 6 * v + .13 * t) + .22 * sin(14 * a - v * 5)
                val q = mirror(eye.reflection(a, v))
                val hue = blend(0xd69864, 0x387977, v)
                ink(hue, extent(q) * visage * k * (.30 + .23 * flash) * (1 - v) * (1 - .54 * m.groundFocus))
            })
        }
        // Broken lateral glints reflect the strong verticals in the sky.
        val n = if (full) 278 else 71
        val right = Vec3(-view.z, .0, view.x).normalize()
        val glimmer = .13 + .24 * visage + .33 * m.discover + .24 * flash
        val source = m.pupil
        val bright = blend(tide, 0xffe6a7, .27 + .58 * flash + .31 * m.shock)
        repeat(n) { i ->
            val k = salt(3 * i + 871)
            val wide = i % 4 == 0
            val y = (.12 + 27 * k * k)
            val offset = (salt(i + 431) - .5) * (if (wide) 34.0 else 5 + .7 * y)
            val p = mirror(Vec3(source.x + offset, y, source.z + 5 * salt(i)))
            val weight = extent(p) * glimmer * (.5 + .5 * sin(13 * p.z + i + .21 * t)).pow(2)
            if (weight < .01) return@repeat
            val length = .065 + .39 * salt(i + 172) * (1.3 - k)
            val width = (.008 + .027 * salt(i + 16)) * (2 - k)
            val shade = ink(if (wide) tide else bright, weight * (if (wide) .21 else .52))
            c.line(p.add(right.scale(-length)), p, .0, 0, width, shade)
            c.line(p, p.add(right.scale(length)), width, shade, .0, 0)
        }
    }
}
