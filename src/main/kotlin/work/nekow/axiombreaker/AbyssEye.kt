package work.nekow.axiombreaker

import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** A slice of a globe seen from below. The lid has its own fixed horizon.
 * The iris searches under it, then drops onto the axis through the mark. */
internal class AbyssEye(private val m: GazeMotion, private val lean: Boolean, private val full: Boolean) {
    private val t = m.age * .68
    private val presence = m.opening
    private val span = (86 + 38 * m.pressure) * m.fissure
    // Recede into the haze once the eye has been recognised. Leave enough
    // local contrast to read a black chasm at every distance.
    private val exposure = (.76 - .28 * m.groundFocus + .11 * m.shock + .079 * m.strain) *
        (1 - .33 * m.extinguish)
    private fun pigment(rgb: Int, light: Double = 1.0) =
        ink(blend(0x071013, rgb, exposure * light))
    private val twitch = floor(m.age * 1.42).toInt()
    private val dx = m.offset + .37 * (salt(twitch) - .5) * (1 - m.fix)
    private val dy = m.lift
    private val pulse = exp(-((m.age + 1.5) % 10 - 2.0).pow(2) * .62) * (1 - .76 * m.wide)
    private val yaw = .009 * t + .96 * m.pressure + .39 * m.sink + .27 * m.wide + .21 * m.strain
    private val radius = m.radius
    // The iris drinks in light as the prey sinks. At the end the sphincter
    // tightens to a needle while the fibres turn around the fixed axis.
    private val throat = .263 - .04 * pulse + .148 * m.sink - .221 * m.wide - .118 * m.strain + .084 * m.shock
    private val scale = radius / 8.9
    private val heat = (.25 * m.pressure + .46 * m.shock + .42 * m.sink + .22 * m.drain).coerceAtMost(1.0)
    private val pallor = (.16 * m.wide + .34 * m.strain) * (1 - .82 * m.extinguish)
    private fun at(x: Double, y: Double, z: Double) =
        m.pole.add(x, m.up.y * y - m.axis.y * z, m.up.z * y - m.axis.z * z)

    // The cornea bulges out of a far larger socket. At the temples the
    // surrounding skin curves back round the two sides of the field.
    private fun sag(x: Double, y: Double) = .0027 * y * y + .0015 * x * x - .000000124 * x.pow(4)

    fun draw(c: ProceduralCanvas) {
        sclera(c)
        if (presence > .012) {
            nerves(c)
            iris(c)
            mantle(c)
        }
    }

    // A tapered slit and a circular limbus share an angular parameter. Adjacent
    // fibres twist by different amounts, but always meet the same moving lip.
    private fun fibre(a: Double, r: Double, lift: Double = .0): Vec3 {
        val bulge = 4 * r * (1 - r)
        val phase = a - yaw
        val twist = a + bulge * (.11 * sin(3 * phase + r * 4) + .027 * cos(17 * phase - r * 6) +
            (.046 + .17 * m.pressure - .16 * m.wide))
        val x = cos(twist)
        val y = sin(twist)
        val slit = throat * x * sqrt(abs(x))
        val insideX = slit
        val insideY = y * (.77 - .029 * pulse + .078 * m.wide)
        val edge = 1 + .018 * sin(11 * phase) + .01 * sin(27 * phase + t * .13)
        val u = radius * (insideX * (1 - r) + x * r * edge)
        val v = radius * (insideY * (1 - r) + y * r * edge)
        val z = scale * (.81 * (u * u + v * v) / (radius * radius) + .10 * (1 - ease(r * 4)) -
            .064 * bulge * sin(7 * phase + 3 * r) - lift * .59)
        // The iris keeps its shape behind a moving lid instead of shrinking
        // to a pancake. Roll covered fibres into the back of the socket.
        val xPos = u + dx
        if (presence >= 1.0 && abs(v + dy) < .76 * radius) return at(xPos, v + dy, z)
        val limit = xPos.coerceIn(-span, span)
        val yPos = (v + dy).coerceIn(lid(limit, -1), lid(limit, 1))
        return at(xPos, yPos, z + min(5.0, abs(v + dy - yPos)))
    }

