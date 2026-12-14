package work.nekow.axiombreaker.glass

import work.nekow.axiombreaker.CanvasMesh
import work.nekow.axiombreaker.Manifestation
import work.nekow.axiombreaker.SealFloor
import work.nekow.axiombreaker.SpellTiming
import work.nekow.axiombreaker.blend
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.focusScale
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** The two lips of one rent peel apart, curl into an iris, then turn edge-on. */
internal class Rupture(private val mesh: CanvasMesh) {
    private var viewScale = 1.0

    fun render(age: Double, distance: Double) {
        val motion = EclipseMotion(age)
        val cut = motion.cut
        val fold = motion.fold
        val close = motion.close
        viewScale = focusScale(distance)
        if (cut < -1) prison(motion)
        if (cut in -11.0..7.0) seed(cut)
        if (motion.fissure > .0) cleave(motion)
        if (EclipseMotion.onset(cut) > .0 && fold < 2) {
            for (side in -1..1 step 2) fault(cut, fold, side)
        }
        if (cut > 2 && close < 0) eclipse(motion)
        if (motion.petals > .0 && close < 0) iris(motion)
        if (close >= -2) finalStar(close)
    }

    // Rotate a tesseract in the XW and YZ planes before projecting it into
    // the world. Opposite cells swap depth, then all 32 edges flatten into
    // the same diagonal as the rent. No edge depends on the viewer's facing.
    private fun prison(m: EclipseMotion) {
        val t = m.age - SpellTiming.LIFT
        val enter = ease(t / 11)
        val fold = m.lock
        val light = enter * (1 - ease((m.cut + 4) / 3))
        if (light < .005) return
        val turn = .054 * t + 1.12 * fold
        val tilt = .41 - .039 * t
        val roll = PI / 4 + .18 * sin(.08 * t)
        val c = cos(EclipseMotion.CUT_ANGLE)
        val s = sin(EclipseMotion.CUT_ANGLE)
        val scale = viewScale * (3.05 + 1.62 * (1 - enter))
        val vertices = Array(16) { i ->
            fun sign(bit: Int) = if (i and bit == 0) -1.0 else 1.0
            val x = sign(1) * cos(turn) - sign(8) * sin(turn)
            val w = sign(8) * cos(turn) + sign(1) * sin(turn)
            val y = sign(2) * cos(tilt) - sign(4) * sin(tilt)
            val z = sign(4) * cos(tilt) + sign(2) * sin(tilt)
            val projection = scale * 3.1 / (3.1 - w)
            val u = projection * (x * cos(roll) - y * sin(roll)) * (1 + 1.15 * fold)
            val v = projection * (y * cos(roll) + x * sin(roll)) * (1 - fold)
            Vec3(u * c - v * s, v * c + u * s, projection * z * (1 - fold))
        }
        val size = light * viewScale
        for ((i, p) in vertices.withIndex()) {
            val tint = if (i and 8 == 0) GOLD else ICE
            for (axis in 0..3) {
                val bit = 1 shl axis
                if (i and bit != 0) continue
                val q = vertices[i or bit]
                val mid = p.lerp(q, .5)
                val color = if (axis == 3) WHITE else tint
                val width = when {
                    mesh.pixelSamples -> .19
                    axis == 3 -> .105
                    else -> .064
                } * size
                val ink = blend(0x555492, color, .74 + .26 * fold)
                mesh.line(mid.lerp(p, enter), mid.lerp(q, enter), width, ink)
                // Enamel in the corners, with a gap in the middle of each edge.
                if (!mesh.crowded && axis != 3 && fold < 1) {
                    val inset = mid.scale(1 - .23 * enter * (1 - fold))
                    val left = mid.lerp(p, enter)
                    val right = mid.lerp(q, enter)
                    mesh.panel(left, left.lerp(mid, .64), left.lerp(inset, .42), left, BLUE, tint)
                    mesh.panel(right, right.lerp(mid, .64), right.lerp(inset, .42), right, BLUE, tint)
                }
                if (!mesh.crowded && axis == 3) {
                    val u = (t * .047 + .25 * (i % 4)) % 1
                    mesh.grain(p.lerp(q, u), .19 * size * sin(PI * u), WHITE)
                }
            }
            val axis = p.normalize().scale(size)
            val tip = p.lerp(Vec3.ZERO, (.27 + .29 * fold) * light)
            mesh.spike(p.add(axis.scale(.82)), tip, .34 * size, BLUE, tint)
            mesh.line(p, tip, .16 * size, WHITE, .0, tint)
            spark(p, (if (i % 2 == 0) .87 else .49) * size, tint)
        }
    }

