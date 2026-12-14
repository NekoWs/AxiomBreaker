package work.nekow.axiombreaker.starfire

import work.nekow.axiombreaker.*
import work.nekow.axiombreaker.StormTiming as T
import work.nekow.particledrawing.api.procedural.*
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

internal val heart = Vec3(.0, T.CORE_Y, .0)
internal const val TAU = 2 * PI
internal fun polar(r: Double, a: Double, y: Double) = Vec3(r * cos(a), y, r * sin(a))
internal fun unit(x: Double) = x - floor(x)
internal fun seed(i: Int) = salt(i * 379 + 1871)
internal fun peak(x: Double) = 1 - ease(abs(x))

// Different air masses have their own spectral lines. Keep each parcel's colour
// as it turns the corner instead of cycling the hue of the entire screen.
private val spectrum = intArrayOf(0xff6319, 0xffcf41, 0xfff5b8, 0x40fbea, 0x229aff, 0x7360ff, 0xff54bb, 0xff3830)
internal fun pigment(x: Double): Int {
    val h = unit(x) * spectrum.size
    val i = h.toInt()
    return blend(spectrum[i], spectrum[(i + 1) % spectrum.size], h - i)
}

internal class StormLight(val t: Double) {
    fun phase(a: Int, b: Int) = ease((t - a) / (b - a))
    fun beat(at: Int, width: Double) = peak((t - at) / width)
    private val storm = phase(28, 163)
    val impact = beat(T.FIRST, 5.0) + beat(T.SECOND, 5.0) + beat(T.THIRD, 5.0)
    val intake = phase(T.INHALE, T.STILL)
    val furnace = phase(T.CORE, 252) * (1 - phase(264, T.STILL))
    val black = phase(267, 271) * (1 - phase(273, 275))
    val flash = phase(T.NOVA - 1, T.NOVA + 1) * (1 - phase(T.NOVA + 2, 285))
    val echo = beat(T.ECHO + 1, 6.0)
    val vacuum = phase(280, 292) * (1 - phase(T.RETURN, T.ECHO))
    val eclipse = (.4 * phase(0, 40) + .6 * phase(40, 112)) * (1 - phase(T.ECHO + 5, T.END - 2))
    val heat = (phase(14, 92) * (.42 + .12 * sin(t * .19) + .21 * storm) + .38 * furnace) *
        (1 - phase(259, T.STILL))
    val flare = (.24 * impact + flash + .56 * echo).coerceIn(.0, 1.0)
}

/** Immutable per-view state. Particle and mesh positions are analytic functions
 * of the shared cast clock, including for viewers entering halfway through. */
internal class Wind(val light: StormLight, val eye: Vec3, count: Int, val floor: SealFloor) {
    val t = light.t
    val density = when (count) {
        1 -> 1.0
        2 -> .47
        3 -> .29
        else -> .82 / count
    }
    val size = 1 / density.pow(.23)
    fun samples(n: Int) = (n * density).toInt()
    val full = count == 1
    val lean = count >= 3
    val fire = light.phase(16, 73)
    val rage = light.phase(71, 188)
    val spin = .068 * t + .00024 * t * t + .18 * sin(.14 * t) + .8 * light.intake
    val height = 4 + 33 * light.phase(22, 111) + 6 * rage
    val cone = 1 - light.intake
    val cloud = light.phase(76, 144) * (1 - light.phase(T.INHALE, 258))
    val gust = (.56 + .44 * sin(t * .11 + sin(.19 * t))) * rage + .7 * light.impact
    val axis = heart.subtract(eye).normalize()
    val right = Vec3(-axis.z, .0, axis.x).let { if (it.lengthSqr() < .0001) Vec3(1.0, .0, .0) else it.normalize() }
    val up = axis.cross(right).normalize()

