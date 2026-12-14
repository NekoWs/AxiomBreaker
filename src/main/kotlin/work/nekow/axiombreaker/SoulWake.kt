package work.nekow.axiombreaker

import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** Trails stay between the mud and the captive. The final shards originate
 * from the last intact silhouette, even after the entity has been removed. */
internal class SoulWake(private val c: ProceduralCanvas, private val t: Double) {
    fun draw(body: Captive, detail: Int) {
        val spirit = Spirit(body, t)
        val depth = body.width.coerceIn(.55, 3.2)
        val height = body.height.coerceIn(.78, 5.5)
        val at = body.brokenAt
        if (at != null && t >= at) {
            val age = t - at
            if (age < 18) shatter(Spirit(body, at), age, depth, height, detail)
            return
        }
        if (spirit.alpha <= .001) return
        val p = body.bed
        val glow = spirit.alpha * (.72 + .23 * spirit.pressure)
        val waist = (spirit.lift + height * spirit.height * .53).coerceAtLeast(.15)
        val heart = p.add(spirit.sway, waist, .0)
        val hue = spirit.hue
        val pulse = depth * (.27 + .07 * sin(.71 * t))
        c.line(heart.add(.0, -pulse, .0), heart, .0, 0, pulse, ink(hue, glow * .44))
        c.line(heart, heart.add(.0, pulse, .0), pulse, ink(hue, glow * .44), .0, 0)
        c.line(p.add(.0, .17, .0), heart, depth * .12, ink(hue, glow * .1),
            depth * .71, ink(hue, glow * .4))
        if (detail == 0) return
        val n = if (detail == 2) 5 else 3
        val segments = if (detail == 2) 10 else 6
        val crown = max(.23, spirit.lift + height * spirit.height)
        for (i in 0 until n) {
            val a = body.seed + 2 * PI * i / n + t * .105
            val speed = salt(body.id + i * 11)
            val breath = .5 + .5 * sin(t * .37 + i * 3.2)
            val top = crown * (.68 + .31 * speed + .14 * breath)
            var last = p.add(.0, .14, .0)
            var w = .0
            for (j in 1..segments) {
                val v = j.toDouble() / segments
                val r = depth * (.21 + .71 * sin(PI * v)) * (1 - .33 * spirit.pressure)
                val theta = a + v * (5 + 1.7 * sin(.16 * t + a))
                val next = p.add(spirit.sway * v + r * cos(theta), .14 + v * top, r * sin(theta))
                val band = sin(PI * v) * (.032 + .043 * breath)
                val edge = ink(hue, glow * (.27 + .46 * breath))
                c.line(last, next, w, edge, band, edge)
                if ((j + i) % 4 == 0) c.dust(next, band * 1.93, ink(hue, glow))
                w = band
                last = next
            }
        }
    }

    private fun shatter(soul: Spirit, elapsed: Double, depth: Double, height: Double, detail: Int) {
        val body = soul.body
        val p = body.bed
        val n = when (detail) { 2 -> 46; 1 -> 18; else -> 5 }
        for (i in 0 until n) {
            val seed = i * 53 + body.id
            val h = salt(seed)
            val v = ((elapsed - (1 - h) * 2) / (7 + 8 * salt(seed + 15))).coerceIn(.0, 1.0)
            if (v >= 1) continue
            val fall = v * v
            val a = i * 2.39996 + body.seed + 3 * fall
            val r = (.23 + .61 * salt(seed + 71)) * depth * (1 - ease(v))
            val y = .15 + (soul.lift + height * soul.height * h) * (1 - fall)
            val q = p.add(r * cos(a) + soul.sway * (1 - v), y, r * sin(a))
            val w = (.03 + .114 * salt(seed + 13)) * (1 - v)
            val edge = Vec3(w * cos(a + 1.23), w * .58, w * sin(a + 1.23))
            val tail = Vec3(-.6 * r * sin(a), w * 2 + .56 * v, .6 * r * cos(a))
            val color = ink(blend(0xffefba, 0x68b89c, v), 1 - fall)
            c.triangle(q.subtract(edge), q.add(edge), q.add(tail), color, color, ink(0xfab761, .25 * (1 - v)))
            if (i % 2 == 0) c.dust(q, .089 * (1 - v), color)
        }
        val breath = 1 - ease(elapsed / 18)
        val finalPoint = p.add(.0, .18 + .53 * breath, .0)
        val white = ink(0xffefba, breath)
        for (axis in listOf(Vec3(.0, .56, .0), Vec3(.39, .0, .0))) {
            val tip = axis.scale(breath)
            c.line(finalPoint.subtract(tip), finalPoint, .0, 0, .115 * breath, white)
            c.line(finalPoint, finalPoint.add(tip), .115 * breath, white, .0, 0)
        }
    }
}
