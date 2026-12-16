package work.nekow.axiombreaker

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.glass.SolarEclipse as GlassEclipse
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal interface EclipseLight {
    fun glow(a: Vec3, b: Vec3, c: Vec3, d: Vec3, tint: Int, from: Double, to: Double = .0)
}

internal interface EclipsePasses {
    val opacity: Double get() = 1.0
    fun render(mesh: SpellMesh)
    fun shadow(mesh: SpellMesh)
    fun rim(mesh: SpellMesh)
    fun light(mesh: EclipseLight)
}

internal val Rite.eclipseStart get() = if (glass) GlassEclipse.START else SolarEclipse.START

internal fun Rite.eclipse(age: Double): EclipsePasses? = when {
    tracked -> null
    age <= eclipseStart -> null
    glass -> if (age < GlassEclipse.END) GlassEclipse(age) else null
    age < SolarEclipse.END -> SolarEclipse(age)
    else -> null
}

/** All three silhouettes follow server time, including when a frame skips a beat. */
internal class EclipseMotion(val age: Double) {
    val cut = age - SpellTiming.CUT
    val fold = age - SpellTiming.FOLD
    val close = age - SpellTiming.CLOSE

    private fun hit(t: Double) = ease((t + 2.1) / 1.25) * (1 - ease((t - 1) / 4))
    val cutHit = hit(cut)
    val foldHit = hit(fold)
    val flash = hit(close)
    val sweep = ease((cut + 3.6) / 2.8)
    val cutFront = 23.0 - 50 * sweep
    val cutTail = 23.0 + 3 * sweep
    fun recoilAfter(delay: Double) = ease((cut + 1 - delay) / 3.2) * (1 - ease((cut - 2.2 - delay) / 9))
    val recoil = recoilAfter(.0)
    val clasp = ease((fold + 5) / 4.2)
    val consume = ease((fold - 1) / 10)
    // The core fills the folded wings from the inside. Only expose the hot
    // rim as the feather seams go dark, then carry their spin into the wake.
    val wingRadius = 8.35 - 2.1 * clasp
    val rimLight = ease((fold + 2.4) / 4.6)
    val sunrise = ease((age - SolarEclipse.START) / 26)
    val sunOpacity = 1 - ease((fold + 13) / 13)
    val sun = sunrise * sunOpacity
    // Local +X is the caster's left. The stroke clears the far limb just
    // before contact, then the two banks kick apart and keep their momentum.
    val skyTime = cut + 2.0
    val skyFront = skyPosition(skyTime.coerceIn(-SKY_HALF_TIME, SKY_HALF_TIME))
    val separation = .38 * ease((cut + .5) / 2.7) + .62 * ((cut + .5) / 18.5).coerceIn(.0, 1.0)
    val compression = ease((close + 13) / 8)
    val orbit = .12 * (fold + 9).coerceAtLeast(.0) * ease((fold + 9) / 9) + .93 * compression
    val voidRadius = (wingRadius + .90 * consume) * clasp * (1 - compression)
    val still = compression * (1 - ease((close + 2) / 1.2))
    val descent = ease((close + 2.6) / 1.55)
    val groundStrike = ease((close + 1.05) / 1.05)
    val blaze = flash + .28 * ease((close - 1) / 4) * (1 - ease((close - 5) / 4))
    val scar = ease((close + 1.7) / 1.1) * (1 - ease((close - 3) / 13))

    companion object {
        const val CUT_ANGLE = .075
        const val SKY_HALF_TIME = 3.75
        // Spend most of the visible stroke crossing the disc, then accelerate out of frame.
        fun skyPosition(t: Double) = -t * (8.8 + 1.33 * t * t)
        val SKY_ENTRY = skyPosition(-SKY_HALF_TIME)
    }
}

/** Each bank is a central plate with two chipped ends. The cut, the exposed
 * gold and the corona share the same local axes, including on the pixel grid. */
internal class SolarEclipse(private val age: Double) : EclipsePasses {
    private val m = EclipseMotion(age)
    override val opacity = m.sunOpacity
    private val radius = RADIUS * m.sunrise
    private val y = Y + 6 * (1 - ease((age - START) / 32))
    private val ignite = 1 - ease((age - START - 3) / 18)
    private val charge = ease((m.cut + 10) / 5) * (1 - ease((m.cut + 4) / 3))
    private val flare = ease((m.cut + 2.2) / 1.7) * (1 - ease((m.cut - .6) / 4.5))
    private val tear = .35 * ease((m.cut - .6) / 3.1) + .65 * ease((m.cut - 1) / 16)
    private val crown = ease((age - START - 8) / 21) * (1 - .46 * charge + .49 * flare)
    private val wake = ease((m.skyTime + EclipseMotion.SKY_HALF_TIME) / .6) * (1 - ease((m.cut - 1) / 6))
    // Leave the brightest part of the trail at the breach as the tip races away.
    private val shoulder = (m.skyFront + 5.4).coerceIn(.0, EclipseMotion.SKY_ENTRY)