    fun reflection(a: Double, r: Double) = fibre(a, r)

    // A few broad, translucent filaments give the cornea a moist reflection.
    // The glint travels across the turning fibres in the opposite direction.
    fun glints(c: ProceduralCanvas) {
        if (presence <= .012) return
        val n = if (lean) 38 else if (full) 138 else 77
        // The advancing pallor stops at the wet inner lip of the iris.
        if (full && presence > .18) {
            c.surface(89, 4, { u, v ->
                fibre(2 * PI * u, v * .86, .34)
            }, { u, v ->
                val a = 2 * PI * u
                val caustic = (.5 + .5 * sin(4 * a - 3 * yaw + 2 * v)).pow(3)
                val intensity = (.105 + .23 * caustic + .12 * m.shock) * (1 - v).pow(2) * exposure
                ink(blend(blend(0xffb350, 0xd04319, v), 0xfff4c5, pallor), intensity * presence * (1 - .35 * pallor))
            })
        }
        repeat(n) { i ->
            val a = i * 2 * PI / n
            val gleam = (.5 + .5 * cos(3 * a + .74 * yaw)).pow(5)
            val strength = (.11 + .43 * gleam + .19 * heat) * exposure * presence * (.35 + salt(i + 15) * .65) * (1 - .38 * pallor)
            val hue = blend(if (i % 3 == 0) 0xffe29a else 0xbd692e, 0xfffbc3, pallor)
            val p = fibre(a, .023, .18)
            val q = fibre(a, .31, .16)
            c.line(p, q, .22 * scale, ink(hue, strength), .39 * scale, 0)
            if (gleam > .53) {
                val b = a + 2 * PI / n
                val r = .81 + .027 * sin(9 * a + yaw)
                c.line(fibre(a, r, .14), fibre(b, r, .14), .064 * scale, ink(0xebe4ae, strength * exposure))
            }
        }
    }