    // A single moving front cuts through the captive. The thin echoes peel
    // off the two faces after contact while the dark banks are still opening.
    private fun cleave(m: EclipseMotion) {
        val c = cos(EclipseMotion.CUT_ANGLE)
        val s = sin(EclipseMotion.CUT_ANGLE)
        val kick = ease(m.cut / 5)
        val power = m.fissure * viewScale
        val head = m.cutFront
        val tail = m.cutTail
        val contact = Vec3(c * head, s * head, .0).scale(viewScale)
        val exit = Vec3(c * tail, s * tail, .0).scale(viewScale)
        spark(contact, 2.35 * power, GOLD)
        if (m.sweep <= .0) return
        for (face in -1..1 step 2) {
            fun point(u: Double, v: Double, z: Double = .0) =
                Vec3(c * u - s * v, s * u + c * v, face * (2.15 * m.sweep + z)).scale(viewScale)
            val ridge = point((head + tail) * .5, .0)
            mesh.line(ridge, contact, .65 * power, WHITE, .033 * power, GOLD)
            mesh.line(ridge, exit, .65 * power, WHITE, .033 * power, GOLD)
            repeat(if (mesh.crowded) 6 else 14) { i ->
                val side = if (i % 2 == 0) 1 else -1
                val u = sin(i * 19.71) * 14 - 8 * kick
                val v = side * (.61 + .49 * sin(i * 2.41) + kick * (2.7 + 2 * cos(i * 5.17)))
                val stop = maxOf(head, u - 3.4 - 3 * cos(i * 3.71))
                val start = minOf(tail, u + 8.6)
                if (stop >= start) return@repeat
                val p = point(stop, v, .35)
                mesh.line(p, point(start, .84 * v, .1), (.085 + .055 * (i % 3)) * power,
                    if (i % 4 == 0) ICE else GOLD, .0, WHITE)
            }
        }
    }

    // Keep the small four-point patch of night at the instant of capture.
    private fun seed(t: Double) {
        val enter = ease((t + 11) / 11)
        val shear = 1 - (1 - (t / 7).coerceIn(.0, 1.0)).pow(2)
        val size = enter * (1 - shear) * viewScale
        val slope = kotlin.math.tan(EclipseMotion.CUT_ANGLE)
        if (size < .001) return
        for (i in -25..25) {
            val wave = sin(i * 47.81)
            val slide = if (i % 2 == 0) shear else -shear
            val shift = slide * (6.9 + 4.3 * wave) * viewScale
            fun corner(n: Double, side: Int, face: Int): Vec3 {
                val y = n / 25.5
                val r = 3.48 * (.64 * (1 - abs(y).pow(.48)) + .36 * (1 - y * y))
                val x = shift + size * (side * r + .10 * wave)
                return Vec3(x, 3.76 * size * y / Manifestation.VERTICAL_SCALE + shift * slope, face * minOf(1.85, r * .86) * size)
            }
            val night = blend(0x05061c, 0x283477, .5 + .48 * sin(i * .17 + t * .19))
            val tint = if (i % 2 == 0) ICE else GOLD
            for (face in -1..1 step 2) {
                val a = corner(i - .49, -1, face)
                val b = corner(i - .49, 1, face)
                val c = corner(i + .49, 1, face)
                val d = corner(i + .49, -1, face)
                mesh.panel(a, b, c, d, night)
                mesh.stroke(a, d, .068 * size, tint)
                mesh.stroke(b, c, .068 * size, WHITE)
                repeat(if (mesh.crowded) 2 else 7) { j ->
                    val p = a.lerp(d, .5).lerp(b.lerp(c, .5), .5 + .45 * sin(i * 34.74 + j * 9.17 + t * .06))
                    val h = (.036 + .025 * cos(j * 2.8 + i + t * .3)) * size
                    val across = Vec3(h, .0, .0)
                    val point = p.add(.0, .0, .018 * face)
                    mesh.stroke(point.subtract(across), point.add(across), h, tint)
                }
            }
            for (side in -1..1 step 2) {
                mesh.panel(corner(i - .49, side, -1), corner(i - .49, side, 1),
                    corner(i + .49, side, 1), corner(i + .49, side, -1), night, BLUE)
            }
        }
    }

