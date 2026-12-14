package work.nekow.axiombreaker

import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.math.Vec3
import kotlin.math.*

/** A ceiling of water lit from above. Long strata of silt travel in opposite
 * directions, with a darker, much nearer shelf hanging over the battlefield. */
internal class InvertedSea(private val m: GazeMotion, private val lean: Boolean, private val full: Boolean) {
    private val t = m.age * .69
    private val dark = m.veil
    private val height = m.mark.y
    private val cold = 1 - m.phase(108, GazeTiming.SECOND_FALL)
    private val flare = m.shock + .95 * m.discover + m.drain * .5
    private val blackout = maxOf(m.hush, m.shutter, m.stare * .52)
    private val rim = blend(0xd47c43, 0x70b9b5, cold)
    private fun bank(x: Double, y: Double, z: Double) =
        Vec3(x, height + y + .00038 * x * x, z - .0024 * x * x)

    fun mist(c: ProceduralCanvas) {
        val nx = if (lean) 27 else 54
        val ny = if (lean) 13 else 24
        // A strip of broken daylight is progressively squeezed out between
        // the descending sky and the ground. Retain a glint under the target.
        val gap = 13.0 - 9.3 * m.pressure + 4.0 * flare
        c.surface(nx, ny, { a, b ->
            bank((a - .5) * 268, 115 * b * b - 8, 84 - 33 * b * b)
        }, { a, b ->
            val x = (a - .5) * 17
            val y = 115 * b * b - 8
            val h = .6 * sin(x * 2.4 + t * .032) + .32 * cos(x * 4.2 - t * .017)
            val v = .19 * y + h + .2 * sin(13 * x + .21 * y + t * .013)
            val n = .47 + .27 * sin(2 * v) + .24 * sin(5 * v - x) + .16 * cos(6 * x - .28 * y)
            val depth = blend(0x05050d, 0x254149, n)
            val falloff = exp(-.08 * x * x)
            val light = exp(-max(.0, y - 2.3 * h) / gap) * (.22 + n * .36 + .42 * falloff + .51 * flare)
            val fog = blend(depth, blend(rim, 0xffeeb2, flare * .83), light)
            val slit = exp(-abs(y - .72) * .67) * (.27 + .41 * falloff)
            val fade = ease(minOf(a, b, 1 - a, 1 - b) * 7)
            ink(blend(fog, blend(0x020308, rim, slit), blackout), dark * fade)
        })

        // A soft ribbon has two transparent edges and a coloured spine.
        val count = if (lean) 21 else 58
        repeat(count) { i ->
            val s = salt(7 * i + 3)
            val a = (salt(i + 128) - .5) * 111
            val y = .8 + 30 * salt(i + 331).pow(1.9)
            val z = 52 + 19 * salt(i + 74)
            val length = 13 + 28 * s
            val width = .8 + 3.7 * salt(i + 712)
            val phase = 6 * s + t * (if (i % 2 == 0) .023 else -.017)
            val rgb = when (i % 7) { 0 -> rim; 1 -> 0x32243c; else -> 0x02050a }
            fun cloud(u: Double): Vec3 {
                val x = a + length * u + 4 * cos(phase)
                return bank(x, y + 1.31 * cos(.107 * x + phase) + .54 * sin(.33 * x + phase), z)
            }
            var p = cloud(-1.0)
            var last = rgb
            for (j in 1..10) {
                val u = j / 5.0 - 1
                val q = cloud(u)
                val middle = ink(rgb, dark * .58 * (1 - u * u) * (1 - blackout))
                for (side in -1..1 step 2) {
                    val offset = side * width
                    c.quad(p, q, q.add(.0, offset, .0), p.add(.0, offset, .0), last, middle, rgb, rgb)
                }
                p = q
                last = middle
            }
        }
        repeat(if (lean) 350 else 1100) { i ->
            val x = (salt(i + 1) - .5) * 103
            val u = (salt(i + 814) + .004 * t) % 1
            val z = 9 + 30 * salt(i + 198)
            val p = bank(x + 2.3 * sin(7 * u + x), 2 + 33 * u, z)
            val hue = if (i % 9 == 0) 0xc29562 else 0x6b9891
            c.dust(p, .025 + .13 * salt(i + 734), ink(hue, .82 * dark * sin(PI * u) * (1 - .83 * blackout)))
        }
    }

