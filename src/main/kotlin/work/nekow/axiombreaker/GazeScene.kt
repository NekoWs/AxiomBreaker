package work.nekow.axiombreaker

import net.minecraft.client.multiplayer.ClientLevel
import work.nekow.particledrawing.api.procedural.*
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

internal fun ink(rgb: Int, opacity: Double = 1.0) =
    rgb or ((opacity * 255).toInt().coerceIn(0, 255) shl 24)

// Stable grain IDs give the fibres and the ash the same shape between frames.
internal fun salt(id: Int): Double {
    var x = id * 0x45d9f3b
    x = (x xor (x ushr 16)) * 0x45d9f3b
    return ((x xor (x ushr 16)) and 0xffff) / 65536.0
}

internal fun ProceduralCanvas.dust(p: Vec3, size: Double, color: Int) = point(p.x, p.y, p.z, size, color)

/** The monster and its shadow share a world-space axis. Both cuts happen
 * behind closed eyelids. The final stare keeps its aim while the sky continues to move. */
internal class GazeMotion(val age: Double, val mark: Vec3) {
    fun phase(start: Int, end: Int) = ease((age - start) / (end - start))
    fun beat(tick: Int, width: Int) = 1 - ease(abs(age - tick) / width)
    val veil = phase(10, 63) * (1 - phase(GazeTiming.RELEASE, 378))
    val watch = phase(GazeTiming.LOCK - 1, GazeTiming.LOCK)
    val discover = watch * (1 - phase(GazeTiming.LOCK + 3, GazeTiming.HUSH))
    val hush = phase(GazeTiming.LOCK + 1, GazeTiming.HUSH) * (1 - phase(GazeTiming.OPEN, 136))
    val fix = phase(GazeTiming.FIRST_FALL, GazeTiming.FIX)
    val sink = GazeTiming.immersion(age)
    val drain = beat(GazeTiming.DRAIN, 7)
    val wide = phase(GazeTiming.DILATE, GazeTiming.STARE)
    val strain = phase(GazeTiming.STARE, GazeTiming.VERDICT)
    val stare = phase(GazeTiming.STARE - 10, GazeTiming.STARE) * (1 - phase(GazeTiming.VERDICT, GazeTiming.RELEASE))
    val extinguish = phase(GazeTiming.VERDICT, GazeTiming.VERDICT + 3)
    // The eye catches a little light on discovery. Once the first ankle is
    // caught, all subsequent accents belong to the actors below the cloud deck.
    val groundFocus = phase(133, 169) * (1 - phase(343, 372))
    val tug = beat(224, 10) * .78 + beat(245, 10)
    val groundLight = (.31 * discover + .44 * phase(105, 176) + .26 * tug +
        .57 * drain + .32 * wide + .22 * strain) * (1 - phase(GazeTiming.VERDICT, 352))
    val pressure = .21 * phase(108, GazeTiming.FIRST_FALL) +
        .23 * phase(GazeTiming.FIRST_FALL, GazeTiming.SUBMERGED) +
        .19 * phase(GazeTiming.SUBMERGED, GazeTiming.SECOND_FALL) + .24 * wide + .13 * strain
    val shock = beat(GazeTiming.FIX, 5) * .61 + beat(GazeTiming.SECOND_FALL + 2, 5)
    val tier = when {
        age < GazeTiming.FIRST_FALL -> 0
        age < GazeTiming.SECOND_FALL -> 1
        else -> 2
    }
    private fun blink(cut: Int) = phase(cut - 4, cut - 1) * (1 - phase(cut, cut + 2))
    val shutter = blink(GazeTiming.FIRST_FALL) + blink(GazeTiming.SECOND_FALL)
    val fissure = phase(GazeTiming.OPEN, 125) * (1 - phase(355, GazeTiming.ECHO))
    // A narrow, patient squint during the drowning gives the final widening a silhouette.
    val opening = (.075 * phase(GazeTiming.OPEN, 120) + .925 * phase(120, GazeTiming.WATCH)) *
        (1 - shutter) * (1 - .36 * sink + .36 * wide + .26 * strain) * (1 - phase(GazeTiming.RELEASE, 363))

    // Raise the entire globe as it grows. Its top vanishes beyond the
    // skyline while the lip leaves a band of air above the struggling prey.
    val pole = when (tier) {
        0 -> mark.add(.0, 26.4, 44.0)
        1 -> mark.add(.0, 23.6, 23.0)
        else -> mark.add(.0, 20.8, 7.6)
    }
    val radius = when (tier) {
        0 -> 14.7
        1 -> 19.2 + 1.4 * sink
        else -> 25.5 + 6.2 * wide + 8.8 * strain
    }
    val axis = mark.subtract(pole).normalize()
    val up = Vec3(.0, -axis.z, axis.y)
    val offset = (1 - fix) * (9.8 - 18 * phase(GazeTiming.WATCH, 176))
    val lift = 1.6 * (1 - fix)
    val pupil = pole.add(offset, .0, .0).add(up.scale(lift * opening))
}

/** The floor and every eye use the target's coordinates, even for spectators. */
internal class GazeScene(level: ClientLevel, origin: Manifestation, private val floor: SealFloor, private val mire: Mire) {
    private val debris = RivenGround(level, origin, floor)

    fun draw(stage: ProceduralFrame) {
        val m = GazeMotion(stage.age, mire.mark)
        val count = ClientProceduralScenes.activeCount("axiombreaker")
        val lean = count >= 3
        val sea = InvertedSea(m, lean, count == 1)
        val eye = AbyssEye(m, lean, count < 2)
        val points = if (m.age in 28.0..377.0) mire.bodies(m.age) else emptyList()
        val impact = GazeImpact(m, floor, points, stage.cameraLocal, lean, count < 2)
        val ribs = DrownedVault(m, floor, stage.cameraLocal, lean, count < 2)
        val tide = if (lean) null else Undertide(m, eye, floor, stage.cameraLocal, count < 2)
        if (m.veil > .0) stage.layer("deep", haze, ProceduralPriority.DETAIL) { c ->
            sea.mist(c)
            if (m.fissure > .0) eye.squall(c)
        }
        if (m.age >= 46 && m.age < 370) stage.layer("watchers", solid, sea::watchers)
        val fog = GazeFog(m, floor, stage.cameraLocal, lean, count == 1)
        // PD sorts transparent layers by depth. Keep the spray and its
        // water in a single layer so the surface never overpaints the fog.
        if (m.veil > .0) stage.layer("water", haze, ProceduralPriority.DETAIL) { c ->
            tide?.surface(c)
            fog.shore(c)
        }
        if (m.age < 377) {
            stage.layer("vault", solid) { ribs.draw(it, false) }
            stage.layer("near", haze, ProceduralPriority.DETAIL) { c ->
                ribs.draw(c, true)
                if (m.veil > .0) fog.sky(c)
            }
        }
        if (m.fissure > .0) {
            stage.layer("pupil", solid, eye::draw)
            stage.layer("glints", glow, ProceduralPriority.DETAIL, eye::glints)
        }
        stage.layer("undertow", solid) { c ->
            impact.draw(c)
            debris.draw(c, m, stage.cameraLocal, count < 2, lean)
        }
        stage.layer("reflections", glow, ProceduralPriority.DETAIL) { c ->
            impact.light(c)
            ribs.light(c)
            tide?.light(c)
        }
    }

    private companion object {
        val solid = ProceduralStyle()
        val haze = ProceduralStyle(pass = ProceduralPass.ALPHA)
        val glow = ProceduralStyle(pass = ProceduralPass.ADDITIVE)
    }
}