    // u runs along the cut. The free edge rolls into depth before its two ends
    // swap sides. The clean light border and the rough starfield have different speeds.
    private fun fault(t: Double, fold: Double, side: Int) {
        val run = EclipseMotion.onset(t)
        val bend = ease((t - 4) / 14)
        val tear = ease((fold + 6) / 8)
        val strength = run * (1 - tear) * viewScale
        val angle = EclipseMotion.CUT_ANGLE - .92 * bend - .75 * tear
        val c = cos(angle)
        val s = sin(angle)
        val length = (18.9 - 6.7 * bend) * run * viewScale
        val shade = if (side > 0) ICE else GOLD
        fun edge(i: Int, v: Double): Vec3 {
            val u = (i - 40) / 40.0
            val a = 1.64 * u
            val arc = cos(a)
            val rough = .28 * sin(i * 1.83 + side) + .18 * cos(i * 7.1)
            val rim = maxOf(0.0, 1 - u * u).pow(.68)
            val thick = rim * v * (2.51 + rough + bend * 1.65)
            val x = side * (length * (u + bend * (sin(a) - u)) + strength * (tear * 8 + u * thick * bend))
            val y = side * strength * (.065 + .13 * rough + bend * (1.28 + 4.95 * arc) + thick * (1 - bend + bend * arc))
            val z = side * strength * (3.7 * u * bend + v * sin(2.2 * a + t * .21) + tear * 5)
            return Vec3(x * c - y * s, x * s + y * c, z)
        }
        var inner = edge(0, .0)
        var outer = edge(0, 1.0)
        val stride = if (mesh.crowded) 2 else 1
        for (i in stride..80 step stride) {
            val a = edge(i, .0)
            val b = edge(i, 1.0)
            val light = .5 + .5 * sin(i * .31 - t * .28)
            val midnight = blend(0x080621, 0x3e3599, light)
            val old = inner.lerp(outer, .72)
            val next = a.lerp(b, .72)
            mesh.panel(inner, a, next, old, 0x080623, midnight)
            mesh.panel(old, next, b, outer, midnight, blend(0x242056, shade, .18 * light))
            mesh.stroke(inner, a, .23 * strength, shade, .17 * strength, WHITE)
            mesh.stroke(outer, b, .078 * strength, shade)
            val ridge = b.subtract(a)
            val fragment = b.add(ridge.scale(.21 + .35 * sin(i * 2.34 + t * .63)))
            mesh.stroke(b, fragment, .061 * strength, shade, .012, WHITE)
            if (i % 4 == 0) {
                mesh.spike(fragment, fragment.add(ridge.scale(.46)), .115 * strength, BLUE, shade, .57)
            }
            repeat(if (mesh.pixelSamples || mesh.crowded) 2 else 5) { j ->
                val k = i * 15.74 + j * 8.11
                val p = a.lerp(b, .5 + .48 * sin(k + .09 * t)).add(.0, .0, -.08)
                val h = strength * (.045 + .029 * sin(k * 5.7 + t * .49))
                mesh.stroke(p.add(-h, .0, .0), p.add(h, .0, .0), h, WHITE)
            }
            inner = a
            outer = b
        }
    }

