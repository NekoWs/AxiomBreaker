package work.nekow.axiombreaker.glass

import work.nekow.axiombreaker.EclipseLight
import work.nekow.axiombreaker.EclipsePasses
import work.nekow.axiombreaker.SpellMesh
import work.nekow.axiombreaker.SpellTiming
import work.nekow.axiombreaker.blend
import work.nekow.axiombreaker.ease
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The same three cues drive the events at the solar limb and the much larger
 * rupture at the target. All times are in ticks from the item's use. */
internal class EclipseMotion(val age: Double) {
    val cut = age - SpellTiming.CUT
    val fold = age - SpellTiming.FOLD
    val close = age - SpellTiming.CLOSE

    // The shock crests on the damage tick, then trails off. Hold the peak across one render interval.
    private fun impact(t: Double) = onset(t) * (1 - ease((t - 1.0) / 4))
    val cutHit = impact(cut)
    val foldHit = impact(fold)
    // Lock before the sweep. The last fraction of the stroke and the nine
    // inward points stay at full reach across the server's damage tick.
    val lock = ease((cut + 13) / 9)
    val turn = .054 * (age - SpellTiming.LIFT) + 1.12 * lock
    val sweep = ease((cut + 3.25) / 2.45)
    val cutFront = 18.0 - 43.0 * sweep
    val cutTail = 18.0 + 3.5 * sweep
    val thrust = ease((fold + 4.6) / 3.7) * (1 - ease((fold - 1.5) / 6))
    val fissure = (.26 * ease((cut + 6) / 5) + .74 * cutHit) * (1 - ease((cut - 1) / 5))
    val roll = ease((fold + 7) / 7)
    val petals = ease((fold + 8) / 5)
    val azimuth = .24 + .39 * roll + .043 * fold + .58 * ease((fold - 1) / 14) + .32 * thrust
    val remaining = 1 - ease((close + 9) / 7)

    val dawn = ease((age - SolarEclipse.START) / 15)
    val transit = ease((age - 45) / 35)
    val corona = ease((age - 46) / 23)
    val refraction = roll * (1 - ease((fold - 3) / 13))
    val flash = impact(close)
    val descent = ease((close + 6) / 4.8)
    val groundStrike = ease((close + 1.2) / 1.2)
    private val ignition = ease((close + 2.6) / 2.1)
    val starSpan = STAR_REACH * ignition * (1 - ease((close - 5) / 12))
    val starLight = ignition * (1 - ease((close - 2) / 15))
    val starCore = ignition * (1 - ease((close - 1) / 19))

    companion object {
        const val STAR_REACH = 112.0
        const val CUT_ANGLE = .29
        fun onset(t: Double) = ease((t + 2.65) / 1.9)
    }
}

/** A transit in the plane of the opening glass. Only the thin photosphere and
 * the occulting disc are solid. The long streamers shed individual grains. */
internal class SolarEclipse(private val age: Double) : EclipsePasses {
    private val m = EclipseMotion(age)
    private val radius = RADIUS * m.dawn
    private val height = 10.2 + (Y - 10.2) * m.transit
    private val center = Vec3(.0, height, .0)
    private val contact = TRANSIT_ANGLE +
        (EclipseMotion.CUT_ANGLE - TRANSIT_ANGLE) * ease((m.cut + 24) / 24)
    private val contactLight = m.corona * (1 - ease((m.cut - 1) / 6))
    private val tint = blend(GOLD, ICE, m.refraction)
    private val wind = .059 * age + .8 * m.roll

    override fun render(mesh: SpellMesh) {
        if (age <= START || age >= END) return
        if (m.remaining > .0) {
            disc(mesh, shadow = true, rim = true)
        }
        details(mesh)
    }

    /** The shadow grains overlap while the bright rim keeps its individual square shape. */
    override fun shadow(mesh: SpellMesh) {
        if (age > START && age < END && m.remaining > .0) disc(mesh, shadow = true, rim = false)
    }

