package work.nekow.axiombreaker

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.phys.Vec3
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.*

/**
 * The moving surfaces are emitters only. A lattice through the emitter selects the nearest
 * seed in each column, so overlapping surfaces cannot fill the gaps between grains.
 * Particle positions retain their actual depth. Only the tiny squares face the camera.
 */
internal class PixelCloud(
    pose: PoseStack.Pose, private val buffer: VertexConsumer, facing: Quaternionf,
    age: Double, private val alpha: Int
) : SpellMesh {
    override val pixelSamples: Boolean get() = true
    private val matrix = pose.pose()
    private val right = facing.transform(Vector3f(1f, 0f, 0f))
    private val up = facing.transform(Vector3f(0f, 1f, 0f))
    private val pitch = Field.ECLIPSE.pitch
    private val cells = scratch.get()
    private var count = 0
    private val a = Vector3f()
    private val b = Vector3f()
    private val c = Vector3f()
    private val d = Vector3f()
    private val center = matrix.getTranslation(Vector3f())
    private val normal = Vector3f(center).apply {
        if (lengthSquared() < .001f) set(0f, 0f, 1f) else normalize()
    }
    private val across = Vector3f(normal.z, 0f, -normal.x).apply {
        if (lengthSquared() < .001f) set(1f, 0f, 0f) else normalize()
    }
    private val vertical = Vector3f(normal).cross(across)
    private val wobble = sin(age * .113)
    private val curl = cos(age * .113)
    // Express each local point in the emitter's transverse axes, in units of lattice spacing.
    private fun project(p: Vec3, result: Vector3f) {
        matrix.transformDirection(p.x.toFloat(), p.y.toFloat(), p.z.toFloat(), result)
        result.set(result.dot(across) / pitch.toFloat(), result.dot(vertical) / pitch.toFloat(), result.dot(normal))
    }

    override fun panel(first: Vec3, second: Vec3, third: Vec3, fourth: Vec3, tint: Int, end: Int) {
        project(first, a)
        project(second, b)
        project(third, c)
        project(fourth, d)
        val area = triangle(a, b, c, false, tint, end) + triangle(a, c, d, true, tint, end)
        // Keep a strand even at the narrow ends of the ribbons.
        if (area < 1.4f) {
            val length = a.distanceSquared(c)
            if (length > .025f || b.distanceSquared(d) > .025f) {
                if (length > b.distanceSquared(d)) strand(a, c, tint, end, .75f)
                else strand(b, d, tint, end, .75f)
            }
        }
    }

    private fun triangle(p: Vector3f, q: Vector3f, r: Vector3f, upper: Boolean, color: Int, end: Int): Float {
        val ux = q.x - p.x
        val uy = q.y - p.y
        val vx = r.x - p.x
        val vy = r.y - p.y
        val det = ux * vy - uy * vx
        if (abs(det) < .015f) return .0f
        val minX = max(-HALF, ceil(minOf(p.x, q.x, r.x)).toInt())
        val maxX = min(HALF - 1, floor(maxOf(p.x, q.x, r.x)).toInt())
        val minY = max(-HALF, ceil(minOf(p.y, q.y, r.y)).toInt())
        val maxY = min(HALF - 1, floor(maxOf(p.y, q.y, r.y)).toInt())
        val inv = 1f / det
        for (y in minY..maxY) {
            val dy = y - p.y
            for (x in minX..maxX) {
                val dx = x - p.x
                val u = (dx * vy - dy * vx) * inv
                if (u < -.0001f || u > 1.0001f) continue
                val v = (dy * ux - dx * uy) * inv
                if (v < -.0001f || u + v > 1.0001f) continue
                val z = p.z + (q.z - p.z) * u + (r.z - p.z) * v
                val tint = blend(color, end, (if (upper) u + v else v).toDouble())
                seed(x, y, z, tint, 1f)
            }
        }
        return abs(det)
    }

    override fun stroke(start: Vec3, finish: Vec3, width: Double, color: Int, tip: Double, end: Int) {
        if (width + tip < .004) return
        project(start, a)
        project(finish, b)
        val weight = ((width + tip) / pitch).coerceIn(.0, 1.0)
        strand(a, b, color, end, (.52 + weight * .57).toFloat())
    }

    private fun strand(p: Vector3f, q: Vector3f, color: Int, end: Int, strength: Float) {
        val steps = max(1, ceil(max(abs(q.x - p.x), abs(q.y - p.y))).toInt())
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val x = (p.x + (q.x - p.x) * t).roundToInt()
            val y = (p.y + (q.y - p.y) * t).roundToInt()
            if (x !in -HALF until HALF || y !in -HALF until HALF) continue
            seed(x, y, p.z + (q.z - p.z) * t - .012f, blend(color, end, t.toDouble()), strength)
        }
    }

    private fun seed(x: Int, y: Int, depth: Float, tint: Int, size: Float) {
        val id = (y + HALF) * SIDE + x + HALF
        if (depth > cells.depth[id]) return
        if (cells.depth[id] == Float.POSITIVE_INFINITY) cells.active[count++] = id
        cells.depth[id] = depth
        cells.tint[id] = tint
        cells.weight[id] = size
    }

    override fun grain(point: Vec3, size: Double, color: Int) {
        grain(point.x, point.y, point.z, size * 1.58, color)
    }

    fun grain(x: Double, y: Double, z: Double, width: Double, color: Int) {
        if (width < .028) return
        matrix.transformPosition(x.toFloat(), y.toFloat(), z.toFloat(), a)
        square(a.x, a.y, a.z, width.toFloat() * .5f, color)
    }

    fun flush() {
        val spacing = pitch.toFloat()
        for (slot in 0 until count) {
            val id = cells.active[slot]
            val z = cells.depth[id]
            cells.depth[id] = Float.POSITIVE_INFINITY
            val key = cells.noise[id]
            val x = id % SIDE - HALF
            val y = id / SIDE - HALF
            val phaseX = cells.phaseX[id]
            val phaseY = cells.phaseY[id]
            val turn = (phaseX * wobble + phaseY * curl).toFloat()
            val light = cells.tint[id]
            val sx = (x + .054f * turn) * spacing
            val sy = (y + .054f * (phaseY * wobble - phaseX * curl).toFloat()) * spacing
            val px = center.x + across.x * sx + vertical.x * sy + normal.x * z
            val py = center.y + across.y * sx + vertical.y * sy + normal.y * z
            val pz = center.z + across.z * sx + vertical.z * sy + normal.z * z
            val variation = ((key ushr 9) and 7) / 7f
            val shadow = (light ushr 16) < 0x40
            val diameter = if (shadow) 1.14f + variation * .04f
                else (.73f + .048f * turn + .07f * variation) * cells.weight[id]
            val color = if (shadow) blend(light, 0x282256, variation * .12) else light
            square(px, py, pz, diameter * spacing * .5f, color)
        }
        count = 0
    }

    private fun square(x: Float, y: Float, z: Float, h: Float, color: Int) {
        val ax = (right.x + up.x) * h
        val ay = (right.y + up.y) * h
        val az = (right.z + up.z) * h
        val bx = (right.x - up.x) * h
        val by = (right.y - up.y) * h
        val bz = (right.z - up.z) * h
        vertex(x - ax, y - ay, z - az, color)
        vertex(x + bx, y + by, z + bz, color)
        vertex(x + ax, y + ay, z + az, color)
        vertex(x - bx, y - by, z - bz, color)
    }

    private fun vertex(x: Float, y: Float, z: Float, color: Int) {
        buffer.addVertex(x, y, z).setColor(color or (alpha shl 24)).setUv(.5f, .5f)
            .setOverlay(OverlayTexture.NO_OVERLAY).setLight(15728880).setNormal(0f, 1f, 0f)
    }

    private class Cells {
        val active = IntArray(SIDE * SIDE)
        val depth = FloatArray(active.size) { Float.POSITIVE_INFINITY }
        val tint = IntArray(active.size)
        val weight = FloatArray(active.size)
        val noise = IntArray(active.size) {
            val k = it * 0x45d9f3b
            (k xor (k ushr 16)) * 0x45d9f3b
        }
        val phaseX = FloatArray(active.size) { cos(noise[it] * .001).toFloat() }
        val phaseY = FloatArray(active.size) { sin(noise[it] * .001).toFloat() }
    }
    private companion object {
        const val SIDE = 256
        const val HALF = SIDE / 2
        val scratch = ThreadLocal.withInitial { Cells() }
    }
}