    private fun eclipse(motion: EclipseMotion) {
        val cut = motion.cut
        val fold = motion.fold
        val burst = ease((fold + 2) / 4) * (1 - ease((fold - 3) / 10))
        val size = viewScale * ease((cut - 2) / 5) * motion.remaining
        if (size <= .001) return
        val radius = size * (2.35 + 1.34 * burst - 1.28 * motion.thrust)
        val facets = 1 - ease((fold + 6) / 7)
        val invert = ease((fold - 5) / 9)
        val spin = .11 * cut + .87 * motion.roll + 1.42 * invert
        val inside = blend(0x030214, 0xfffdf1, invert)
        fun contour(a: Double): Double {
            val t = a - spin
            val diamond = 1.0 / (abs(cos(t)) + abs(sin(t)))
            val rays = 1.0 + invert * (.95 * cos(3 * t).pow(8) - .27)
            return radius * (1 + facets * (1.51 * diamond - 1)) * rays
        }
        fun point(a: Double, r: Double, z: Double) = Vec3(r * cos(a), r * sin(a) / Manifestation.VERTICAL_SCALE, z)
        repeat(96) { i ->
            val a = i * TURN / 96
            val b = (i + 1) * TURN / 96
            val r0 = contour(a)
            val r1 = contour(b)
            val flare = .5 + .5 * cos(3 * a + .42 * cut)
            val tint = blend(0xa887ff, GOLD, flare)
            val ink = blend(0x10113e, 0x6142ae, facets * (.5 + .5 * cos(a * 4 - spin * 4)))
            val edge = blend(ink, GOLD, invert)
            for (face in -1..1 step 2) {
                val p = Vec3(.0, .0, face * radius)
                mesh.panel(p, p, point(b, r1, .0), point(a, r0, .0), inside, edge)
                // Broken rings cross the night face at different rates. They peel away
                // with the inversion, leaving a negative six-point star behind.
                for (ring in 0..1) {
                    if ((i + ring * 9) % 24 < 6) continue
                    val offset = (if (ring == 0) spin else -spin) * .71
                    val r = radius * (.51 + .27 * ring + .14 * sin(a * 3 + spin)) * (1 + invert * 1.61)
                    val z = face * radius * (.78 - .21 * ring)
                    val x = point(a + offset, r, z)
                    val y = point(b + offset, r, z)
                    val w = (.021 + ring * .012) * size
                    mesh.stroke(x, y, w, tint, w, WHITE)
                    if ((i + 9 * ring) % 24 == 13) spark(x, .28 * size, tint)
                }
            }
            val rim = (.093 + .18 * flare) * size
            mesh.panel(point(a, r0, .0), point(b, r1, .0), point(b, r1 + rim, .0), point(a, r0 + rim, .0), WHITE, tint)
            val reach = size * (.17 + burst * 1.3 + .57 * sin(37.6 * i + cut * .39))
            mesh.stroke(point(a, r0 + rim, .0), point(a, r0 + rim + reach, .0), .046 * size, tint, .004, WHITE)
        }
        val glint = (facets + invert) * size
        if (glint > .0) spark(Vec3(.0, .0, -radius - .08), glint * 1.44, GOLD)
    }

