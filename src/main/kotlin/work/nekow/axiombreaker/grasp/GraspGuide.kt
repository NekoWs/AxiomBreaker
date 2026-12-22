package work.nekow.axiombreaker.grasp

import net.minecraft.client.Minecraft
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.particledrawing.api.procedural.ProceduralFrame
import work.nekow.particledrawing.api.procedural.ProceduralPriority
import kotlin.math.*

/** A light thread in the actual plane of flight. Never pull the endpoints
 * into view when the core is off-screen or directly behind the observer. */
internal class GraspGuide(frame: ProceduralFrame, origin: Vec3, private val core: Vec3,
                          private val target: GraspStrike.Target) : GraspBrush(frame, origin) {
    fun draw(release: Boolean) {
        val mc = Minecraft.getInstance()
        val end = target.end
        GlassOptics.cloudSpan(AABB(core, end).inflate(.25))
        val distance = end.distanceTo(camera)
        val delta = end.subtract(core)
        val length = delta.length()
        val progress = if (release) ease(t / 3.6) else .0
        val power = 1 - progress
        if (power < .005) return
        val effects = mc.options.screenEffectScale().get()
        val phase = if (release) -1.0 - progress else t % 16.0
        val surface = target.block != null
        if (distance > .12 && effects > .0)
            GlassOptics.grasp(39, end, Vec3.ZERO, Vec3.ZERO, phase, if (surface) 1.0 else .0, effects * power)

        // Width in world space of one vertical screen pixel per block.
        val pixel = 2 * tan(Math.toRadians(mc.options.fov().get() * .5)) /
            max(1, mc.gameRenderer.mainRenderTarget().height)
        val side = delta.cross(camera.subtract(end))
        val visible = length > .12 && side.lengthSqr() > length * length * .012
        val reach = max(distance, camera.distanceTo(core))
        if (visible && effects > .0) {
            val half = delta.scale(.5)
            GlassOptics.grasp(38, core.add(half), half, side.normalize().scale(reach * pixel * 14),
                phase, length, effects * power)
        }

        frame.layer("guide", glow, ProceduralPriority.OUTLINE) { c ->
            // Retain a world-space cue with screen effects disabled, including
            // the end-on case where the trajectory projects to a single dot.
            if (distance > .12) {
                val (x, y) = basis(end)
                val p = end.lerp(camera, min(.12, pixel * 3.0))
                val r = distance * pixel * (14 + 5 * (1 - progress))
                for (i in 0..3) {
                    val a = PI * (.25 + .5 * i)
                    val d = x.scale(cos(a)).add(y.scale(sin(a)))
                    val spot = p.add(d.scale(r * (1 - .72 * progress)))
                    c.spark(spot, r * .14, if (surface) WHITE else ICE, .92 * power)
                    if (effects < 1) c.ring(p, x, y, r, r * .089, ICE, (1 - effects) * power,
                        a - .44, if (surface) .14 else .065, 9)
                }
            }
            if (!visible) return@layer
            if (effects < 1) {
                val w = pixel * if (release) 3.2 else 1.75
                val bright = power * (1 - effects)
                c.stroke(core, end, w * core.distanceTo(camera), ICE, bright, w * distance, bright)
            }
            val count = (length / 24).roundToInt().coerceIn(2, 12)
            for (i in 0 until count) {
                val u = (i + (t % 16) / 16) / count
                val head = core.lerp(end, u)
                val width = head.distanceTo(camera) * pixel
                if (width < .001) continue
                val k = power * sin(PI * u)
                val tail = core.lerp(end, max(.0, u - .30 / count))
                c.stroke(head, tail, width * 2.3, WHITE, k, .0, .0)
                c.spark(head, width * 3, WHITE, k)
            }
        }
    }
}