    override fun rim(mesh: SpellMesh) {
        if (age <= START || age >= END) return
        if (m.remaining > .0) disc(mesh, shadow = false, rim = true)
        details(mesh)
    }

    private fun details(mesh: SpellMesh) {
        if (m.remaining > .0) {
            if (m.transit < 1.0) crescent(mesh)
            if (m.corona > .0) prominences(mesh)
            if (m.fissure > .0) incision(mesh)
        }
        if (m.corona > .0) streams(mesh)
        if (m.close in -3.5..26.0) lastLight(mesh)
    }

    // A circular limb at rest. In the last seven ticks the two edges meet
    // like eyelids, closing from the corners while retaining the whole span.
    private fun limb(a: Double, offset: Double, z: Double = .0): Vec3 {
        val r = radius + offset
        val h = sin(a)
        val lid = m.remaining * (m.remaining + (1 - m.remaining) * abs(h))
        return Vec3(r * cos(a), height + r * h * lid, z)
    }

    private fun glare(a: Double): Double {
        val distance = 1 - cos(a - contact)
        val pearl = contactLight / (1 + 32 * distance)
        val folds = .5 + .5 * cos(9 * (a - m.azimuth))
        return .16 + .76 * pearl + .52 * folds * folds * m.refraction + .13 * cos(a * 3 - wind)
    }

    private fun disc(mesh: SpellMesh, shadow: Boolean, rim: Boolean) {
        var inner = limb(.0, -radius * .22)
        var edge = limb(.0, .0)
        var outer = limb(.0, .0)
        for (k in 0..SLICES) {
            val a = k * STEP
            val heat = glare(a)
            val thickness = (.32 + .72 * heat + .11 * sin(17 * a + wind) + .88 * m.foldHit + .47 * m.cutHit) * m.dawn
            val u = limb(a, -radius * .22)
            val v = limb(a, .0)
            val w = limb(a, thickness)
            if (k > 0) {
                val reflected = blend(0x1a1a41, tint, heat * .42)
                if (shadow) {
                    mesh.panel(center, center, u, inner, 0x030313, 0x090a22)
                    mesh.panel(inner, u, v, edge, 0x090a22, reflected)
                }
                if (rim) mesh.panel(edge, v, w, outer, WHITE, blend(tint, WHITE, heat))
            }
            inner = u
            edge = v
            outer = w
        }
        if (rim && contactLight > .0) {
            glint(mesh, limb(contact, .35), (1.25 + .74 * m.fissure) * contactLight,
                (8.4 + 3.4 * m.fissure) * contactLight, GOLD)
        }
    }

    /** Two equal circles on a common chord. Intersect each row of the sun
     * with the moving shadow so the crescent keeps its true curved cusps. */
    private fun crescent(mesh: SpellMesh) {
        val offset = 2 * radius * (1 - m.transit)
        val c = cos(TRANSIT_ANGLE)
        val s = sin(TRANSIT_ANGLE)
        var left = center
        var right = center
        for (k in 0..80) {
            val a = PI * (k / 80.0 - .5)
            val y = radius * sin(a)
            val x = radius * cos(a)
            fun row(u: Double) = Vec3(u * c - y * s, height + u * s + y * c, -.08)
            val p = row(maxOf(-x, x - offset))
            val q = row(x)
            if (k > 0) mesh.panel(left, p, q, right, WHITE, blend(0xffeda4, GOLD, m.transit))
            left = p
            right = q
        }
    }

