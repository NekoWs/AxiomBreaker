package work.nekow.axiombreaker.grasp

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.effectVec
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.axiombreaker.rift.ink
import work.nekow.particledrawing.api.procedural.*
import kotlin.math.*

/** All authoring is in world coordinates. Only the last subtraction converts
 * to PD's local space, so the two renderers agree even far from spawn. */
internal open class GraspBrush(val frame: ProceduralFrame, private val origin: Vec3) {
    val t = frame.age
    val camera = Vec3(frame.cameraWorld.x, frame.cameraWorld.y, frame.cameraWorld.z)
    val crowded = ClientProceduralScenes.activeCount("axiombreaker") > 3

    fun basis(center: Vec3): Pair<Vec3, Vec3> {
        val facing = camera.subtract(center).normalize()
        val right = (if (abs(facing.y) > .99) X else Y).cross(facing).normalize()
        return right to facing.cross(right)
    }

    fun billboard(mode: Int, center: Vec3, size: Double, phase: Double, param: Double, power: Double) {
        if (size < .01 || power < .005) return
        val (x, y) = basis(center)
        GlassOptics.grasp(mode, center, x.scale(size), y.scale(size), phase, param, power)
    }

    fun Vec3.pd() = subtract(origin).effectVec()

    fun ProceduralCanvas.stroke(a: Vec3, b: Vec3, w: Double, color: Int, alpha: Double,
                                endWidth: Double = w, endAlpha: Double = alpha) {
        if (w < .0001 || max(alpha, endAlpha) < .004 || a.distanceToSqr(b) < 1e-10) return
        line(a.pd(), b.pd(), w, ink(color, alpha), endWidth, ink(color, endAlpha))
    }

    fun ProceduralCanvas.spark(p: Vec3, size: Double, color: Int, alpha: Double) {
        if (size < .001 || alpha < .004) return
        point(p.x - origin.x, p.y - origin.y, p.z - origin.z, size, ink(color, alpha))
    }

    fun ProceduralCanvas.disc(p: Vec3, x: Vec3, y: Vec3, r: Double, color: Int,
                              opacity: Double, rim: Double = .0, sides: Int = 24) {
        if (opacity < .005 || r < .001) return
        var last = p.add(x.scale(r)).pd()
        val center = p.pd()
        val light = ink(color, opacity)
        val end = ink(color, rim)
        for (i in 1..sides) {
            val a = TAU * i / sides
            val next = p.add(x.scale(cos(a) * r)).add(y.scale(sin(a) * r)).pd()
            triangle(center, last, next, light, end, end)
            last = next
        }
    }

    fun ProceduralCanvas.star(p: Vec3, size: Double, color: Int, amount: Double, long: Double = 1.0) {
        if (amount <= .005 || size < .001) return
        val (x, y) = basis(p)
        disc(p, x, y, size * 2.8, color, amount * .28, sides = 16)
        disc(p, x, y, size, WHITE, amount, sides = 16)
        for (s in signs) {
            val h = p.add(x.scale(s * size * 4.3 * long))
            stroke(p, h, size * .36, color, amount * .72, .0, .0)
            stroke(p, h, size * .092, WHITE, amount, .0, .0)
            stroke(p, p.add(y.scale(s * size * 2.12)), size * .14, WHITE, amount, .0, .0)
        }
    }

    fun ProceduralCanvas.ring(p: Vec3, x: Vec3, y: Vec3, r: Double, w: Double, color: Int,
                              a: Double, phase: Double = .0, ratio: Double = 1.0, steps: Int = 80) {
        if (a < .004 || r < .001 || w < .0001) return
        fun at(u: Double) = p.add(x.scale(r * cos(u))).add(y.scale(r * sin(u)))
        var last = at(phase)
        val samples = if (crowded) steps * 2 / 3 else steps
        for (k in 1..samples) {
            val next = at(phase + TAU * ratio * k / samples)
            val gain = if (ratio >= .999) 1.0 else sin(PI * (k - .5) / samples).pow(.56)
            stroke(last, next, w * gain, color, a * gain)
            last = next
        }
    }

    companion object {
        const val TAU = PI * 2
        const val BLUE = 0x1678ff
        const val CYAN = 0x38dafa
        const val ICE = 0x9bfaff
        const val WHITE = 0xf8ffff
        const val GOLD = 0xffb541
        const val PEARL = 0xffe9b5
        const val INK = 0x021433
        val signs = intArrayOf(-1, 1)
        val X = Vec3(1.0, .0, .0)
        val Y = Vec3(.0, 1.0, .0)
        val Z = Vec3(.0, .0, 1.0)
        val alpha = ProceduralStyle(pass = ProceduralPass.ALPHA)
        val glow = ProceduralStyle(pass = ProceduralPass.ADDITIVE)
    }
}
