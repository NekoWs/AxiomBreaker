package work.nekow.axiombreaker

import net.minecraft.world.phys.Vec3
import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.api.procedural.ProceduralPath
import work.nekow.particledrawing.math.Vec3 as EffectVec
import kotlin.math.cos
import kotlin.math.sin

internal fun blend(from: Int, to: Int, ratio: Double): Int {
    val amount = (ratio * 256).toInt().coerceIn(0, 256)
    val inverse = 256 - amount
    return ((((from and 0xff00ff) * inverse + (to and 0xff00ff) * amount) ushr 8) and 0xff00ff) or
        ((((from and 0xff00) * inverse + (to and 0xff00) * amount) ushr 8) and 0xff00)
}

/** Shared stage geometry. The original draws solid faces and the pixel staff samples them into grains. */
internal sealed interface SpellMesh {
    val pixelSamples: Boolean get() = false
    val spacing: Double get() = 1.0
    val crowded: Boolean get() = false
    fun panel(first: Vec3, second: Vec3, third: Vec3, fourth: Vec3, tint: Int, end: Int = tint)
    fun stroke(start: Vec3, finish: Vec3, width: Double, color: Int, tip: Double = width, end: Int = color) {
        val direction = finish.subtract(start)
        val normal = Vec3(-direction.y, direction.x, 0.0).normalize()
        val offset = normal.scale(width * .5)
        val final = normal.scale(tip * .5)
        panel(start.add(offset), start.subtract(offset), finish.subtract(final), finish.add(final), color, end)
    }

    fun grain(point: Vec3, size: Double, color: Int) {
        stroke(point.add(-.5 * size, .0, .0), point.add(.5 * size, .0, .0), size, color)
    }

    fun block(center: Vec3, size: Double, angle: Double, dark: Int, lit: Int) {
        val across = Vec3(cos(angle), sin(angle), .26).scale(size)
        val up = Vec3(-across.y, across.x, .0)
        val depth = across.cross(up).normalize().scale(size * .82)
        // Break the box silhouette with a clipped corner and an oblique polished face.
        val a = center.subtract(across).subtract(up)
        val b = center.add(across).subtract(up)
        val c = center.add(across).add(up.scale(.48))
        val d = center.add(across.scale(.43)).add(up)
        val e = center.subtract(across).add(up)
        val basalt = blend(dark, 0x08091b, .63)
        val sky = blend(dark, lit, .48)
        val facet = blend(sky, lit, .5 + .47 * cos(3 * angle))
        val sharp = blend(lit, 0xfff6d2, .43)
        fun face(p: Vec3, q: Vec3, near: Int, far: Int) {
            panel(p.subtract(depth), q.subtract(depth), q.add(depth), p.add(depth), near, far)
        }
        face(a, b, basalt, dark)
        face(b, c, dark, sky)
        face(c, d, sharp, lit)
        face(d, e, facet, sky)
        face(e, a, sky, basalt)
        for (side in -1..1 step 2) {
            val z = depth.scale(side.toDouble())
            panel(a.add(z), b.add(z), c.add(z), e.add(z), basalt, if (side < 0) sky else dark)
            panel(e.add(z), c.add(z), d.add(z), d.add(z), dark, facet)
            if (!crowded && !pixelSamples && size > .115) {
                // Irregular gold seam at the chipped edge, with a second dark fracture
                // crossing the face. Both rotate with the stone.
                val offset = z.scale(1.009)
                val left = e.add(offset)
                val right = c.add(offset)
                val tint = blend(dark, sharp, .51 + .47 * sin(angle * 3.2))
                panel(left, right, right.lerp(b.add(offset), .07), left.lerp(a.add(offset), .031), tint, lit)
                val fork = left.lerp(right, .34).subtract(up.scale(.45))
                val root = a.add(offset).lerp(b.add(offset), .65)
                panel(left, fork, root, fork.add(across.scale(.18)), basalt, dark)
            }
        }
    }

    fun spike(root: Vec3, tip: Vec3, width: Double, color: Int, light: Int, bevel: Double = .21) {
        val axis = tip.subtract(root)
        val right = Vec3(-axis.y, axis.x, 0.0).normalize().scale(width)
        val normal = axis.cross(right).normalize().scale(width * .68)
        val foot = root.lerp(tip, bevel)
        val front = foot.subtract(normal)
        val rear = foot.add(normal)
        val left = foot.subtract(right)
        val side = foot.add(right)
        val mid = blend(color, light, .35)
        panel(root, left, front, front, color, mid)
        panel(root, front, side, side, color, light)
        panel(left, front, tip, tip, mid, color)
        panel(front, side, tip, tip, light, mid)
        panel(left, root, side, rear, color)
        panel(left, tip, side, rear, color)
    }
}

internal fun Vec3.effectVec() = EffectVec(x, y, z)
private fun tintWithAlpha(rgb: Int, alpha: Int = 255) = (rgb and 0xffffff) or (alpha shl 24)