    private fun incision(mesh: SpellMesh) {
        val v = Vec3(cos(EclipseMotion.CUT_ANGLE), sin(EclipseMotion.CUT_ANGLE), .0)
        val mid = center.add(.0, .0, -.49)
        val size = m.fissure
        val end = v.scale((radius + 14.0) * size)
        val across = Vec3(-v.y, v.x, .0)
        for (side in listOf(-1.0, 1.0)) {
            val tip = mid.add(end.scale(side))
            val lip = mid.add(across.scale(side * m.cutHit * 1.21))
            mesh.stroke(lip, tip, 1.34 * m.cutHit, GOLD, .0, WHITE)
            mesh.stroke(mid, tip, .78 * size, WHITE, .0, WHITE)
            if (m.cutHit > .01) {
                val knot = mid.add(v.scale(radius * side))
                glint(mesh, knot, 1.66 * m.cutHit, 7 * m.cutHit, GOLD)
                for (j in 0 until 28) {
                    val phase = j * 2.39996
                    val r = (.32 + j / 8.0) * (.6 + ease((m.cut + .5) / 5))
                    spark(mesh, knot.add(v.scale(side * r)).add(across.scale(sin(phase) * r)),
                        (.16 + .17 * cos(phase) * cos(phase)) * m.cutHit, if (j % 3 == 0) GOLD else WHITE)
                }
            }
        }
    }

    private fun spark(mesh: SpellMesh, p: Vec3, size: Double, tint: Int) {
        if (size < .025) return
        mesh.grain(p, size, tint)
    }

    private fun glint(mesh: SpellMesh, p: Vec3, size: Double, span: Double, tint: Int) {
        val core = p.add(.0, .0, -.55)
        for (side in -1..1 step 2) {
            mesh.stroke(core, core.add(side * span, .0, .0), size * .42, WHITE, .0, tint)
            mesh.stroke(core, core.add(.0, side * size * 2.9, .0), size * .51, WHITE, .0, tint)
            if (mesh.pixelSamples) {
                for (i in 0..6) {
                    val t = i / 7.0
                    spark(mesh, core.add(side * span * t, .0, -.1), size * .48 * (1 - t), WHITE)
                }
            }
        }
    }

    // The last contact opens into a diffraction star. The wings peak on the
    // hit, the smaller glints travel along them, then the tips break up first.
    private fun lastLight(mesh: SpellMesh) {
        val core = center.add(.0, .0, -.65)
        val size = m.starCore * (.68 + .32 * m.flash)
        val travel = ease((m.close + 1.5) / 8.5)
        for (side in -1..1 step 2) {
            if (size > .015) {
                val knee = core.add(side * 1.7 * size, .0, .0)
                val shoulder = core.add(side * 12 * size, .0, .0)
                mesh.stroke(core, knee, 5.6 * size, WHITE, 2.1 * size)
                mesh.stroke(knee, shoulder, 2.1 * size, WHITE, .38 * size, 0xffe7ad)
                mesh.stroke(core, core.add(.0, side * 15 * size, .0), 1.85 * size, WHITE, .0, GOLD)
                for (dy in -1..1 step 2) {
                    val end = core.add(side * 6 * size, dy * 4.8 * size, .0)
                    if (mesh.pixelSamples) {
                        // A sub-grid ray can otherwise vanish when the star is between two rows.
                        for (j in 1..9) {
                            val t = j / 10.0
                            spark(mesh, core.lerp(end, t), (.5 - .37 * t) * size, blend(WHITE, ICE, t))
                        }
                    } else mesh.stroke(core, end, .42 * size, WHITE, .0, ICE)
                }
            }
            if (m.starSpan > .1) {
                if (!mesh.pixelSamples) {
                    val shoulder = core.add(side * .38 * m.starSpan, .0, .04)
                    val end = core.add(side * m.starSpan, .0, .04)
                    mesh.stroke(core.add(.0, .0, .04), shoulder, .59 * m.starLight, WHITE, .32 * m.starLight)
                    mesh.stroke(shoulder, end, .32 * m.starLight, WHITE, .09 * m.starLight, ICE)
                }
                val pulse = 4 * travel * (1 - travel)
                if (pulse > .01) {
                    glint(mesh, core.add(side * 88 * travel, .0, .0), 1.24 * pulse, 10 * pulse, ICE)
                }
            }
            starDust(mesh, core, side)
        }
    }