    private fun iris(motion: EclipseMotion) {
        val fold = motion.fold
        val tilt = -.42 + .72 * ease((fold + 3) / 12) + 1.14 * ease((fold - 9) / 11)
        val turn = motion.azimuth
        val thrust = motion.thrust
        val cant = .27 * cos(fold * .16) - .31 * ease((fold - 8) / 10)
        val rollC = cos(cant)
        val rollS = sin(cant)
        val tiltC = cos(tilt)
        val tiltS = sin(tilt)
        val scale = viewScale * motion.petals * motion.remaining
        if (scale <= .001) return
        fun orbit(angle: Double, radius: Double, height: Double): Vec3 {
            val x = scale * cos(angle) * radius
            val y = scale * (sin(angle) * radius * tiltC - height * tiltS)
            val z = scale * (sin(angle) * radius * tiltS + height * tiltC)
            return Vec3(x * rollC - y * rollS, x * rollS + y * rollC, z)
        }
        // The same material turns inside out: the tip precedes the root, then the
        // root overtakes it. Each petal twists around its own long axis as it falls.
        repeat(9) { i ->
            val phase = i * TURN / 9 + turn
            val curl = ease((fold + .92 - 1.5 * (i % 3)) / 14)
            val spine = sin(i * 4.71 + fold * .29)
            val tint = if (i % 3 == 0) GOLD else if (i % 3 == 1) ICE else 0xd2a5ff
            fun blade(t: Double, side: Double): Vec3 {
                val belly = sin(PI * t)
                val arc = phase + (1 - t) * (.92 - curl * 1.81) + .17 * belly
                val twist = (1 - t) * 1.36 - curl * 2.4 + .29 * spine
                val w = (2.29 + .34 * spine) * belly * side
                val radius = 2.78 + .98 * curl + (9.69 + 1.26 * spine) * t +
                    (1.62 - 2.84 * thrust) * (1 - t) * (1 - curl)
                return orbit(arc + (w * cos(twist) / radius), radius,
                    2.15 * sin(phase + t * PI) + 1.25 * belly + w * sin(twist))
            }
            // The nine roots rush in from the drawn-back petals. Split the
            // bevel over both faces of the dark core so the points remain
            // visible to observers on the far side as well.
            if (thrust > .001) {
                val base = blade(.36, .0)
                val root = blade(.0, .0)
                for (face in -1..1 step 2) {
                    val end = Vec3(.0, .0, face * 2.85 * scale)
                    val tip = root.lerp(end, thrust)
                    val shoulder = base.lerp(tip, .41).add(.0, .0, face * 1.18 * scale * thrust)
                    val normal = Vec3(-sin(phase + .92), cos(phase + .92), .0).scale(scale * thrust)
                    val left = shoulder.subtract(normal.scale(.53))
                    val right = shoulder.add(normal.scale(.53))
                    mesh.panel(base, left, tip, shoulder, BLUE, ICE)
                    mesh.panel(base, shoulder, tip, right, tint, WHITE)
                    mesh.line(base, tip, .31 * thrust * scale, WHITE, .046 * scale, ICE)
                    if (i % 3 == 0) spark(left, .57 * scale * thrust, GOLD)
                }
            }
            if (mesh.pixelSamples) {
                // Loose streams travel down each blade into the iris. Only the leading
                // edge catches the light, leaving dark space between adjacent streams.
                for (lane in -4..4) {
                    val rate = .019 + .003 * cos(i * 1.73 + lane)
                    val lead = lane == -4
                    val count = ((if (lead) 39 else 31) / mesh.spacing).toInt()
                    val phaseShift = 2.0 - (fold + 4) * rate + lane * .07
                    for (j in 0 until count) {
                        val u = (j.toDouble() / count + phaseShift) % 1.0
                        if (abs(lane) > 1 && u < .064) continue
                        val position = blade(u, lane * .25 + .052 * sin(fold * .21 + j * 3))
                        val shine = (.5 + .5 * sin(19 * u + i - fold * .32))
                        val tintHere = when {
                            lead -> blend(tint, WHITE, shine)
                            lane == 4 -> blend(BLUE, ICE, u)
                            lane == 0 -> blend(0x251252, 0xbb81ff, shine)
                            else -> blend(0x080521, 0x412284, u * shine)
                        }
                        val size = scale * kotlin.math.sqrt(mesh.spacing) * (if (lead) .205 else .23 + .089 * shine)
                        mesh.grain(position.x, position.y, position.z, size, tintHere)
                    }
                }
            } else {
                var a = blade(.0, -1.0)
                var mid = a
                var b = a
                val steps = if (mesh.crowded) 11 else 17
                repeat(steps) { k ->
                    val u = (k + 1).toDouble() / steps
                    val nextA = blade(u, -1.0)
                    val nextMid = blade(u, .0)
                    val nextB = blade(u, 1.0)
                    val dusk = blend(0x301258, 0x8967ec, u)
                    mesh.panel(a, nextA, nextMid, mid, 0x0f0a33, dusk)
                    mesh.panel(mid, nextMid, nextB, b, BLUE, 0x090625)
                    mesh.stroke(a, nextA, .124 * scale, tint, .079 * scale, WHITE)
                    mesh.stroke(b, nextB, .054 * scale, ICE)
                    mesh.stroke(mid, nextMid, .036 * scale, WHITE)
                    if (k % 3 == 1) mesh.stroke(nextA, nextMid, .064 * scale, tint, .014, BLUE)
                    val spark = nextB.lerp(nextMid, .5 + .45 * cos(k * 1.3 + fold * .21)).add(.0, .0, -.061)
                    mesh.stroke(spark, spark.add(.08 * scale, .0, .0), .064 * scale, WHITE)
                    a = nextA
                    mid = nextMid
                    b = nextB
                }
            }
            val sparks = if (mesh.crowded) 6 else if (mesh.pixelSamples) 9 else 13
            repeat(sparks) { j ->
                val k = i * sparks + j
                val f = j.toDouble() / sparks
                val angle = phase + f * TURN / 9
                val r = 13.92 + 1.7 * sin(k * 53.97 + fold * .34)
                val h = 1.42 * sin(k * 9.77 + fold * .31)
                val p = orbit(angle, r, h)
                val q = orbit(angle - .046 - .067 * f, r + .4, h + .13)
                val v = orbit(angle - .02, r + .6 + .62 * sin(k.toDouble()), h)
                mesh.panel(p, q, v, v, BLUE, tint)
                mesh.stroke(p, q, .059 * scale, tint, .018, WHITE)
                if (j % 4 == 0) spark(p, .32 * scale, tint)
            }
        }
    }