    private fun iris(c: ProceduralCanvas) {
        val bands = if (lean) 54 else if (full) 171 else 94
        val steps = doubleArrayOf(.0, .036, .13, .33, .57, .79, .94, 1.0)
        val tones = intArrayOf(0x2e0b05, 0xffdc96, 0xbb894e, 0x84603d, 0x514738, 0x254643, 0x0c1e21, 0x020406)
        val n = if (lean) 90 else if (full) 315 else 164
        val width = scale * sqrt(min(1.0, presence)) * (if (lean) 1.43 else 1.0)
        val pit = at(dx, dy * presence, 8.6 + .32 * radius)
        for (i in 0 until bands) {
            val a = 2 * PI * i / bands
            val b = 2 * PI * (i + 1) / bands
            val shade = (.57 + .4 * salt(i + 53)) *
                (.83 + .12 * cos(11 * a - yaw) + .06 * sin(6 * a - t * .021))
            val red = (.08 + .24 * sin(8 * a - yaw * 3) + .44 * heat).coerceIn(.0, 1.0)
            var p = fibre(a, .0)
            var q = fibre(b, .0)
            val black = ink(0x000001)
            // Deliberately deep walls. From the side a dwindling cord of embers
            // disappears behind the near lip, leaving no front-facing black decal.
            c.triangle(p, q, pit, ink(0x0c0406), ink(0x0c0406), black)
            for (j in 1..3) {
                val f = j * .082
                val light = .36 + .41 * sin(9 * a + 6 * yaw + j * 4) + .23 * cos(17 * a - 9 * yaw)
                if (light > .44) {
                    val ember = blend(0x080408, 0x7b3923, light * (1 - 3 * f))
                    c.line(p.lerp(pit, f), q.lerp(pit, f), .024 * width, ink(ember))
                }
            }
            for (j in 1..3) {
                val u = (j + (t * .27 + salt(i)) % 1) / 4
                c.dust(p.lerp(pit, u), width * (.022 + .092 * salt(j + 37 * i)),
                    ink(if (i % 11 == 0) blend(0x71311f, 0x000000, ease(3 * u)) else 0x000001))
            }
            var last = pigment(tones[0])
            for (j in 1..steps.lastIndex) {
                val s = fibre(a, steps[j])
                val e = fibre(b, steps[j])
                val base = blend(tones[j], if (j == 1) 0xffc266 else if (j < 5) 0x973723 else 0x4c1419, red)
                val ivory = when (j) {
                    1 -> 0xfff9ca
                    2 -> 0xe5cf91
                    3 -> 0xd6ae75
                    4 -> 0x9c723b
                    else -> base
                }
                val tint = pigment(blend(base, ivory, pallor), shade * if (j == 1) 1.22 else 1.0)
                c.quad(p, q, e, s, last, last, tint, tint)
                p = s
                q = e
                last = tint
            }
        }

        // Three populations: hot, short sphincter fibres, long bronze radial
        // muscles, and broken blue-green threads twisting against the muscles.
        repeat(n) { i ->
            val k = salt(i + 370)
            val long = i % 3 == 0
            val outer = i % 3 == 1
            val a = 2 * PI * (i + .71 * k) / n + yaw * (if (outer) -.47 else 1.0)
            val birth = if (outer) .38 + .28 * k else .006 + .08 * k
            val end = when {
                outer -> .98 + .075 * salt(i + 120)
                long -> .64 + .33 * salt(i + 402)
                else -> .12 + .42 * salt(i + 260)
            }
            val bright = when {
                i % 7 == 0 -> 0xd46543
                outer -> if (i % 2 == 0) 0x78a99a else 0x976239
                long -> 0xeac980
                else -> 0xffefa7
            }
            val tint = blend(0x50201a, bright, .4 + .69 * salt(i + 111))
            val thread = width * (.035 + .091 * k)
            val count = if (lean) 4 else if (full) 8 else 6
            var prev = fibre(a, birth, .074)
            var w = .013 * width
            var color = pigment(0x4d2016)
            for (j in 1..count) {
                val f = j.toDouble() / count
                val r = birth + f * (end - birth)
                val ripple = salt(127 * i + j)
                val b = a + .016 * sin(f * 9 + 31 * k) + .012 * ripple
                val p = fibre(b, r, .062 + .084 * ripple)
                val next = thread * (.3 + ripple) * sin(PI * f)
                val tip = pigment(blend(0x1a1115, tint, (.44 + .6 * ripple) * (1 - ease((f - .67) * 3))))
                c.line(prev, p, w, color, next, tip)
                if (j % (if (full) 2 else 3) == 0) {
                    val mote = fibre(b + .031 * (ripple - .5), r, .17 + .15 * ripple)
                    c.dust(mote, width * (.014 + .044 * k), pigment(if (j % 3 == 0) bright else tint, 1.23))
                }
                prev = p
                color = tip
                w = next
            }
        }
        // Concentric ridges are interrupted. Their staggered highlights slide
        // over the radial weave, leaving a ragged, luminous edge at the chasm.
        for (ring in 0..3) {
            val r = when (ring) { 0 -> .014; 1 -> .137; 2 -> .64; else -> .953 }
            val light = when (ring) { 0 -> 0xf5d18b; 1 -> 0xc25b36; 2 -> 0xb59253; else -> 0x609283 }
            fun arc(a: Double) = fibre(a, r + .011 * sin(19 * a + yaw * 7), .157)
            var prev = arc(.0)
            for (i in 1..bands) {
                val a = i * 2 * PI / bands
                val p = arc(a)
                val strength = .52 + .43 * sin(8 * a + yaw * (3 - ring * 2)) + .22 * sin(23 * a)
                if (strength > .25 || ring == 0) c.line(prev, p, width * (.022 + .045 * abs(strength)),
                    pigment(blend(0x482018, light, strength)))
                prev = p
            }
        }
    }

