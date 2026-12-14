package work.nekow.axiombreaker

import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** The violence stays at ground level. Each set of arms grows from a
 * separate patch of mud, winds around its captive and pulls it under. */
internal class GazeImpact(
    private val m: GazeMotion, private val ground: SealFloor, private val targets: List<Captive>,
    private val view: Vec3, private val lean: Boolean, private val full: Boolean
) {
    private val t = m.age
    private val lift = m.phase(80, 157)
    private val tide = 1 - m.phase(GazeTiming.VERDICT, 370)
    private val lastBreath = m.wide * (1 - m.extinguish)

    private fun bed(a: Double, r: Double, y: Double = .0): Vec3 {
        val x = r * cos(a)
        val z = r * sin(a)
        return Vec3(x, ground.heightAt(x, z) + y + .16, z)
    }

    fun draw(c: ProceduralCanvas) {
        rain(c)
        if (lift == .0 || tide == .0) return
        val limit = if (lean) 12 else if (full) 32 else 18
        for (index in 0 until minOf(if (full) 96 else 48, targets.size)) {
            val victim = targets[index]
            if (index >= limit) {
                minor(c, victim)
                continue
            }
            pool(c, victim, index)
            if (m.age !in GazeTiming.ROOT.toDouble()..254.0) continue
            val count = when {
                index == 0 -> if (lean) 2 else 3
                lean || index >= 18 -> 1
                else -> 2
            }
            repeat(count) { coil(c, victim, index, it) }
        }
    }

    // Beyond the detailed budget each body still has a local puddle and
    // a single hooked root. Never draw a fictitious catch on an empty mark.
    private fun minor(c: ProceduralCanvas, body: Captive) {
        val p = body.bed.add(.0, .13, .0)
        val w = lift * tide * body.width.coerceIn(.67, 2.0)
        c.line(p.add(-w, .0, .0), p.add(w, .0, .0), .26 * w, ink(0x0a2223))
        val f = ease((t - body.grip) / 21) * (1 - m.sink)
        if (f <= .0) return
        val elbow = p.add(.64 * w, (body.gap + .71 * body.height) * f, .0)
        c.line(p.add(1.2 * w, .0, .0), elbow, .34 * w, ink(0x020408), .21 * w, ink(0x41635a))
        c.line(elbow, p.add(.0, (body.gap + body.height * .44) * f, -.26 * w), .21 * w, ink(0x20403a), .0, ink(0x8c6b47))
    }

    // Black, pitched whirlpools. The last bulge rises where a head went
    // under. The last bubbles break as the verdict falls.
    private fun pool(c: ProceduralCanvas, body: Captive, index: Int) {
        val p = body.bed.add(.0, .104, .0)
        val seed = salt(body.id + 51)
        val weight = lift * tide * ease((t - body.joined) / 9)
        val r = (.94 + .83 * body.width.coerceAtMost(4.0)) * weight * (if (index == 0) 1.58 else 1.0)
        val surge = m.beat(225, 8) * .30 + m.beat(245, 10) * .47 + m.drain * .53 +
            .16 * m.beat(352, 9)
        val wave = (.13 + surge + .18 * lastBreath + .046 * sin(.23 * t + seed)) * weight
        val spin = 6 * seed + t * .103
        val steps = if (lean) 8 else if (index == 0) 36 else if (full && index < 18) 16 else 10
        val void = ink(0x020709)
        val glow = blend(0x7bb9a7, 0xf1cc89, .46 * m.pressure + .54 * lastBreath)
        fun edge(a: Double, outer: Boolean): Vec3 {
            val h = .51 + .28 * cos(3 * a + spin) + .21 * sin(7 * a - spin)
            val d = r * (if (outer) 1.15 + .34 * h else .38 + .28 * h)
            return p.add(d * cos(a), if (outer) -.091 else wave * h, d * sin(a))
        }
        var q = edge(.0, false)
        var b = edge(.0, true)
        for (i in 1..steps) {
            val a = 2 * PI * i / steps
            val next = edge(a, false)
            val outer = edge(a, true)
            val k = (.5 + .5 * cos(4 * a + spin)).pow(3)
            val lip = ink(blend(0x061011, glow, .13 + .39 * k + surge * .57))
            c.triangle(p, q, next, void, void, ink(0x091315))
            c.quad(q, next, outer, b, lip, ink(0x122120), void, void)
            if (k > .38) c.line(q, next, (.042 + .116 * surge) * weight, ink(glow))
            q = next
            b = outer
        }
        if (surge > .01 && !lean && index < 18) {
            // Torn mud follows the two pulls in short, curved sheets, leaving
            // a dark thread hanging between each heavy bead and the rim.
            val n = if (index == 0) 23 else if (full) 10 else 5
            repeat(n) { j ->
                val a = j * 2.39996 + seed * 23
                val k = salt(73 * j + body.id)
                val radial = Vec3(cos(a), .0, sin(a)).scale(r)
                val root = p.add(radial.scale(.40 + .16 * k))
                val h = surge * (.66 + 4 * k)
                val q = root.add(radial.scale(.12 * k)).add(.0, .72 * h, .0)
                val tip = q.add(radial.scale(.24 * k)).add(.0, .28 * h, .0)
                c.line(root, q, .41 * surge, ink(0x30433a), .18 * surge, void)
                c.line(q, tip, .18 * surge, void, .0, ink(glow))
                c.dust(tip, .46 * surge, ink(0x132626))
                c.dust(tip.add(.0, surge * .18, .0), .21 * surge, ink(glow))
            }
        }
        if (m.sink == .0 || m.extinguish >= 1) return
        val count = if (index == 0) 25 else if (lean) 3 else 7
        repeat(count) { i ->
            val phase = (salt(i * 51 + body.id) + t * .041) % 1
            val a = i * 2.39996 + spin
            val d = r * (.23 + .52 * salt(i * 71 + body.id))
            val h = sin(PI * phase) * (.23 + 2.4 * surge + .69 * lastBreath) * m.sink
            val pos = p.add(cos(a) * d, h, sin(a) * d)
            val w = (.09 + .19 * salt(i + 18)) * m.sink * (1 - m.extinguish)
            c.dust(pos, w, ink(0x091314))
            c.dust(pos.add(.0, w * .38, .0), w * .33, ink(glow))
        }
    }

    private fun coil(c: ProceduralCanvas, body: Captive, index: Int, arm: Int) {
        val id = body.id * 37 + arm
        val k = salt(id)
        val lead = index == 0
        val ankle = arm == 0
        val back = arm == 2
        val seed = (if (ankle) .08 else if (back) 1.55 else 3.04) + (k - .5) * .5
        val launch = body.grip + if (ankle) .0 else if (back) 13.0 else 6.0
        val reach = ease((t - launch) / (if (back) 13 else 18))
        val seize = ease((t - launch - 7) / (if (back) 9 else 15))
        val recoil = 1 - m.phase(if (ankle) 218 else 237, GazeTiming.DRAIN)
        if (reach * recoil <= .001) return
        val base = body.bed
        val girth = body.width.coerceIn(.56, 4.1)
        val length = (if (lead) 2.7 else 1.07) + girth * (.74 + .6 * k)
        val hug = girth * (.58 + .06 * k)
        val direction = if (ankle) 1 else -1
        val top = body.gap + body.height * (if (ankle) .29 else if (back) .75 else .52 + .1 * k)
        val width = (if (lead) .77 else .5) * (.58 + girth * .39) * reach * recoil
        val crest = (if (ankle) 1.10 else if (lead) 3.13 else 1.74) + .95 * k + girth * .57
        val motion = t * (.082 + .062 * k) + 15 * k
        val sink = body.descent(m.sink)

        // A muscular arch grows first. Its free end coils inwards while the
        // planted root stays in place. Retraction follows the body's two tugs.
        fun center(u: Double): Vec3 {
            val inward = ease((u - .09) / .53)
            val wrap = ease((u - .54) / .46)
            val arc = sin(PI * u)
            val wriggle = .25 * sin(8 * u + motion) * arc
            val angle = seed + direction * (.68 * sin(PI * inward) + wriggle +
                1.26 * u * (1 - seize) + (if (back) 5.5 else 7.1) * seize * wrap)
            val free = length * (1 - .41 * u) + .76 * arc * sin(5 * u + motion)
            val grip = length * (1 - inward) + hug * inward
            val r = free + (grip - free) * seize
            val reachUp = crest * sin(2.34 * u) + u * .93 * cos(7 * u + motion) - .19
            // The heel buckles below the shoulder. The last half-turn rides
            // down with the ribs so it still grips when only the head is visible.
            val elbow = sin(PI * inward) * (.51 + .32 * sin(motion + u * 4) + if (back) 1.3 else if (ankle) .0 else .58)
            val pull = (top - sink - .18 * body.height * (1 - wrap)) * inward +
                (1 - m.sink) * elbow - (.26 + .48 * m.sink) * (1 - inward)
            val h = (reachUp + (pull - reachUp) * seize) * recoil
            return base.add(r * cos(angle) + body.sway(t) * inward * seize, h, r * sin(angle))
        }
        val detailed = (lead && !lean) || (full && index < 4)
        val n = if (detailed) (if (lead) 32 else 23) else if (lean) 9 else 16
        var p = center(.0)
        var previous = width
        val sheen = .5 + .22 * sin(motion) + .29 * m.tug
        val edge = ink(blend(if (arm % 2 == 0) 0x5b9f92 else 0xbf8a51, 0xffebab, .68 * sheen))
        val flesh = ink(blend(0x163a38, 0x43756a, sheen))
        val inkBlack = ink(0x03040a)
        var normal = Vec3(cos(seed), .0, sin(seed))
        var rim = p.add(normal.scale(width * .47))
        var belly = p.add(normal.scale(-width * .47))
        var oldSpine = p.add(.0, .0, .44 * width)
        var oldUnder = p.add(.0, .0, -.44 * width)
        for (j in 1..n) {
            val v = j.toDouble() / n
            val u = v * reach
            val q = center(u)
            val size = width * (.97 - .64 * v) * (1 - ease((v - .9) * 10)) * (.97 + .1 * sin(33 * u - motion))
            if (detailed) {
                val tangent = q.subtract(p).normalize()
                val transverse = tangent.cross(normal).normalize()
                normal = transverse.cross(tangent).normalize()
                val r = q.add(normal.scale(.47 * size))
                val b = q.add(normal.scale(-.47 * size))
                val spine = q.add(transverse.scale(size * .44))
                val under = q.add(transverse.scale(-size * .44))
                c.quad(rim, r, spine, oldSpine, flesh, flesh, inkBlack, inkBlack)
                c.quad(belly, b, spine, oldSpine, ink(0x572328), inkBlack, inkBlack, inkBlack)
                c.quad(belly, b, under, oldUnder, inkBlack, ink(0x351521), inkBlack, inkBlack)
                c.quad(rim, r, under, oldUnder, flesh, ink(0x173127), inkBlack, inkBlack)
                c.line(rim, r, size * .12, edge)
                if (j % 2 == 0) {
                    c.dust(b, .38 * size, ink(0xb57453))
                    c.dust(b.add(normal.scale(-.09 * size)), .23 * size, ink(0x240d16))
                }
                oldSpine = spine
                oldUnder = under
                rim = r
                belly = b
            } else {
                c.line(p, q, previous, inkBlack, size, flesh)
                if (!lean || j % 3 == 0) {
                    val offset = Vec3(-.13, .14, -.18)
                    c.line(p.add(offset.scale(previous)), q.add(offset.scale(size)), .09 * size, edge)
                }
            }
            p = q
            previous = size
        }
    }

    // Rain rises in a rotating column and slows to a drift. When the heart
    // stops the suspended drops accelerate back to their own patch of ground.
    private fun rain(c: ProceduralCanvas) {
        val intensity = m.phase(40, 79) * (1 - m.phase(347, 356))
        if (intensity <= .0) return
        repeat(if (lean) 101 else if (full) 468 else 152) { i ->
            val k = salt(i * 3 + 56)
            val a = i * 2.39996 + t * (.002 + .009 * k)
            val r = 1 + 21 * sqrt(k)
            val progress = (salt(i + 167) + t * (.009 + .014 * salt(i + 612))) % 1
            val fall = ((m.age - GazeTiming.VERDICT) / (9 + 12 * k)).coerceIn(.0, 1.0)
            val h = progress * (7 + 11 * salt(i + 313)) * (1 - fall * fall)
            val weight = sin(PI * progress) * intensity * (1 - fall) * (1 - .86 * m.hush)
            val w = (.04 + .077 * salt(i + 4)) * weight
            val b = a + progress * (.12 + .53 * m.pressure)
            val head = bed(b, r, h)
            val hue = if (i % 7 == 0) 0xefbd76 else if (i % 3 == 0) 0x619a87 else 0x325452
            val tail = (.19 + .94 * k) * (1 - .54 * m.stare) * (1 - 3.4 * fall)
            c.line(head.add(.16 * tail * sin(b), -tail, -.16 * tail * cos(b)), head, .0, ink(0x11101c), w * .61, ink(hue))
            c.dust(head, w, ink(if (i % 5 == 0) 0xe9cf93 else 0x86b7a3))
        }
    }

    fun light(c: ProceduralCanvas) {
        if (m.veil > .0 && targets.isNotEmpty()) {
            val n = if (lean) 3 else if (full) 12 else 6
            for (i in 0 until minOf(n, targets.size)) footlight(c, targets[i], i == 0)
        }
        if (t >= GazeTiming.DRAIN && targets.isNotEmpty()) {
            val wake = SoulWake(c, t)
            val limit = if (lean) 3 else if (full) 16 else 7
            for (i in 0 until minOf(targets.size, if (lean) 32 else 96)) {
                wake.draw(targets[i], if (full && i < 4) 2 else if (i < limit) 1 else 0)
            }
        }
        if (m.age < GazeTiming.HUSH) {
            for (i in 0..2) {
                val u = (m.age - 19 - 10 * i) / 49
                if (u in .0..1.0) ripple(c, u, 9 - 1.5 * i)
            }
        }
        if (m.age < GazeTiming.RELEASE) return
        val fall = m.phase(GazeTiming.RELEASE, GazeTiming.ECHO)
        val head = bed(.0, .0, 9 * (1 - fall * fall))
        c.line(head, head.add(.0, .85, .0), .14 * (1 - ease(m.age - GazeTiming.ECHO)), ink(0xfdd483), .0, 0)
        if (m.age > GazeTiming.ECHO) ripple(c, (m.age - GazeTiming.ECHO) / (GazeTiming.END - GazeTiming.ECHO), 5.2)
    }

    // Rake a little light through the spray behind each captive. The
    // opaque body masks the centre, leaving lit mist along its silhouette.
    private fun footlight(c: ProceduralCanvas, body: Captive, lead: Boolean) {
        val anchor = body.bed
        val fade = ease((t - body.joined) / 14) * (1 - m.phase(GazeTiming.VERDICT, 355))
        val power = m.veil * fade * (.55 + .68 * m.groundLight) * (if (lead) 1.0 else .59)
        if (power < .01) return
        val dir = Vec3(view.x - anchor.x, .0, view.z - anchor.z).normalize()
        val right = Vec3(dir.z, .0, -dir.x)
        val w = body.width.coerceIn(.64, 2.7)
        val h = body.height.coerceIn(.9, 4.1)
        val height = body.gap * (1 - m.sink) + h * (.58 - .36 * m.sink) +
            1.32 * m.phase(254, 271) * (1 - m.phase(278, 334))
        val center = anchor.add(dir.scale(-w - .54)).add(body.sway(t), height, .0)
        val light = blend(0x78cfc3, 0xffcb78, .68 * m.groundFocus + .28 * m.strain - .68 * m.sink * (1 - m.wide))
        val n = if (lead && full) 23 else if (lean) 7 else 11
        val radius = w * .65 + (if (lead) 1.84 else .93) + .36 * m.tug
        c.surface(n, 3, { u, v ->
            val a = 2 * PI * u
            val r = v * (1 + .086 * sin(5 * a + t * .092 + body.seed))
            center.add(right.scale(r * radius * cos(a))).add(.0, r * (.74 + h * .92) * sin(a), .0)
        }, { _, v -> ink(light, .63 * power * (1 - v).pow(2)) })
        if (!lead) return
        // Broken glints chase one another INTO the mud and reappear after
        // each pull, instead of a reflection leading away from the action.
        val spread = 1.2 + 3.1 * lift + .66 * m.tug
        val rim = 1.5 + .64 * w
        c.surface(n * 2, if (full) 5 else 3, { u, v ->
            val a = 2 * PI * u
            val r = .23 + v * spread * (1 + .11 * sin(7 * a - .071 * t))
            val x = anchor.x + r * cos(a)
            val z = anchor.z + r * sin(a)
            Vec3(x, ground.heightAt(x, z) + .13, z)
        }, { u, v ->
            val a = 2 * PI * u
            val glint = (.5 + .5 * sin(9 * a - t * .11 + 5 * v)).pow(3)
            val edge = exp(-2.9 * (v * spread - rim).pow(2))
            ink(light, power * (.43 + .64 * glint) * (.24 + edge * .49) * (1 - v * v))
        })
    }

    private fun ripple(c: ProceduralCanvas, f: Double, r: Double) {
        val radius = r * (1 - (1 - f).pow(2))
        val weight = sin(PI * f).coerceAtLeast(.0)
        val count = if (lean) 68 else 144
        var last = bed(.0, radius)
        for (i in 1..count) {
            val a = i * 2 * PI / count
            val q = bed(a, radius, .08 * sin(9 * a - f * 4))
            val hue = blend(0x29524e, 0xbda573, .25 + .38 * sin(5 * a + 8 * f))
            c.line(last, q, .135 * weight, ink(hue))
            c.dust(q.add(.0, .27 * salt(i) * weight, .0), .107 * weight, ink(hue))
            last = q
        }
    }

}