    private fun spark(p: Vec3, size: Double, color: Int) {
        repeat(4) { i ->
            val a = i * PI * .5
            val axis = Vec3(cos(a), sin(a), .0).scale(size)
            val across = Vec3(-axis.y, axis.x, .0).scale(.14)
            mesh.panel(p.add(axis), p.add(across), p, p.subtract(across), color, WHITE)
        }
    }

    private fun finalStar(t: Double) {
        val pinch = ease((t + 2) / 2) * (1 - ease((t - .8) / 4))
        val core = Vec3(.0, .0, -.52)
        spark(core, 6.9 * pinch * viewScale, GOLD)
        if (t <= .0 || t >= 18) return
        // The glass opens around the point of erasure. Only the returning
        // pressure wave touches the ground.
        val elapsed = t / 18
        val wave = 1 - (1 - elapsed).pow(4)
        val lift = ease((t - 4) / 14)
        val fade = 1 - ease((t - 6) / 12)
        val strength = viewScale * fade * ease(t / 2)
        val radius = (1.4 + 15 * wave) * viewScale
        for (i in 0..83) {
            val u = (i + .5) / 84
            val seed = sin(i * 35.451 + .8)
            val turn = u * PI + lift * .16 * seed
            val extent = strength * (.65 + .29 * cos(i * 7.61))
            val fall = lift * (7.5 + 5.3 * sin(i * 2.51))
            val depth = 1.7 * seed * wave + lift * 9 * cos(i * 15.83)
            val light = if (i % 3 == 0) GOLD else ICE
            val rim = radius * (.95 + .08 * lift * seed)
            fun point(a: Double, r: Double, z: Double): Vec3 {
                return Vec3(r * cos(a), .34 + fall + .88 * r * sin(a), depth + z - 2.8 * sin(a) * wave)
            }
            val half = PI / 165 * fade
            val left = point(turn - half, rim, .0)
            val right = point(turn + half, rim, .0)
            val tip = point(turn + .07 * strength * cos(i * .29),
                rim + extent * (4.2 + 2.7 * seed), 1.7 * extent)
            val inner = point(turn - .05 * strength * seed,
                maxOf(0.0, rim - extent * (5.1 + 2.45 * seed)), -2.2 * extent)
            val mid = left.lerp(right, .5).add(.0, .0, -.31 * fade)
            val ink = blend(0x10122f, 0x532e95, .5 + .5 * sin(turn * 9 + t * .51))
            mesh.panel(tip, left, mid, mid, ink, light)
            mesh.panel(tip, right, mid, mid, BLUE, WHITE)
            mesh.panel(left, inner, right, mid, ink, 0x1d193e)
            mesh.stroke(inner, right, .031 * strength, light, .104 * strength, WHITE)
            mesh.stroke(left, right, .26 * strength, WHITE, .2 * strength, GOLD)
            val echo = (1 - lift) * .58
            mesh.stroke(point(turn - half, rim + echo, .0), point(turn + half, rim + echo, .0),
                .071 * strength, light)
            if (i % 3 == 0) spark(tip, .52 * strength, WHITE)
            // Fine echoes of the broken arch fade into the rising feathers.
            val dir = Vec3(cos(turn), sin(turn), .48 * seed)
            val shard = core.add(dir.scale((.47 + .22 * seed) * radius))
            mesh.stroke(shard, shard.add(dir.scale(1.71 * strength)), .081 * strength, GOLD, .003, WHITE)
        }
    }

