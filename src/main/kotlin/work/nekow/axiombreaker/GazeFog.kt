package work.nekow.axiombreaker

import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** Clouds between the observer and the ceiling, a bank around the arena
 * and separate low streamers among the feet. All three occupy world space.
 * Only the density in the foreground changes with the observer. */
internal class GazeFog(
    private val m: GazeMotion, private val floor: SealFloor, private val view: Vec3,
    private val lean: Boolean, private val full: Boolean
) {
    private val t = m.age
    private val density = m.veil * (if (full) 1.0 else if (lean) .52 else .76)
    private val warmth = .31 * m.pressure + .28 * m.strain
    private val silt = blend(0x5b9d98, 0xc48b58, warmth)
    private val saltLight = blend(0x90cec0, 0xf4cf8d, warmth)
    private val distance = view.horizontalDistance().coerceAtLeast(.1)
    private val vx = view.x / distance
    private val vz = view.z / distance

    fun sky(c: ProceduralCanvas) {
        ceiling(c, false)
        if (!lean) ceiling(c, true)
    }

    fun shore(c: ProceduralCanvas) {
        bank(c, false)
        if (full) bank(c, true)
        wisps(c)
        if (!lean) shallows(c)
    }

    // A slow heavy shelf cuts across the cornea. A much closer frayed
    // edge moves the other way, revealing the scale of the hidden volume.
    private fun ceiling(c: ProceduralCanvas, near: Boolean) {
        val sweep = if (near) 8.6 - t * .028 else t * .016
        val width = if (near) 47.0 else 72.0
        val altitude = (if (near) 8.9 else 14.0) + m.mark.y - 2.3 * m.pressure
        val reach = if (near) 5.3 else 10.5
        val z = if (near) 1.0 else 6.6
        val nx = if (full) 61 else if (lean) 21 else 34
        val opacity = density * (.52 + .18 * m.groundFocus + .21 * m.shutter) *
            (1 - .56 * m.hush) * (if (near) .62 else .87)
        c.surface(nx, if (lean) 4 else 7, { u, v ->
            val a = (u - .5) * 2
            val x = a * width
            val p = x * .15 + sweep
            val crest = 1.15 * sin(p) + .64 * sin(2.9 * p + v * 1.8) + .35 * sin(.93 * x - .029 * t)
            val h = altitude + crest + (v * 2 - 1) * reach * (.87 + .16 * cos(1.6 * p))
            Vec3(x, h + a * a * 3, z - 8 * a * a + 1.9 * sin(1.6 * p + v * 3))
        }, { u, v ->
            val x = (u * 2 - 1) * width
            val p = .15 * x + sweep
            val curl = .54 + .21 * sin(p + 2 * v) + .16 * sin(3.6 * p + 7 * v) + .11 * cos(4.5 * p - 8 * v)
            val fold = sin(v * PI).coerceAtLeast(.0).pow(if (near) 2.0 else 1.1)
            val edge = ease(min(u, 1 - u) * 7)
            val rgb = blend(0x071017, 0x507275, (.85 - v) * curl + .08 * m.shock)
            ink(rgb, edge * fold * opacity * (.46 + .7 * curl))
        })
    }

    // Fade only the portion between the viewer and the centre of the
    // marsh. From inside the ring, the far shore is still lost in fog.
    private fun clearSight(x: Double, z: Double): Double {
        val toward = x * vx + z * vz
        val across = abs(x * vz - z * vx)
        val front = ease((toward + 1) / 4) * (1 - ease((across - 2) / 10))
        return (1 - .96 * front) * ease(hypot(x - view.x, z - view.z) / 6)
    }

    private fun bank(c: ProceduralCanvas, inner: Boolean) {
        val phase = if (inner) t * -.026 else t * .013
        val r = (if (inner) 14.6 else 24.0) - 3.8 * m.pressure + 1.4 * m.shock
        val n = if (full) 80 else if (lean) 30 else 50
        val strength = density * (if (inner) .43 else .74) * (1 - .35 * m.hush)
        val h = if (inner) 3.4 else 9.0
        // Calculate a column once; adjacent quads share the same drifting crest.
        var previous = emptyArray<Vec3>()
        var tint = IntArray(0)
        for (i in 0..n) {
            val a = 2 * PI * i / n
            val curl = .5 + .24 * cos(5 * a + phase) + .18 * sin(9 * a - phase * 1.7) +
                .09 * sin(19 * a + phase * 3)
            val radius = r + 2 * sin(4 * a + phase) + 1.2 * curl
            val x = radius * cos(a)
            val z = radius * sin(a)
            val height = h * (.51 + .92 * curl) * (1 - .29 * m.strain)
            // Where a sightline grazes a bank, blend its silhouette back
            // into the sky instead of revealing the end of a solid cylinder.
            val grazing = abs((view.x - x) * cos(a) + (view.z - z) * sin(a)) /
                hypot(view.x - x, view.z - z).coerceAtLeast(.01)
            val air = clearSight(x, z) * strength * ease((grazing - .08) / .61)
            // Let the last transparent row lie just on the water. A plane
            // cutting through opaque ground leaves an obvious hard seam.
            val base = floor.heightAt(x, z) + .055
            val points = Array(6) { j ->
                val v = j * .2
                val d = 1 + .035 * sin(4 * v + a * 5 - phase) - .096 * (1 - v).pow(4)
                Vec3(x * d, base + height * v * (.34 + .66 * v), z * d)
            }
            val colors = IntArray(6) { j ->
                val v = j * .2
                val glow = .46 + .32 * curl + .12 * sin(13 * a - phase * 3 + j)
                val hue = blend(0x10202a, silt, glow * (1 - .76 * v))
                ink(hue, if (j == 0) .0 else air * (.72 + .26 * curl) * (1 - ease((v - .19) / .81)))
            }
            if (i > 0) for (j in 1..5) {
                c.quad(previous[j - 1], points[j - 1], points[j], previous[j],
                    tint[j - 1], colors[j - 1], colors[j], tint[j])
            }
            previous = points
            tint = colors
        }
    }

    // Fingers of fog blow in from the banks and shear along the water.
    // Their free ends fray before they reach the line of struggling bodies.
    private fun shallows(c: ProceduralCanvas) {
        for (side in -1..1 step 2) for (j in 0..2) {
            val z = -4.4 - j * 8.6 + 1.2 * cos(t * .039 + j)
            val phase = .055 * t + side * 2.31 + j * 1.77
            val center = 10.6 + j * 1.4 - m.pressure * 2.5 + 1.4 * sin(phase)
            val reach = center - .82 - .51 * cos(phase * 1.36)
            val depth = (.55 + .26 * m.groundFocus) * density
            c.surface(if (full) 13 else 8, if (full) 6 else 4, { u, v ->
                val p = 2 * u - 1
                val x = side * (center + reach * p)
                val curl = 1.1 * sin(6 * u + phase) + .72 * cos(14 * u - phase)
                val zz = z + curl + 2 * v + .29 * x * side - 1.7 * (1 - v).pow(4)
                val h = (1.16 + .27 * sin(phase * .86) + .41 * curl) * (.51 + .81 * u)
                val y = .055 + v * (.5 + .69 * v) * (h + .25 * sin(11 * u - phase * 1.4)).coerceAtLeast(.29)
                Vec3(x, floor.heightAt(x, zz) + y, zz)
            }, { u, v ->
                val x = side * (center + reach * (2 * u - 1))
                val light = .53 + .29 * cos(9 * u + 3 * v + phase) + .17 * sin(19 * u - phase)
                val fade = ease(hypot(view.x - x, view.z - z) / 5) * ease((abs(x * vz - z * vx) - .4) / 3.3)
                val edge = sin(PI * u) * sin(PI * v)
                ink(blend(0x1c343e, silt, light), fade * depth * edge * (.4 + .54 * light))
            })
        }
    }

    private fun wisps(c: ProceduralCanvas) {
        val count = if (full) 26 else if (lean) 7 else 10
        repeat(count) { i ->
            val seed = salt(197 * i + 18)
            val q = i * 2.39996 + t * (.003 + seed * .006)
            val r = (4.3 + 23 * salt(i + 272)) * (1 - .21 * m.pressure)
            val x = r * cos(q)
            val z = r * sin(q)
            val air = density * (.34 + .34 * seed) * clearSight(x, z)
            if (air < .012) return@repeat
            val drift = 10 * seed + .041 * t
            val h = (.86 + 1.45 * seed) * (1 - .28 * m.strain)
            val reach = 4.9 + 6 * salt(i * 7 + 56)
            c.surface(if (full) 8 else 5, 4, { u, v ->
                val f = u * 2 - 1
                val swirl = .55 * sin(f * 3 + drift) + (v - .5) * 1.35
                val px = x - f * reach * sin(q) + swirl * cos(q)
                val pz = z + f * reach * cos(q) + swirl * sin(q)
                val y = .055 + v * h * (.59 + .42 * v + .27 * sin(f * 4.4 + drift) + .13 * cos(f * 9 - drift))
                Vec3(px, floor.heightAt(px, pz) + y, pz)
            }, { u, v ->
                val light = .5 + .28 * cos(9 * u + drift) + .19 * sin(17 * u - drift + v)
                val edge = sin(PI * u) * sin(PI * v)
                ink(blend(0x28434b, saltLight, light * .8), edge * edge * air)
            })
        }
    }
}