    private fun lid(x: Double, side: Int): Double {
        val f = x / span
        val edge = (1 - f * f).coerceAtLeast(.0).pow(.82)
        val seam = m.fissure * (-5.1 * f * f + .26 * sin(.24 * x + .016 * t) + .12 * sin(.72 * x))
        val height = if (side > 0) m.radius * 1.26 else m.radius * 1.03
        return seam + side * presence * edge * (height + .38 * sin(.49 * x + side + .03 * t))
    }

    private fun sclera(c: ProceduralCanvas) {
        val n = if (lean) 38 else if (full) 128 else 80
        for (side in -1..1 step 2) {
            fun point(x: Double, j: Int): Vec3 {
                val y = lid(x, side)
                val taper = m.fissure * (1 - (x / span).pow(2)).coerceAtLeast(.0)
                val folds = presence * taper * (1.7 + .48 * cos(.29 * x + .04 * t) + .42 * sin(1.2 * x))
                // The cut starts as a thread, grows laterally, and only then
                // separates into two ridges. No rectangular mask outside the eye.
                val v = when (j) {
                    0 -> lid(x, 0)
                    1, 2 -> y
                    3 -> y + side * .27 * taper
                    4 -> y + side * folds
                    else -> y + side * folds * (1.3 + .18 * sin(1.7 * x))
                }
                val relief = when (j) {
                    0 -> 9.2 * presence
                    1 -> 2.9 * presence
                    2 -> -.96 * presence
                    3 -> -1.24 * presence
                    4 -> -.25 * presence
                    else -> .46 * presence
                }
                return at(x, v, sag(x, v) + relief)
            }
            fun tint(x: Double, j: Int): Int {
                val k = .46 + .23 * cos(x * 1.7 + side) + .28 * sin(x * 5.62)
                val rgb = when (j) {
                    0 -> 0x010204
                    1 -> 0x091116
                    2 -> blend(0x4e1f18, 0xc28753, k)
                    3 -> blend(0x10161d, 0x42655a, k)
                    4 -> 0x07090f
                    else -> 0x111823
                }
                return pigment(blend(0x07080f, rgb, presence))
            }
            for (i in 0 until n) {
                val x = span * (2.0 * i / n - 1)
                val b = x + 2 * span / n
                var p = point(x, 0)
                var q = point(b, 0)
                for (j in 1..5) {
                    val r = point(x, j)
                    val s = point(b, j)
                    c.quad(p, q, s, r, tint(x, j - 1), tint(b, j - 1), tint(b, j), tint(x, j))
                    p = r
                    q = s
                }
                val gold = pigment(blend(0xd0aa74, 0x694833, presence * (1 - m.shock)), 1 - .78 * m.shutter)
                c.line(point(x, 2), point(b, 2), .19 * m.fissure, gold)
            }
        }
    }

    // The upper lid is the underside of the cloud bank. Let its shadow
    // spread out in long folds rather than ending in a hard silhouette.
    fun squall(c: ProceduralCanvas) {
        val shadow = m.fissure * (1 - m.phase(353, 363))
        if (shadow <= .0) return
        val count = if (lean) 23 else if (full) 75 else 42
        for (side in -1..1 step 2) {
            fun edge(u: Double, f: Double): Vec3 {
                val x = span * u
                val y = lid(x, side)
                val root = at(x, y, sag(x, y) - .15)
                val curl = sin(5 * f + 11 * u + .035 * t)
                val length = if (side > 0) 23.0 else 3 + 10 * u * u
                return root.add(f * (36 * u + 4 * curl),
                    f * length * (side + .18 * curl), -f * (6 + 6 * cos(7 * u - .02 * t)))
            }
            fun shade(u: Double, f: Double): Int {
                val ripple = .5 + .27 * cos(17 * u - f * 7 + t * .018) + .22 * sin(42 * u + 5 * f)
                val light = ripple * sin(PI * f) * (.72 + .28 * m.pressure)
                val rgb = blend(0x070810, if (side > 0) 0x2a4747 else 0x261725, light)
                return ink(rgb, shadow * (1 - f * f) * ease((1 - abs(u)) * 5) * (.64 + .31 * ripple))
            }
            c.surface(count, 5, { a, b -> edge(2 * a - 1, b) }, { a, b -> shade(2 * a - 1, b) })
        }
    }