    // The sockets drift with the cloud shelf. At lock their centre line
    // points at the same world-space mark from every viewing angle.
    fun watchers(c: ProceduralCanvas) {
        for ((i, spec) in watch.withIndex()) {
            val phase = i * 2.39996
            val close = m.phase(GazeTiming.RELEASE + spec.close, 358 + spec.close)
            val waking = m.age - spec.wake
            if (waking <= .0 || close >= 1.0) continue
            val emergence = ease(waking / (9.0 + i % 4))
            val drift = t * (.033 + .008 * salt(i * 41)) + phase
            val breath = sin(drift) * .10 + sin(2.28 * drift - phase) * .035
            val flinch = .13 * m.beat(GazeTiming.FIRST_FALL + i % 5, 5) +
                .16 * m.beat(GazeTiming.SECOND_FALL + (i * 3) % 7, 6)
            val squint = .31 * (.5 + .5 * sin(t * .16 + phase * 2.1)).pow(12)
            val move = m.phase(82 + i * 2, 146 + i * 3)
            val p = spec.position.lerp(spec.ledge, move).add(
                .71 * sin(drift) - spec.side * (1.6 * (1 - emergence) + 1.2 * m.pressure),
                height + .48 * sin(drift * .67) + .63 * sin(move * PI) - .9 * m.pressure,
                4.0 * (1 - emergence) + .89 * cos(drift * .72) + 1.6 * m.pressure
            )
            val look = m.mark.subtract(p).normalize()
            val right = Vec3(-look.z, .0, look.x).normalize()
            val up = right.cross(look)
            val w = spec.width * (.88 + .18 * emergence + breath * .23 - .19 * close)
            val h = w * (.28 + breath + .081 * m.discover - flinch).coerceAtLeast(.085) * (1 - squint)
            val tilt = spec.side * (.09 + .18 * sin(phase)) + .066 * cos(drift * .71)
            val blind = 1 - m.watch
            val shift = blind * (.39 * sin(t * .39 + phase) + .084 * sin(t * 1.59 - phase))
            val strength = (.64 + .26 * salt(i * 13 + 27)) * (.59 + .41 * emergence) *
                (1 - .68 * close) * (1 + .21 * m.discover - .13 * m.pressure)
            val cold = i % 3 == 0 || i == 8
            val hue = if (cold) 0xd7c489 else 0xd38a5c
            val tissue = if (cold) 0x353627 else 0x392128
            val lid = blend(0x0b1015, tissue, .43 + .13 * sin(drift))
            val wet = ink(blend(lid, hue, strength * .82))
            val void = ink(0x020507)
            fun pos(x: Double, y: Double, depth: Double) =
                p.add(right.scale(x * w)).add(up.scale(y + h * x * tilt))
                    .add(look.scale(depth - .43 * x * x))

            // The crease slips open from one corner. The local opening keeps
            // the surrounding fold in place until the opposite corner wakes.
            fun separation(x: Double, side: Int): Double {
                val along = (.5 + .5 * x * spec.side)
                val wake = ease((waking - along * (3.4 + i % 3)) / (4.8 + .8 * (i % 4)))
                val contour = (1 - x * x).coerceAtLeast(.0).pow(.83)
                val twitch = 1 + .084 * sin(6.7 * x + drift * 2.6 + side) +
                    .039 * sin(14 * x - drift * 1.4)
                val asymmetry = if (side > 0) 1.16 else .85
                return contour * wake * (1 - close) * twitch * h * asymmetry
            }

            val steps = if (lean) 4 else if (full) 10 else 6
            for (j in -steps until steps) {
                val x = j.toDouble() / steps
                val next = (j + 1.0) / steps
                val grain = .89 + .11 * sin(j * 5.83 + i)
                val fill = ink(blend(tissue, hue,
                    strength * (1 - abs((x + next) * .5 - shift) * .81) * grain))
                val inner = ink(blend(tissue, 0x0b1117, .79))
                for (side in -1..1 step 2) {
                    val lip = separation(x, side)
                    val nextLip = separation(next, side)
                    val edge = pos(x, lip * side, .0)
                    val tail = pos(next, nextLip * side, .0)
                    if (lip + nextLip > .006) {
                        c.quad(edge, tail, pos(next, .0, .07), pos(x, .0, .07), inner, inner, fill, fill)
                        if ((j + i + side) % 4 != 0)
                            c.line(edge, tail, minOf(lip + nextLip, .051) * (1 - .45 * close), wet)
                    }
                    fun fold(a: Double, distance: Double): Vec3 {
                        val shell = (1 - a * a) * (.19 + .054 * sin(8 * a + drift))
                        return pos(a * (1.06 + .22 * emergence), side * (distance + w * shell * emergence), -.42)
                    }
                    if (lip + nextLip > .006) {
                        c.quad(edge, tail, fold(next, nextLip), fold(x, lip), ink(lid), ink(lid), void, void)
                    }
                }
            }
            // Eyelids squint independently while the pupil remains on-axis.
            // The slit changes width and only follows its roaming focus before lock.
            val upper = separation(shift, 1)
            val lower = separation(shift, -1)
            val nerve = (.5 + .5 * cos(t * (.48 + .12 * salt(i + 4)) + phase)).pow(9)
            val slit = .075 + .04 * nerve - .032 * m.wide
            val skew = .018 * sin(drift * 2.7)
            if (upper + lower < .014) continue
            c.quad(pos(shift - skew, -lower, .107), pos(shift + slit, .0, .107),
                pos(shift + skew, upper, .107), pos(shift - slit, .0, .107), void)
            if (!lean) {
                val sheen = pos(shift - slit * .24, upper * .42, .123)
                c.line(sheen, pos(shift - slit * .67, upper * .18, .127), .039 * strength * emergence,
                    ink(blend(lid, hue, .73)), .0, ink(lid))
            }
        }
    }