internal class CanvasMesh(
    private val canvas: ProceduralCanvas,
    override val pixelSamples: Boolean,
    private val field: Field,
    private val age: Double,
    override val spacing: Double,
    override val crowded: Boolean,
    val eye: EffectVec,
    val glass: Boolean,
    opacity: Double = 1.0,
) : SpellMesh, EclipseLight {
    private val alpha = (255 * opacity).toInt().coerceIn(0, 255)
    private fun argb(rgb: Int) = tintWithAlpha(rgb, alpha)
    private val grainPitch = field.pitch(glass)
    private var face = 0
    private val shed = pixelSamples && (field == Field.IRIS || field == Field.SKY)
    private val impulse = when {
        !shed -> .0
        field == Field.SKY -> 1 - ease((age - 40) / 32)
        else -> maxOf(pulse(SpellTiming.CUT), pulse(SpellTiming.FOLD), pulse(SpellTiming.CLOSE))
    }

    private fun pulse(at: Int): Double {
        val t = ((age - at) / 13).coerceIn(.0, 1.0)
        return 4 * t * (1 - t)
    }

    override fun panel(first: Vec3, second: Vec3, third: Vec3, fourth: Vec3, tint: Int, end: Int) {
        val grains = pixelSamples && field != Field.ECLIPSE
        val front = argb(if (grains) contrast(tint) else tint)
        val back = argb(if (grains) contrast(end) else end)
        canvas.quad(first.effectVec(), second.effectVec(), third.effectVec(), fourth.effectVec(), front, front, back, back)
        // PD owns the projection grid. Bind stray sparks to the moving facets instead of rasterizing twice.
        if (shed && ++face % 13 == 0) {
            val phase = face * 2.399963 + age * .113
            val p = first.lerp(third, .5)
            val room = if (field == Field.IRIS) ease((p.y * Manifestation.VERTICAL_SCALE + 11.7) / 4) else 1.0
            val drift = (1.25 + 6 * impulse) * grainPitch * room
            val dy = drift * cos(phase)
            val tint = if (glass) {
                if (face % 2 == 0) 0x6beaff else 0xffce50
            } else if (face % 2 == 0) 0xffe7b6 else 0xffb648
            grain(p.x + drift * sin(phase), p.y + dy, p.z + drift * sin(phase * .7),
                grainPitch * (.43 + .19 * sin(phase)) * room, tint)
        }
    }

    fun orbitGrains(points: List<EffectVec>, color: Int, highlight: Int, scale: Double) {
        val pitch = grainPitch * spacing
        canvas.pathPoints(ProceduralPath.polyline(points, closed = true), pitch, 640, 1.0,
            { t -> pitch * (.43 + .08 * sin(6 * Math.PI * t - age * .23)) * kotlin.math.sqrt(scale) },
            { t -> argb(blend(color, highlight, .5 + .5 * cos(6 * Math.PI * t))) })
    }

    fun line(a: Vec3, b: Vec3, width: Double, tint: Int, tip: Double = width, end: Int = tint) {
        canvas.line(a.effectVec(), b.effectVec(), width, argb(tint), tip, argb(end))
    }

    fun grain(x: Double, y: Double, z: Double, size: Double, color: Int) {
        if (size >= .028) canvas.point(x, y, z, size, argb(color))
    }

    override fun block(center: Vec3, size: Double, angle: Double, dark: Int, lit: Int) {
        if (!pixelSamples) {
            if (!crowded || size >= .22) return super.block(center, size, angle, dark, lit)
            // Small chips keep their lit edge and rotation with just one bevel.
            val across = Vec3(cos(angle), sin(angle), .26).scale(size)
            val up = Vec3(-across.y, across.x, .0)
            panel(center.subtract(across), center.subtract(up), center.add(across), center.add(up), dark, lit)
            return
        }
        if (size < .018) return
        if (size > .17 && !crowded) return super.block(center, size, angle, dark, lit)
        canvas.point(center.x, center.y, center.z, size * 1.52, argb(dark))
        canvas.point(center.x + cos(angle) * size * .73, center.y + size * (.64 + .31 * sin(angle)),
            center.z, size * .74, argb(lit))
    }

    private fun contrast(tint: Int): Int {
        val red = tint shr 16 and 255
        val green = tint shr 8 and 255
        val blue = tint and 255
        val mean = (red + green + blue) / 3
        fun channel(v: Int) = (v + (v - mean) / 2).coerceIn(0, 255)
        return (channel(red) shl 16) or (channel(green) shl 8) or channel(blue)
    }

    override fun grain(point: Vec3, size: Double, color: Int) {
        val diameter = if (pixelSamples) size * 1.58 * kotlin.math.sqrt(spacing) else size
        canvas.point(point.x, point.y, point.z, diameter, argb(color))
    }

    override fun glow(a: Vec3, b: Vec3, c: Vec3, d: Vec3, tint: Int, from: Double, to: Double) {
        val hot = (from * 255).toInt().coerceIn(0, 255)
        val cold = (to * 255).toInt().coerceIn(0, 255)
        if (hot + cold == 0) return
        val front = tintWithAlpha(tint, hot)
        val back = tintWithAlpha(tint, cold)
        canvas.quad(a.effectVec(), b.effectVec(), c.effectVec(), d.effectVec(), front, front, back, back)
    }
}