    private fun nerves(c: ProceduralCanvas) {
        val n = if (lean) 41 else if (full) 136 else 71
        repeat(n) { i ->
            val x = 2 * span * ((i + .4) / n - .5)
            val side = if (i % 2 == 0) -1 else 1
            val y = lid(x, side)
            val a = atan2(y - dy, x - dx)
            val reach = radius * (.98 + .18 * salt(3 * i))
            val k = salt(i + 932)
            val tint = if (i % 4 == 0) 0x488778 else if (i % 7 == 0) 0xb7824e else 0x963a28
            val start = pigment(blend(0x120e15, tint, .19 + .69 * k))
            var p = at(x, y, sag(x, y) - .36)
            var width = (.18 + .42 * k) * presence
            val segments = if (lean) 5 else if (full) 9 else 7
            for (j in 1..segments) {
                val u = j.toDouble() / segments
                val bend = sin(PI * u) * (1.12 * sin(6 * u + i * 5.3 + t * .08) + .77 * (salt(17 * i + j) - .5))
                val xx = x + u * (dx + reach * cos(a) - x) - bend * sin(a)
                val yy = y + u * ((dy + reach * sin(a)) * presence - y) + bend * cos(a) * presence
                val q = at(xx, yy, sag(xx, yy) - .32 + .29 * sin(i + 6 * u))
                val tip = (.19 + .42 * k) * presence * (1 - u) * (.6 + .46 * salt(i * 13 + j))
                c.line(p, q, width, start, tip, pigment(blend(tint, 0x10060f, u)))
                if (!lean && (j == 3 || j == 6)) {
                    val end = at(xx + side * k * 1.8, yy * .68, sag(xx, yy) + .1)
                    c.line(q, end, tip * .69, start, .0, ink(0x170916))
                }
                p = q
                width = tip
            }
        }
    }

    // Sheets of ink peel away from the two corners, curl down in gravity,
    // then catch in the updraft. Keep the centre clear above the victim.
    private fun mantle(c: ProceduralCanvas) {
        val count = if (lean) 4 else if (full) 15 else 8
        for (side in -1..1 step 2) repeat(count) { i ->
            val k = salt(143 * side + i)
            val x = side * min(13 + 47 * k, 57.0) * m.fissure
            val low = lid(x, -1)
            val root = at(x, low, sag(x, low))
            val length = presence * (3 + 11 * salt(i + 317))
            val phase = t * .063 + 19 * k
            fun strand(u: Double): Vec3 {
                val fall = length * (u + .24 * sin(PI * u))
                val pull = u * u * (3 + 6 * m.pressure)
                val drift = side * (6 * sin(5 * u + phase) * u - pull)
                return root.add(drift, -fall + 3 * u * u * sin(6 * u + phase), -u * (9 + 15 * k))
            }
            var p = root
            for (j in 1..16) {
                val u = j / 16.0
                val q = strand(u)
                val w = presence * (.63 + 2.47 * salt(i + 388)) * (1.04 - u)
                c.line(p, q, w, ink(0x050409), .9 * w, ink(0x0b0c11))
                val edge = Vec3(-side * .29 * w, .0, -.19 * w)
                c.line(p.add(edge), q.add(edge), w * .103, ink(if (i % 4 == 0) 0x82382c else 0x38685c))
                c.dust(q.add(.6 * sin(phase + j), -.56, .0), .16 * w, ink(0x2e433e))
                p = q
            }
        }
    }

}