    fun afterimage(elapsed: Double, ground: SealFloor) {
        val r = SpellTiming.waveRadius(elapsed)
        val width = (.81 - .75 * ease(elapsed / 15)) * (1 - ease((elapsed - 19) / 2))
        // Both edges of the annulus use the same filtered terrain as the ink.
        val heights = DoubleArray(128) { i ->
            val a = i * PI / 64
            val x = cos(a)
            val z = sin(a)
            .24 + maxOf(ground.heightAt(x * r, z * r), ground.heightAt(x * (r + width), z * (r + width)))
        }
        fun foot(step: Int, edge: Double) =
            Vec3(cos(step * PI / 64) * edge, heights[step % 128], sin(step * PI / 64) * edge)
        repeat(128) { i ->
            mesh.panel(foot(i, r), foot(i + 1, r), foot(i + 1, r + width), foot(i, r + width),
                0x96beef, 0xffffee)
            if (i % 2 == 0) {
                val origin = foot(i, r + .5 * width)
                val height = (.39 + .29 * sin(i * 3.1)) * sin(PI * elapsed / 21)
                val gem = origin.add(.0, .12 + height, .0)
                val left = gem.add(-height * .27, .0, .0)
                val right = gem.add(height * .27, .0, .0)
                val top = gem.add(.0, height, .0)
                val lower = gem.add(.0, -height, .0)
                if (mesh.pixelSamples) {
                    for (point in listOf(top, left, lower, right)) {
                        val size = .085 + height * .13
                        mesh.grain(point.x, point.y, point.z, size, if (point === top) WHITE else GOLD)
                    }
                } else {
                    mesh.stroke(left, top, .045, 0x91d1ff, .027, 0xfffcda)
                    mesh.stroke(top, right, .032, 0xfffafa, .045, 0xfbc06c)
                    mesh.stroke(right, lower, .045, 0xfbc06c, .025, 0xfffff4)
                    mesh.stroke(lower, left, .025, 0xfffff4, .04, 0x91d1ff)
                }
            }
        }
    }

    private companion object {
        const val TURN = 2 * PI
        const val WHITE = 0xfffef0
        const val GOLD = 0xffc979
        const val ICE = 0x99efff
        const val BLUE = 0x313e96
    }
}