    private fun starDust(mesh: SpellMesh, core: Vec3, side: Int) {
        // Keep samples in place as the edge retreats. The pixel staff uses
        // these same grains as the spine of the star before they detach.
        val step = (if (mesh.pixelSamples) .45 else if (mesh.crowded) 1.1 else .68) * mesh.spacing
        for (i in 1..(EclipseMotion.STAR_REACH / step).toInt()) {
            val x = i * step
            val u = x / EclipseMotion.STAR_REACH
            if (m.close < .0 && x > m.starSpan) break
            val seed = sin(i * 13.71 + side * 2.8)
            val lane = cos(i * 5.17 - side * .74)
            val release = 4 + 11 * (1 - u) + 1.4 * seed
            val drift = ease((m.close - release) / 9)
            if (drift >= 1.0) continue
            val spine = mesh.pixelSamples && i % 4 != 0
            val rise = if (spine) .0 else (.2 + 1.65 * seed * seed) * m.starLight
            val p = core.add(side * (x + drift * (3 + 9 * seed)),
                lane * (rise + drift * (4 + 15 * seed * seed)), -.1 + drift * 7 * seed)
            val flicker = .5 + .5 * sin(i * 2.33 - m.close * .82)
            val size = if (spine) .42 - .21 * u else .11 + .21 * flicker
            val tint = blend(if (lane > .0) GOLD else ICE, WHITE, if (spine) 1 - drift - .5 * u else flicker)
            spark(mesh, p, size * (1 - drift) * (1 - .32 * u), tint)
            if (spine && u < .52 && i % 2 == 1) {
                val fringe = (1 - u / .52) * (1 - drift)
                val dy = .58 + .7 * seed * seed * fringe + 3 * drift
                spark(mesh, p.add(.0, dy, .0), .29 * fringe, GOLD)
                spark(mesh, p.add(.0, -dy, .0), .24 * fringe, ICE)
            }
        }
    }

    // The brightest knots rotate in step with the nine blades of the iris.
    // Each particle lives for one trip outwards; it is dark at both endpoints.
    private fun prominences(mesh: SpellMesh) {
        val strength = m.corona * m.remaining
        if (mesh.pixelSamples) {
            // Two loose trails orbit just outside the dark grains. Their drift
            // stays independent of the emitter lattice, even with a still camera.
            for (i in 0 until (384 / mesh.spacing).toInt()) {
                val a = i * 2.399963 + age * (if (i % 2 == 0) .011 else -.015)
                val heat = glare(a)
                val b = .5 + .5 * sin(11.71 * i + .136 * age)
                val d = .39 + b * b * (1.1 + 1.3 * heat)
                val p = limb(a, d * m.dawn, -.16)
                val size = (.34 - .13 * b + .15 * heat) * strength
                spark(mesh, p, size, blend(WHITE, tint, b))
            }
        }
        for (i in 0 until (432 / mesh.spacing).toInt()) {
            val t = (i * .61803399 + age * (.017 + .004 * sin(i * 2.79))) % 1.0
            val a = i * 2.399963 + .074 * t * t + .006 * age
            val heat = glare(a)
            val reach = 1.5 + 6.1 * heat + 4.1 * sin(i * 15.951)
            val curl = .05 * sin(4 * a + wind) + .36 * m.refraction
            val r = .38 + t * abs(reach) * (1 + .85 * m.refraction)
            val point = limb(a + curl * t, r, .16 + .25 * t)
            val weight = strength * sin(PI * t) * (.65 + heat)
            if (i % 5 == 0 && !mesh.pixelSamples) {
                mesh.stroke(limb(a + curl * t * .51, r * .51, .12), point, weight * .11, WHITE, .0, tint)
            } else {
                spark(mesh, point, (.172 + .095 * cos(i * 16.61)) * weight, blend(WHITE, tint, t))
            }
        }
        if (m.refraction > .0) for (i in 0..8) {
            val a = m.azimuth + i * TURN / 9
            val size = m.refraction * strength
            var last = limb(a, .21, -.11)
            var blade = limb(a, -.2, -.51)
            for (j in 1..16) {
                val t = j / 16.0
                val next = limb(a + .42 * t * t * size, .21 + size * (3.8 * t + 1.6 * sin(PI * t)), -.11)
                mesh.stroke(last, next, size * .49 * (1 - t), WHITE, size * .39 * (1 - t), ICE)
                last = next
                if (m.foldHit > .01) {
                    // The nine hooks turn into the shadow on the same frame as the lower iris.
                    val inner = limb(a - t * t * .94, -radius * .86 * t * m.foldHit, -.51)
                    mesh.stroke(blade, inner, (1.06 - t) * m.foldHit, ICE, (.99 - .94 * t) * m.foldHit, WHITE)
                    blade = inner
                }
            }
        }
    }