    override fun render(mesh: SpellMesh) = disc(mesh, true, true)
    override fun shadow(mesh: SpellMesh) = disc(mesh, true, false)
    override fun rim(mesh: SpellMesh) = disc(mesh, false, true)

    // The arc is specified in sixteenths of a half turn. The two feet on
    // the diameter are independent of the arc, so the breaks run obliquely.
    private inner class Plate(
        val side: Int, val start: Int, val end: Int, val from: Double, val to: Double,
    ) {
        private val chip = when { start == 0 -> 1; end == 16 -> -1; else -> 0 }
        private val pivot = radius * (from + to) * .5
        private val angle = EclipseMotion.CUT_ANGLE + .055 * m.separation + chip * .29 * tear
        private val c = side * cos(angle)
        private val s = side * sin(angle)
        private val x = side * (pivot * COS + 11.8 * m.separation + chip * 5.6 * tear)
        private val h = y + side * (pivot * SIN + 6.8 * m.separation - chip * chip * 2.1 * tear)
        private val depth = side * (-1.6 * m.separation + chip * 1.4 * tear)

        fun point(u: Double, v: Double, z: Double = .0) =
            Vec3(x + (u - pivot) * c - v * s, h + (u - pivot) * s + v * c, depth + z)

        fun arc(a: Double, r: Double, z: Double = .0) = point(cos(a) * r, sin(a) * r, z)
        fun foot(t: Double) = point(radius * .86 * (from + (to - from) * t), .0)
    }

    private val plates = arrayOf(
        Plate(1, 0, 3, 1.0, .46), Plate(1, 3, 12, .46, -.63), Plate(1, 12, 16, -.63, -1.0),
        Plate(-1, 0, 4, 1.0, .62), Plate(-1, 4, 14, .62, -.51), Plate(-1, 14, 16, -.51, -1.0),
    )

    private fun heat(a: Double, side: Int) = (.5 + side * .5 * cos(3 * a + age * .046)).pow(8)

    private fun disc(mesh: SpellMesh, body: Boolean, rim: Boolean) {
        if (radius < .02 || opacity < 1.0 / 255) return
        val ink = blend(0x090610, 0xfff7c2, ignite.pow(3))
        val steps = if (mesh.crowded) 3 else 5
        val delta = PI / (16 * steps)
        for (plate in plates) with(plate) {
            val first = start * steps
            val count = (end - start) * steps
            for (i in first until first + count) {
                val a = i * delta
                val b = (i + 1) * delta
                val v = arc(a, radius)
                val w = arc(b, radius)
                val heat = heat(a, side)
                if (body) {
                    val p = arc(a, radius * .86)
                    val q = arc(b, radius * .86)
                    mesh.panel(foot((i - first).toDouble() / count), foot((i + 1.0 - first) / count),
                        q, p, ink, blend(ink, 0x32141c, .25 + .35 * heat))
                    mesh.panel(p, q, w, v, ink, blend(0x4b2426, 0xcf7136, heat))
                }
                if (!rim) continue
                val lip = (.28 + .53 * heat + .84 * flare) * m.sunrise
                mesh.panel(v, w, arc(b, radius + lip), arc(a, radius + lip), WHITE, GOLD)
                val pulse = .5 + .5 * sin(17.1 * i + .17 * age)
                val ray = (1.5 + 6.4 * heat + 4.5 * pulse) * m.sunrise * crown
                mesh.stroke(v, arc(a + .028, radius + ray, .14), (.08 + .17 * heat) * m.sunrise, WHITE, .0, GOLD)
                if (!mesh.crowded) {
                    val drift = (age * .017 + .618034 * i) % 1
                    val p = arc(a + drift * .16, radius + ray * drift * 1.58, .36)
                    mesh.grain(p, (.10 + .15 * pulse) * m.sunrise * sin(PI * drift), GOLD)
                }
            }
            if (rim && m.separation > .0) cutFace(mesh, plate)
        }
        if (rim && wake > .0) stroke(mesh)
    }