    private class Watcher(val wake: Int, val close: Int, val width: Double,
        val position: Vec3, val ledge: Vec3) {
        val side = if (position.x < .0) -1 else 1
    }

    private companion object {
        val watch = arrayOf(
            Watcher(46, 5, 2.0, Vec3(-9.5, 14.2, 19.0), Vec3(-10.9, 7.5, 10.8)),
            Watcher(50, 8, 1.8, Vec3(17.2, 9.2, 13.4), Vec3(18.5, 6.6, 12.5)),
            Watcher(52, 1, 2.35, Vec3(11.0, 21.0, 26.0), Vec3(14.4, 14.4, 18.8)),
            Watcher(55, 9, 2.3, Vec3(-21.3, 17.8, 15.0), Vec3(-22.0, 10.2, 8.4)),
            Watcher(57, 3, 2.9, Vec3(26.0, 16.0, 18.0), Vec3(26.0, 12.2, 7.4)),
            Watcher(60, 6, 1.35, Vec3(-16.4, 6.8, 11.5), Vec3(-17.2, 5.4, 6.8)),
            Watcher(62, 2, 1.85, Vec3(-15.6, 24.7, 25.0), Vec3(-19.9, 16.1, 17.2)),
            Watcher(64, 7, 1.65, Vec3(9.8, 7.6, 10.0), Vec3(10.5, 6.5, 8.0)),
            Watcher(65, 4, 1.65, Vec3(-28.9, 9.6, 20.7), Vec3(-28.0, 7.9, 15.2)),
            Watcher(67, 0, 1.45, Vec3(33.0, 10.2, 22.6), Vec3(32.4, 6.8, 17.6))
        )
    }
}