    private fun trail(t: Double): Double {
        val arrive = ease((age - 48 - 24 * t) / 11)
        val leave = ease((m.close + 6 - 19 * t) / 15)
        return arrive * (1 - leave) * (1 - t * t)
    }

    // The stream bends around the far side of the moon. Its two edges travel
    // at different speeds and move in depth as the passing wave overtakes them.
    private fun path(side: Int, t: Double, lane: Double): Vec3 {
        val run = 6 * t - wind + .42 * lane
        val bend = sin(run) * t * (1 - t) * 6
        val wave = 1.0 / (1 + 3 * abs(m.cut - t * 12))
        // As the disc shuts, pull the roots up into the seam and release
        // them outwards, leaving no rectangular cut where the shadow was.
        val pull = (1 - m.remaining) * (1 - ease(t / .46))
        val x = side * (8.2 * (1 - pull) + 49 * t)
        val bow = -5.5 + 3.9 * t + 18 * t * t * t + bend
        val fan = lane * (1.1 + 9.3 * t * t + sin(run * 1.28) + m.refraction * sin(t * PI) * 3)
        val y = height + (bow + fan + side * (1.2 * m.refraction + .57 * wave)) * (1 - pull)
        return Vec3(x, y, 1.5 + 4 * sin(t * PI) + lane * 1.35 + 2 * t * cos(run))
    }

    private fun streams(mesh: SpellMesh) {
        for (side in -1..1 step 2) {
            for (lane in -1..1) {
                val main = lane == 0
                val tint = if (lane < 0) ICE else GOLD
                var last = path(side, .0, lane.toDouble())
                val width = if (main) .58 else .13
                var w = width * trail(.0)
                for (i in 1..80) {
                    val t = i / 80.0
                    val d = width * trail(t) * (1 + .32 * sin(17 * t - .24 * age + lane))
                    val next = path(side, t, lane.toDouble())
                    if (w + d > .035 && (main || !mesh.pixelSamples)) {
                        mesh.stroke(last, next, w, if (main) WHITE else tint, d, tint)
                    }
                    w = d
                    last = next
                }
            }
            for (i in 0 until (530 / mesh.spacing).toInt()) {
                val lane = sin(i * 7.413) * (.28 + .72 * cos(i * 2.644))
                val speed = .005 + .0028 * cos(i * 37.311)
                val t = (i * .61803399 + age * speed) % 1.0
                val life = trail(t)
                if (life < .02) continue
                val u = sin(i * 13.23)
                val spread = .28 + 2.4 * t + 8.0 * ease((m.close + 2 - 16 * t) / 14)
                val dust = path(side, t, lane).add(.0, u * spread, sin(i * 2.71) * spread)
                val hot = .5 + .5 * cos(18 * t - .19 * age + lane)
                val size = life * (.14 + .16 * hot + .08 * sin(i * 1.7))
                val shade = blend(if (lane < -.24) ICE else GOLD, WHITE, hot)
                if (i % 17 == 0 && !mesh.pixelSamples) {
                    val tail = path(side, maxOf(.0, t - .055), lane).add(.0, u * spread, sin(i * 2.71) * spread)
                    mesh.stroke(dust, tail, size * .73, shade, .0, WHITE)
                } else spark(mesh, dust, size, shade)
            }
        }
    }