    private fun cutFace(mesh: SpellMesh, plate: Plate) = with(plate) {
        val a = point(radius * (if (start == 0) 1.0 else .86 * from), .0, -.16)
        val b = point(radius * (if (end == 16) -1.0 else .86 * to), .0, -.16)
        val hot = ease((m.cut + .5) / .7)
        val width = (.36 + .88 * flare) * hot
        mesh.stroke(a, b, width, WHITE, width * .75, GOLD)
        if (tear > .0) {
            val seam = .23 * ease(tear * 6)
            fun fracture(foot: Vec3, edge: Int) {
                val angle = edge * PI / 16
                val bend = arc(angle, radius * .86, -.16)
                mesh.stroke(foot, bend, seam, WHITE, seam * .48, GOLD)
                mesh.stroke(bend, arc(angle, radius, -.16), seam * .48, GOLD, .0, WHITE)
            }
            if (start > 0) fracture(a, start)
            if (end < 16) fracture(b, end)
        }
        // Flakes lag behind the larger plates. They start inside the bright
        // lip and tumble into the gap as the two silhouettes separate.
        if (!mesh.crowded && hot == 1.0) {
            val count = if (end - start > 5) 7 else 3
            for (i in 0 until count) {
                val seed = 2.4 * i + start + side
                val lag = side * m.separation * (2.8 + 1.7 * sin(seed))
                val p = a.lerp(b, (i + .5 + .26 * cos(seed)) / count).add(-1.3 * lag, -lag, -.17 * lag)
                val angle = seed + m.cut * (.11 + .14 * cos(3 * seed))
                val length = .52 + .29 * cos(seed)
                val d = Vec3(cos(angle) * length, sin(angle) * length, .0)
                val n = Vec3(-d.y, d.x, .0).scale(.26)
                mesh.panel(p.subtract(d), p.add(n), p.add(d), p.subtract(n), GOLD, WHITE)
            }
        }
    }

    private fun along(u: Double, v: Double = .0, z: Double = -.85) =
        Vec3(u * COS - v * SIN, y + u * SIN + v * COS, z)

    private fun stroke(mesh: SpellMesh) {
        val tip = m.skyFront
        val tail = EclipseMotion.SKY_ENTRY
        val head = along(tip)
        val spark = wake * (1 - ease(m.cut / 1.7))
        if (spark > .0) for (side in -1..1 step 2) {
            mesh.stroke(head, along(tip + side * .93, side * 6.3 * spark), .71 * spark, WHITE, .0, GOLD)
            mesh.stroke(head, along(tip - side * 2.26, side * 1.4 * spark), .44 * spark, WHITE, .0, GOLD)
        }
        // One advancing point. The wake loses brightness in place after the
        // far edge blows out. Its endpoints never retreat towards the sun.
        val width = (.81 + 1.43 * flare) * wake
        mesh.stroke(along(tip, .0, -.68), along(shoulder, .0, -.68), .0, 0x32101c, width * 2)
        mesh.stroke(along(shoulder, .0, -.68), along(tail, .0, -.68), width * 2, 0x32101c, .0)
        mesh.stroke(head, along(shoulder), .0, WHITE, width, WHITE)
        mesh.stroke(along(shoulder), along(tail), width, WHITE, .06 * wake, GOLD)
        val count = if (mesh.crowded) 9 else 22
        for (i in 0 until count) {
            val birth = 2.4 * ((i + .5) / count - .5)
            val t = (m.skyTime - birth) / 7
            if (t <= .0 || t >= 1) continue
            val u = EclipseMotion.skyPosition(birth)
            val speed = 16 + 9 * sin(i * 7.37)
            val lift = (if (i % 2 == 0) 1 else -1) * (5.9 + 4.5 * cos(i * 3.71))
            val p = along(u - t * speed, lift * t - t * t, -1 - 2 * t)
            val q = along(u - t * speed * .58, lift * t * .68, -.9 - t)
            mesh.stroke(p, q, .31 * sin(PI * t), WHITE, .0, GOLD)
        }
    }

    override fun light(mesh: EclipseLight) {
        if (radius < .02 || opacity < 1.0 / 255) return
        for (plate in plates) with(plate) {
            for (i in start * 5 until end * 5) {
                val a = i * PI / 80
                val b = (i + 1) * PI / 80
                val heat = heat(a, side)
                val d = (1.56 + heat * 2 + .76 * sin(13.67 * i + .15 * age)) * m.sunrise
                val p = arc(a, radius)
                val q = arc(b, radius)
                val v = arc(b, radius + d)
                val u = arc(a, radius + d)
                val strength = (.66 + .28 * heat) * (1 - .53 * charge + .4 * flare)
                mesh.glow(p, q, v, u, 0xffb34d, strength * m.sun, .28 * m.sun)
                mesh.glow(u, v, arc(b, radius + 5.2 * d), arc(a, radius + 5.2 * d),
                    0xff9138, .28 * m.sun)
            }
        }
        if (wake > .0) for (side in -1..1 step 2) {
            val tip = m.skyFront
            val tail = EclipseMotion.SKY_ENTRY
            val edge = along(shoulder, side * (4 + 4 * flare))
            mesh.glow(along(shoulder), along(shoulder), along(tip), edge, 0xffa53c, .94 * wake)
            mesh.glow(along(shoulder), along(shoulder), edge, along(tail), 0xff8429, .94 * wake)
        }
    }

    companion object {
        const val START = SpellTiming.GATE.toDouble()
        const val END = SpellTiming.FOLD.toDouble()
        const val DEPTH = 46.0
        const val PITCH = -.37
        const val Y = 12.6
        const val RADIUS = 12.7
        private val COS = cos(EclipseMotion.CUT_ANGLE)
        private val SIN = sin(EclipseMotion.CUT_ANGLE)
        private const val GOLD = 0xffba56
        private const val WHITE = 0xfff9db
    }
}