    // The centre line bends in waves rising at different speeds. Pin the foot
    // to the target and straighten only where the hot core is coalescing.
    fun spine(u: Double): Vec3 {
        val p = 9 * u - .091 * t
        val k = (1.2 + 2.35 * rage + .9 * gust) * ease(u * 6) * (1 - .86 * light.furnace * peak((u - .22) * 4))
        return Vec3(k * (sin(p) + .41 * sin(1.79 * p - .062 * t) + .13 * sin(37 * u - .51 * t)),
            .23 + height * u, k * (.68 * cos(.79 * p) + .42 * cos(2.2 * p + .071 * t)))
    }

    fun radius(u: Double): Double {
        val funnel = 1.6 + 4.1 * u + 10.5 * u * u * u + 5 * peak(u * 6.8)
        val billow = sin(14 * u - .24 * t) + .43 * sin(35 * u - .31 * t + cos(.15 * t))
        return (.38 + .62 * fire) * funnel * (1 + (.09 + .08 * rage) * billow + .08 * gust)
    }

    fun swallow(p: Vec3, delay: Double = .0): Vec3 {
        if (t < T.INHALE) return p
        val f = ease((t - T.INHALE - delay) / (T.STILL - T.INHALE - delay))
        val r = 1 - f
        val twist = f * (1.6 + .024 * p.y)
        val x = cos(twist) * r
        val z = sin(twist) * r
        return Vec3(p.x * x - p.z * z, T.CORE_Y + (p.y - T.CORE_Y) * r, p.z * x + p.x * z)
    }

    fun visibility(p: Vec3): Double = ease((eye.distanceToSqr(p) - 3.0) / 60.0)
    fun surface(x: Double, z: Double) = floor.heightAt(x, z) * (1 - ease((x * x + z * z - 324) / 210))

    // Soft, view-facing falloff. No shaders, postprocessing or camera overlay.
    fun halo(c: ProceduralCanvas, p: Vec3, w: Double, h: Double, rgb: Int, strength: Double, steps: Int = 24) {
        if (strength < .004 || w < .01 || h < .01) return
        val center = ink(rgb, strength)
        var last = p.add(right.scale(w))
        for (j in 1..steps) {
            val a = TAU * j / steps
            val next = p.add(right.scale(w * cos(a))).add(up.scale(h * sin(a)))
            c.triangle(p, last, next, center, rgb, rgb)
            last = next
        }
    }
}

internal class StormScene(level: net.minecraft.client.multiplayer.ClientLevel, origin: Manifestation, private val floor: SealFloor) {
    private val ground = Upheaval(level, origin, floor)

    fun draw(stage: ProceduralFrame) {
        val m = Wind(StormLight(stage.age), stage.cameraLocal, ClientProceduralScenes.activeCount("axiombreaker").coerceAtLeast(1), floor)
        if (m.t < T.STILL) {
            val vortex = Firestorm(m)
            val sky = StormFront(m)
            stage.layer("upheaval", solid) { ground.rocks(it, m) }
            stage.layer("funnel", mist, vortex::fire)
            stage.layer("debris", solid, sky::debris)
            if (m.cloud > .0) stage.layer("scales", mist, ProceduralPriority.OUTLINE, sky::clouds)
            stage.layer("arc", glow, ProceduralPriority.OUTLINE, sky::lightning)
            stage.layer("cinders", glow, ProceduralPriority.DETAIL) {
                ground.sand(it, m)
                vortex.air(it)
            }
        }
        if (m.t >= T.CORE) {
            val nova = Supernova(m)
            stage.layer("star", solid, nova::star)
            stage.layer("pressure", mist, nova::pressure)
            stage.layer("radiance", glow, nova::light)
            if (m.t >= T.NOVA) stage.layer("ejecta", glow, ProceduralPriority.DETAIL, nova::ejecta)
        }
    }

    private companion object {
        val solid = ProceduralStyle()
        val mist = ProceduralStyle(pass = ProceduralPass.ALPHA)
        val glow = ProceduralStyle(pass = ProceduralPass.ADDITIVE)
    }
}