    /** Only the original staff gets scattered light. The pixel staff keeps
     * the same contact points and throws larger, individually visible sparks. */
    override fun light(mesh: EclipseLight) {
        if (age <= START || age >= END) return
        if (m.remaining > .0) {
            val tint = blend(0xff8736, 0x66baff, m.refraction)
            val power = m.dawn * m.remaining
            var root = center
            var mid = center
            var end = center
            for (k in 0..SLICES) {
                val a = STEP * k
                val heat = glare(a)
                val spike = .76 + .17 * sin(23 * a + wind) + .12 * cos(37 * a - wind)
                val size = (1.1 + heat) * spike * m.dawn
                val x = limb(a, .0, .1)
                val y = limb(a, 2.6 * size, .1)
                val z = limb(a, 11 * size, .1)
                if (k > 0) {
                    mesh.glow(root, x, y, mid, tint, .86 * power, .21 * power)
                    mesh.glow(mid, y, z, end, tint, .21 * power)
                }
                root = x
                mid = y
                end = z
            }
            if (m.transit < 1.0) {
                val p = limb(TRANSIT_ANGLE, radius * (m.transit - 1), -.26)
                bloom(mesh, p, 15.0, 15.0, WHITE, .65 * power * (1 - m.transit))
            }
            if (contactLight > .0) {
                val p = limb(contact, .4, -.38)
                bloom(mesh, p, 8.2, 8.2, GOLD, .65 * contactLight)
                bloom(mesh, p, 22.0, 1.5, 0xff9053, .57 * contactLight)
            }
        }
        if (m.corona > .0) for (side in -1..1 step 2) {
            var last = path(side, .0, .0)
            for (i in 1..64) {
                val t = i / 64.0
                val next = path(side, t, .0)
                val power = trail(t) * (1 - (1 - m.remaining) * (1 - ease(t / .18)))
                for (dir in -1..1 step 2) {
                    val h = dir * (3.6 + t * 5.4)
                    mesh.glow(last, next, next.add(.0, h, .0), last.add(.0, h, .0),
                        if (dir > 0) GOLD else ICE, .31 * power)
                }
                last = next
            }
        }
        if (m.cutHit > .0) bloom(mesh, center.add(.0, .0, -.74), 16.0, 3.2, GOLD, .76 * m.cutHit)
        if (m.foldHit > .0) bloom(mesh, center.add(.0, .0, -.75), 14.0, 14.0, ICE, .48 * m.foldHit)
        if (m.starCore > .0) {
            val p = center.add(.0, .0, -.82)
            val power = m.starCore * (.59 + .41 * m.flash)
            if (m.starLight > .0) {
                bloom(mesh, p, m.starSpan * 1.1, 2.8, ICE, .86 * m.starLight)
                bloom(mesh, p, m.starSpan * .79, 6.0, GOLD, .46 * m.starLight)
            }
            bloom(mesh, p, 18.0, 13.0, 0xffb651, .87 * power)
            bloom(mesh, p, 2.7, 22.0, WHITE, power)
        }
    }

    private fun bloom(mesh: EclipseLight, p: Vec3, width: Double, height: Double, tint: Int, strength: Double) {
        var last = p.add(width, .0, .0)
        for (i in 1..40) {
            val a = i * TURN / 40
            val next = p.add(width * cos(a), height * sin(a), .0)
            val u = p.lerp(last, .31)
            val v = p.lerp(next, .31)
            mesh.glow(p, p, u, v, tint, strength, strength * .31)
            mesh.glow(u, v, next, last, tint, strength * .31)
            last = next
        }
    }

    companion object {
        const val START = 34.0
        const val END = SpellTiming.CLOSE + 28.0
        const val DEPTH = 46.0
        const val PITCH = -.37
        const val Y = 12.6
        const val RADIUS = 12.7
        private const val TRANSIT_ANGLE = -.84
        private const val TURN = 2 * PI
        private const val SLICES = 160
        private const val STEP = TURN / SLICES
        private const val WHITE = 0xfffdeb
        private const val GOLD = 0xffbd57
        private const val ICE = 0x91e5ff
    }
}
