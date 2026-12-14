package work.nekow.axiombreaker

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.glass.SolarEclipse as GlassEclipse
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal interface EclipseLight {
    fun glow(a: Vec3, b: Vec3, c: Vec3, d: Vec3, tint: Int, from: Double, to: Double = .0)
}

internal interface EclipsePasses {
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
    val recoil = ease((cut + 1) / 3.2) * (1 - ease((cut - 2.2) / 9))
    val clasp = ease((fold + 5) / 4.2)
    val consume = ease((fold - 1) / 10)
    val sun = ease((age - SolarEclipse.START) / 26) * (1 - ease((fold + 12) / 12))
    val compression = ease((close + 13) / 8)
    val voidRadius = (5.7 + 1.35 * foldHit + 1.45 * consume) * clasp * (1 - compression)
    val still = compression * (1 - ease((close + 2) / 1.2))
    val descent = ease((close + 2.6) / 1.55)
    val groundStrike = ease((close + 1.05) / 1.05)
    val blaze = flash + .28 * ease((close - 1) / 4) * (1 - ease((close - 5) / 4))
    val scar = ease((close + 1.7) / 1.1) * (1 - ease((close - 3) / 13))

    companion object {
        const val CUT_ANGLE = .075
    }
}

/** The dark sun is a broken reliquary of gold leaf. The horizon of the
 * first cut runs between its two halves. Nothing remains in the sky at the clasp. */
internal class SolarEclipse(private val age: Double) : EclipsePasses {
    private val m = EclipseMotion(age)
    private val radius = RADIUS * m.sun
    private val fall = ease((m.fold + 12) / 12)
    private val y = Y + 6 * (1 - ease((age - START) / 32)) - 13 * fall
    private val split = m.recoil + .66 * fall
    private val ignite = (1 - ease((age - START - 3) / 18))

    override fun render(mesh: SpellMesh) = disc(mesh, true, true)
    override fun shadow(mesh: SpellMesh) = disc(mesh, true, false)
    override fun rim(mesh: SpellMesh) = disc(mesh, false, true)

    private fun point(a: Double, r: Double, side: Int, z: Double = .0): Vec3 {
        val u = cos(a) * r
        val v = sin(a) * r * (1 - .48 * fall)
        return Vec3(u + side * 3.7 * split * m.sun, y + v + u * split * .072 +
            side * 1.55 * split * m.sun, z + .13 * v * split)
    }

    private fun disc(mesh: SpellMesh, body: Boolean, rim: Boolean) {
        if (radius < .02) return
        val ink = blend(0x090610, 0xfff7c2, ignite.pow(3))
        val crown = ease((age - START - 8) / 21)
        val n = if (mesh.crowded) 48 else 80
        for (side in -1..1 step 2) {
            val root = point(.0, .0, side)
            for (i in 0 until n) {
                val a = PI * (i.toDouble() / n + if (side == 1) 0 else 1)
                val b = a + PI / n
                val v = point(a, radius, side)
                val w = point(b, radius, side)
                val heat = (.5 + .5 * cos(3 * a + age * .046)).pow(8)
                if (body) {
                    val p = point(a, radius * .86, side)
                    val q = point(b, radius * .86, side)
                    mesh.panel(root, root, p, q, ink, blend(ink, 0x32141c, .25 + .35 * heat))
                    mesh.panel(p, q, w, v, ink, blend(0x4b2426, 0xcf7136, heat))
                }
                if (!rim) continue
                val lip = (.28 + .53 * heat + .74 * m.cutHit) * m.sun
                mesh.panel(v, w, point(b, radius + lip, side), point(a, radius + lip, side), WHITE, GOLD)
                val pulse = .5 + .5 * sin(17.1 * i + .17 * age)
                val ray = (1.5 + 6.4 * heat + 4.5 * pulse) * m.sun * crown
                val tip = point(a + .028, radius + ray, side, .14)
                mesh.stroke(v, tip, (.08 + .17 * heat) * m.sun, WHITE, .0, GOLD)
                if (!mesh.crowded) {
                    val drift = (age * .017 + .618034 * i) % 1
                    val p = point(a + drift * .16, radius + ray * drift * 1.58, side, .36)
                    mesh.grain(p, (.10 + .15 * pulse) * m.sun * sin(PI * drift), GOLD)
                }
            }
            if (rim && m.sweep > .0) {
                val a = point(.0, radius, side, -.32)
                val b = point(PI, radius, side, -.32)
                mesh.stroke(a, b, (1.1 * m.cutHit + .17) * m.sun, GOLD, .28 * m.sun, WHITE)
            }
        }
        if (!rim) return
        // A luminous slit opens in the face before it is torn in two.
        val fissure = ease((m.cut + 10) / 8) * (1 - ease((m.cut + 1) / 4)) * m.sun
        if (fissure > .0) for (side in -1..1 step 2) {
            val p = Vec3(.0, y, -.64)
            mesh.stroke(p, p.add(side * 28 * fissure, side * 2.1 * fissure, .0),
                (.34 + .88 * m.cutHit) * fissure, WHITE, .0, GOLD)
        }
    }

    override fun light(mesh: EclipseLight) {
        if (radius < .02) return
        for (side in -1..1 step 2) {
            for (i in 0 until 80) {
                val a = (i / 80.0 + if (side == 1) 0 else 1) * PI
                val b = a + PI / 80
                val heat = (.5 + .5 * cos(3 * a + age * .046)).pow(8)
                val d = (1.56 + heat * 2 + .76 * sin(13.67 * i + .15 * age)) * m.sun
                val p = point(a, radius, side)
                val q = point(b, radius, side)
                val v = point(b, radius + d, side)
                val u = point(a, radius + d, side)
                val strength = .66 + .28 * heat
                mesh.glow(p, q, v, u, 0xffb34d, strength * m.sun, .28 * m.sun)
                mesh.glow(u, v, point(b, radius + 5.2 * d, side), point(a, radius + 5.2 * d, side),
                    0xff9138, .28 * m.sun)
            }
        }
    }

    companion object {
        const val START = SpellTiming.GATE.toDouble()
        const val END = SpellTiming.FOLD.toDouble()
        const val DEPTH = 46.0
        const val PITCH = -.37
        const val Y = 12.6
        const val RADIUS = 12.7
        private const val GOLD = 0xffba56
        private const val WHITE = 0xfff9db
    }
}
