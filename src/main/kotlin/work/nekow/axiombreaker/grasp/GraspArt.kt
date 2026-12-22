package work.nekow.axiombreaker.grasp

import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.axiombreaker.rift.noise
import work.nekow.particledrawing.api.procedural.*
import kotlin.math.*

internal class GraspArt(frame: ProceduralFrame, origin: Vec3) : GraspBrush(frame, origin) {
    private val effects = Minecraft.getInstance().options.screenEffectScale().get()

    private fun square(p: Vec3, x: Double, z: Double) = arrayOf(
        p.add(-x, .0, -z), p.add(x, .0, -z), p.add(x, .0, z), p.add(-x, .0, z)
    )

    fun selection(pos: BlockPos, radius: Int = Grasp.EDGE / 2) {
        val edge = Grasp.edge(radius)
        val bias = if (edge % 2 == 0) -.5 else .0
        val p = Vec3.atCenterOf(pos).add(bias, .546, bias)
        val corners = square(p, edge * .5, edge * .5)
        val w = max(.034, p.distanceTo(camera) * .00175)
        frame.layer("selection", alpha, ProceduralPriority.OUTLINE) { c ->
            for (i in corners.indices) {
                val a = corners[i]
                val b = corners[(i + 1) % 4]
                c.stroke(a, b, w * 2.8, INK, .84)
                c.stroke(a, b, w, CYAN, .98)
                for (s in signs) {
                    val tip = a.add(if (s > 0) .0 else (p.x - a.x) * .26, .012,
                        if (s > 0) (p.z - a.z) * .26 else .0)
                    c.stroke(a, tip, w * 2.4, WHITE, 1.0)
                }
            }
        }
        frame.layer("corner_light", glow) { c ->
            for (i in corners.indices) {
                val a = corners[i]
                val b = corners[(i + 1) % 4]
                c.stroke(a, b, w * 6.6, BLUE, .32)
                c.stroke(a, b, w * 2.4, ICE, .48)
                c.star(a, w * 5.3, CYAN, .79)
                val f = (t * .018 + i * .25) % 1
                c.star(a.lerp(b, f), w * 2.9, CYAN, sin(PI * f))
                for (j in 1..8) {
                    val tick = a.lerp(b, j / 9.0)
                    val inner = p.subtract(a.lerp(b, .5)).scale(if (j % 3 == 0) .052 else .026)
                    c.stroke(tick, tick.add(inner), w * .75, ICE, .95, .006, .38)
                }
            }
        }
    }

    fun field(field: GraspClient.Field) {
        val landing = field.signal.phase == GraspSignal.Phase.LAND
        val h = field.height
        val box = field.bounds?.move(.0, h, .0)
        if (box != null) GlassOptics.cloudSpan(box)
        val pulse = if (landing) 1 - ease((t - 1) / 8.0) else .0
        val surge = if (field.lifting) field.speed else pulse
        if (box != null) {
            val converting = field.charging || field.paused
            val skin = if (field.lifting) .72 + .28 * surge else if (converting) .83 * field.activity else .89 * pulse
            if (skin > .01 && effects > .0) boundary(box, skin * effects, surge)
            edges(box, surge, field.activity, if (converting) field.lightTime else t)
            if (field.lifting && h > .01) {
                if (effects > .0 && field.signal.owner == Minecraft.getInstance().player?.uuid)
                    GlassOptics.grasp(20, box.center, Vec3.ZERO, Vec3.ZERO, t, .48,
                        effects * (.26 + .71 * surge) * ease(h / .78))
                frame.layer("shear", glow, ProceduralPriority.OUTLINE) { shear(it, box, h, surge) }
            }
        }
        if (field.lifting || landing && t < 16) {
            frame.layer("incision", glow, ProceduralPriority.OUTLINE) { c ->
                if (box != null) ceiling(c, box, field.ceilingAge)
                if (box != null && field.lifting) {
                    val plane = Vec3(box.center.x, field.signal.anchor.y + 1.046, box.center.z)
                    incision(c, plane, h, surge, box, field)
                } else if (box != null) settle(c, box.center.add(.0, box.ysize * .5, .0), box.xsize * .5, box.ysize)
            }
        }
        if ((field.lifting || landing) && box != null && field.severAge in .0..1.1) {
            sever(box, field.severAge)
            if (field.signal.owner == Minecraft.getInstance().player?.uuid && field.severAge < .39) {
                val pos = box.center.add(.0, -box.ysize * .5, .0)
                val glint = if (Minecraft.getInstance().options.hideLightningFlash().get()) .0 else 1.0
                GlassOptics.grasp(22, pos, Vec3.ZERO, Vec3.ZERO, field.severAge, glint,
                    effects * (1 - ease(field.severAge / .39)))
            }
        }
        if (field.charging || field.paused) charge(field)
    }

    private fun boundary(box: AABB, power: Double, surge: Double) {
        val center = box.center
        val x = X.scale(.5 * box.xsize)
        val y = Y.scale(.5 * box.ysize)
        val z = Z.scale(.5 * box.zsize)
        fun pane(n: Vec3, right: Vec3, up: Vec3) {
            val facing = if (camera.subtract(center).dot(n) > .0) 1.0 else -1.0
            val at = center.add(n.scale(facing * 1.004))
            GlassOptics.grasp(13, at, right.scale(1.0 / .86), up.scale(1.0 / .86), t, surge, power)
        }
        pane(x, z, y)
        pane(y, x, z)
        pane(z, x, y)
    }

    private fun edges(box: AABB, surge: Double, activity: Double, phase: Double) {
        val top = square(box.center.add(.0, .5 * box.ysize, .0), .5 * box.xsize, .5 * box.zsize)
        val base = top.map { it.add(.0, -box.ysize, .0) }
        val w = (.035 + box.center.distanceTo(camera) * .00065).coerceAtMost(.113) * (1 + .45 * surge)
        val tint = net.minecraft.util.ARGB.srgbLerp(activity.toFloat(), CYAN, GOLD)
        fun lines(c: ProceduralCanvas, lit: Boolean) {
            fun edge(a: Vec3, b: Vec3, index: Int) {
                val u = (phase * .025 + index * .227) % 1
                if (lit) {
                    c.stroke(a, b, w * 7.2, BLUE, .21 + surge * .19)
                    c.stroke(a, b, w * 3.3, if (index in 4..7) tint else CYAN, .33 + surge * .2)
                    c.stroke(a, b, w, WHITE, .78)
                    c.stroke(a.lerp(b, max(.0, u - .24)), a.lerp(b, u), w * 1.2, tint, .0, w * 2.5, .88)
                    c.star(a.lerp(b, u), w * 2.8, tint, sin(PI * u))
                } else {
                    c.stroke(a, b, w * 3.2, INK, .92)
                    c.stroke(a, b, w * 1.6, BLUE, .98)
                    c.stroke(a, b, w * .76, WHITE, 1.0)
                    val span = min(.31, .88 / max(a.distanceTo(b), .1))
                    c.stroke(a, a.lerp(b, span), w * 2.65, ICE, .98)
                    c.stroke(b, b.lerp(a, span), w * 2.65, ICE, .98)
                }
            }
            for (i in 0..3) {
                val next = (i + 1) % 4
                edge(top[i], top[next], i)
                edge(base[next], base[i], i + 4)
                edge(base[i], top[i], i + 8)
                if (lit) {
                    c.star(top[i], w * (5.0 + 2.9 * surge), tint, .9, 1.5)
                    c.star(base[i], w * 4.8, CYAN, .82)
                }
            }
        }
        frame.layer("edges", alpha, ProceduralPriority.OUTLINE) { lines(it, false) }
        frame.layer("glints", glow) { lines(it, true) }
    }

    /** Short, detached dislocations of the sky carry the lift's momentum.
     * No strand or panel ever stretches between the two halves of the cut. */
    private fun shear(c: ProceduralCanvas, box: AABB, h: Double, speed: Double) {
        val center = box.center
        val corners = square(center, box.xsize * .5, box.zsize * .5)
        val impulse = ease(h / .85) * (.28 + .72 * sqrt(speed))
        val altitude = box.ysize
        val (right, up) = basis(center)
        for (i in 0..3) {
            val edge = corners[i]
            val adjacent = corners[(i + 1) % 4]
            val along = adjacent.subtract(edge).normalize()
            val normal = edge.lerp(adjacent, .5).subtract(center).normalize()
            val visible = camera.subtract(edge).dot(normal) > .0
            val out = edge.subtract(center).normalize()
            for (j in 0..8) {
                val index = 85 * i + 139 * j + 1
                val seed = noise(index)
                val u = (seed + h * (.031 + .065 * noise(27 + index))) % 1
                val d = .36 + noise(43 + index) * (1.8 + speed * 1.12)
                val anchor = edge.add(out.scale(d)).add(.0, (u - .5) * altitude, .0)
                val a = impulse * sin(PI * u).pow(.6)
                val length = (.4 + noise(index + 52) * 1.56) * max(1.0, box.xsize / 9)
                if (j % 3 == 0 && (!crowded || j % 2 == 0)) {
                    val thickness = .05 + .22 * noise(74 + index)
                    GlassOptics.grasp(21, anchor, right.scale(length), up.scale(thickness), h, seed, a * effects)
                }
                if (j % 3 == 0) {
                    val p = anchor.add(right.scale(length * .78))
                    c.star(p, .16 + .16 * seed, if (j == 0) PEARL else ICE, a)
                }
                c.stroke(anchor, anchor.add(right.scale(length * 1.85)), .047, ICE, a, .0, .0)
            }
            if (!visible) continue
            for (s in signs) {
                val vertex = edge.add(.0, s * altitude * .5, .0)
                val point = vertex.add(out.scale(.45 + .22 * speed)).add(.0, s * .32, .0)
                val tip = point.add(along.scale(2.1 + speed * 1.9))
                c.stroke(point, tip, .13, BLUE, impulse, .02, .0)
                c.stroke(point, tip, .046, WHITE, impulse, .012, .06 * impulse)
                c.stroke(point, point.add(.0, -s * 1.75, .0), .057, CYAN, impulse, .012, .0)
                c.star(point, .42, ICE, impulse, 1.5)
            }
            for (j in 0..36) {
                val index = 71 * j + 83 * i
                val seed = noise(index + 225)
                val u = (noise(447 + index) + .078 * h) % 1
                val dist = .39 + 3.2 * seed
                val p = edge.lerp(adjacent, noise(index + 721)).add(normal.scale(dist))
                    .add(.0, (u - .5) * altitude, .0)
                val a = impulse * sin(PI * u)
                c.spark(p, .044 + seed * .082, if (j % 7 == 0) GOLD else WHITE, a)
                c.stroke(p, p.add(.0, -.36 - .94 * speed, .0), .041, ICE, a * .79, .0, .0)
            }
        }
    }

    private fun incision(c: ProceduralCanvas, p: Vec3, height: Double, speed: Double, box: AABB,
                         field: GraspClient.Field) {
        val corners = square(p, box.xsize * .5, box.zsize * .5)
        val cut = ease(field.cutAge / .17)
        val strength = .35 + .65 * ease(height / 2.4)
        val tremor = field.tremorAge
        if (tremor in .0.. .27) {
            val impulse = 1 - tremor / .27
            c.ring(p, X, Z, box.xsize * .5 * (1.62 - impulse), .31 * impulse, WHITE, impulse, steps = 88)
        }
        for (i in 0..3) {
            val a = corners[i]
            val b = corners[(i + 1) % 4]
            if (cut < 1) {
                val tip = a.lerp(b, cut)
                val plunge = min(box.ysize, 8.0) * (1 - cut)
                c.stroke(tip.add(.0, plunge, .0), tip.add(.0, -plunge, .0), .24, ICE, .88)
                c.stroke(a, tip, .76, CYAN, .87)
                c.stroke(a, tip, .19, WHITE, 1.0)
                c.star(tip, .62 + box.xsize * .045, WHITE, 1.0, 2.6)
                continue
            }
            c.stroke(a, b, .46, BLUE, .42 * strength)
            c.stroke(a, b, .17, CYAN, .76 * strength)
            c.stroke(a, b, .048, WHITE, strength)
            c.star(a, .24 + .35 * speed, CYAN, strength)
            // The displaced crest travels outward over the cut plane. It never
            // bridges back to the lifted volume, regardless of how slowly it moves.
            val n = a.lerp(b, .5).subtract(p).normalize()
            for (j in 0..4) {
                val d = .08 + (j + 1) * (.14 + min(.52, height * .036))
                val q = n.scale(d)
                val k = .46 * (1 - j / 5.0) * (.23 + speed)
                c.stroke(a.add(q), b.add(q), .042 + .1 * speed, if (j == 0) ICE else BLUE, k)
            }
            for (j in 1..28) {
                val seed = 41 * j + i * 73
                val u = (noise(seed) + t * (.025 + .031 * noise(seed + 13))) % 1
                val on = a.lerp(b, noise(seed + 7)).add(n.scale(.11 + u * u * 2.5))
                val q = on.add(.0, .03 + .45 * sin(PI * u), .0)
                c.stroke(q, q.add(n.scale(.06 + .24 * speed)), .031,
                    if (j % 6 == 0) GOLD else ICE, sin(PI * u) * (.4 + .6 * speed), .006, .0)
            }
        }
    }

    private fun ceiling(c: ProceduralCanvas, box: AABB, stop: Double) {
        val radius = box.xsize * .5
        if (stop in .0.. .61) {
            val fade = exp(-6.2 * stop)
            val top = box.center.add(.0, .5 * box.ysize + .05, .0)
            val spread = max(3.5, radius) * (1 - fade)
            for (j in 0..2) {
                val d = spread * (2.5 - j * .48)
                val rim = square(top, radius + d, .5 * box.zsize + d)
                for (i in rim.indices) {
                    val a = rim[i]
                    val b = rim[(i + 1) % 4]
                    c.stroke(a, b, radius * .23 * fade, BLUE, fade * .66)
                    c.stroke(a, b, radius * .05 * fade, if (j == 1) ICE else WHITE, fade)
                    c.star(a, radius * .22 * fade, WHITE, fade, 2.0)
                }
            }
            billboard(15, top, (radius + 2.5 * spread) / .80, stop * 20, .83, effects * fade)
        }
    }

    private fun settle(c: ProceduralCanvas, pos: Vec3, radius: Double, depth: Double) {
        for (j in 0..2) {
            val u = (t - j * 1.65) / 12.0
            if (u !in .0..1.0) continue
            val r = radius + (1 - (1 - u).pow(3)) * (6.4 - 1.45 * j)
            val a = (1 - u).pow(1.7)
            for (y in listOf(.0, -depth)) {
                val corners = square(pos.add(.0, y, .0), r, r)
                for (i in 0..3) {
                    val from = corners[i]
                    val to = corners[(i + 1) % 4]
                    c.stroke(from, to, .48 * a, BLUE, .62 * a)
                    c.stroke(from, to, .115 * a, if (j == 1) GOLD else WHITE, a)
                    c.star(from, .28, CYAN, a)
                }
            }
        }
    }

    private fun sever(box: AABB, age: Double) {
        val base = box.center.add(.0, -.5 * box.ysize, .0)
        val radius = box.xsize * .5
        val fade = exp(-5.6 * age)
        val expansion = radius * (1.0 + 2.4 * (1 - exp(-6.0 * age)))
        billboard(15, base, expansion * 1.25, age * 20, 1.0, effects * fade)
        frame.layer("sever", glow, ProceduralPriority.OUTLINE) { c ->
            val corners = square(base, radius, box.zsize * .5)
            for (i in corners.indices) {
                val from = corners[i]
                val to = corners[(i + 1) % 4]
                val side = to.subtract(from).normalize()
                val outward = from.lerp(to, .5).subtract(base).normalize()
                val extent = radius * (.6 + 2.4 * age)
                val a = from.subtract(side.scale(extent))
                val b = to.add(side.scale(extent))
                c.stroke(a, b, radius * .22 * fade, BLUE, .72 * fade)
                c.stroke(a, b, radius * .063 * fade, CYAN, fade)
                c.stroke(a, b, max(.03, radius * .009 * fade), WHITE, fade)
                val sweep = outward.scale(expansion - radius)
                c.stroke(from.add(sweep), to.add(sweep), radius * .035 * fade, ICE, fade)
                c.star(from, radius * .13 * fade, ICE, fade, 2.5)
                for (j in 0..22) {
                    val f = noise(i * 31 + j * 71)
                    val p = from.lerp(to, f).add(outward.scale(radius * age * (1 + f * 2)))
                    c.stroke(p, p.add(outward.scale(radius * (.11 + f * .25))), radius * .008, ICE, fade, .0, .0)
                }
            }
        }
    }

    private fun charge(field: GraspClient.Field) {
        val at = field.core
        val f = field.fraction
        val power = Grasp.power(field.signal.target)
        val r = min(Grasp.coreRadius(field.signal.target, f), max(.4, camera.distanceTo(at) * .12))
        val (right, up) = basis(at)
        val ready = field.ignited
        field.aim()?.let { GraspGuide(frame, field.center, at, it).draw(release = false) }
        val active = field.activity
        val idle = 1 - active
        val time = field.lightTime
        val tick = f * Grasp.DRAW
        val collapse = ease((tick - 40) / 20)
        val disc = if (ready) .0 else ease((tick - 3) / 14) * (1 - ease((tick - 54) / 6))
        val local = field.signal.owner == Minecraft.getInstance().player?.uuid
        val radius = GraspOrbit.radius(power)
        val reach = max(r * 2, radius * disc)
        GlassOptics.cloudSpan(AABB(at, at).inflate(reach))
        val pulse = .5 + .5 * sin(time * .17)
        val breath = sin(time * .151) + .29 * sin(time * .30 - .4)
        val core = r * if (ready) 1.0 + .024 * pulse
            else (1 + .21 * collapse - .39 * ease((tick - 57) / 5)) * (1 + idle * .079 * breath)
        if (effects > .0) {
            GlassOptics.grasp(29, at, Vec3.ZERO, Vec3.ZERO, core, power, effects * (.27 + .72 * f))
            if (local && active > .0)
                GlassOptics.grasp(23, at, Vec3.ZERO, Vec3.ZERO, tick, collapse,
                    effects * active * if (ready) .19 else .12 + .76 * f)
            if (disc > .0) GlassOptics.grasp(35, at, Vec3.ZERO, Vec3.ZERO, tick, radius,
                effects * disc * (.88 + .12 * active), field.orbitPhase * .25)
            billboard(14, at, core / .30, time, f, effects)
        }
        frame.layer("conversion", glow, ProceduralPriority.OUTLINE) { c ->
            val w = max(.036 + .064 * power, camera.distanceTo(at) * .00135) * (1 + .56 * collapse)
            GraspOrbit.trails(field.id, crowded, { point, size, light ->
                val scale = max(.15 * size, camera.distanceTo(point) * .0018)
                c.star(point, scale, 0x9ad7ff, light, 1.8)
            }) { head, tail, a, b ->
                c.stroke(head, tail, w * 3.2 * a, 0x83bbff, .27 * a, w * 3.2 * b, .27 * b)
                // Fade the tip in brightness before it becomes a broken
                // chain of subpixel pinpricks on the way into the star.
                val width = max(w, camera.distanceTo(head) * .0019)
                c.stroke(head, tail, width * (.62 + .38 * a), WHITE, .83 * a,
                    width * (.62 + .38 * b), .83 * b)
            }
            // Loose dust winds into the throat from both sides of the tilted
            // stream. The largest arcs are actual block tracks, not particles.
            val extent = (radius - core) * disc * (1 - collapse)
            for (i in 0 until if (crowded) 90 else 260) {
                val u = (noise(i * 17) + time * (.021 + .036 * noise(i * 53))) % 1
                val a = noise(i * 37) * TAU + u * (1.4 + 1.8 * collapse) + .034 * time
                val dir = right.scale(cos(a)).add(up.scale(sin(a)))
                val side = up.scale(cos(a)).subtract(right.scale(sin(a)))
                val reach = (1 - u) * (core * 1.8 + extent * active * (.28 + .84 * noise(i * 31)))
                val p = at.add(dir.scale(core * .91 + reach))
                val k = sin(PI * u) * if (ready) .36 else (.18 + .78 * f) * active
                val tail = p.add(dir.scale(.16 * reach)).subtract(side.scale(.12 * (core + reach)))
                val width = (.013 + .089 * noise(i * 23)) * (.27 + .79 * power)
                c.stroke(p, tail, width, if (i % 8 == 0) PEARL else WHITE, k, .0, .0)
                c.spark(p, width * 1.4, ICE, k)
            }
            c.disc(at, right, up, core * 1.85, 0x99cfff, .49, sides = 64)
            c.disc(at, right, up, core, WHITE, 1.0, .96, 64)
            // A suspended star sheds orbiting light, without pulling more
            // matter into it. Its phase carries across rapid re-presses.
            if (idle > .01) {
                val wisp = max(core * .032, camera.distanceTo(at) * .00145)
                for (i in 1..32) {
                    val a = noise(47 * i) * TAU + time * (.038 + .041 * noise(i * 71))
                    val d = core * (1.14 + 1.24 * noise(i * 39) + .12 * breath)
                    val h = .55 + .46 * noise(i * 17)
                    fun orbit(angle: Double) = at.add(right.scale(d * cos(angle)))
                        .add(up.scale(d * h * sin(angle)))
                    val p = orbit(a)
                    val k = idle * (.49 + .48 * sin(3 * a + i))
                    c.stroke(p, orbit(a - .27), wisp, ICE, k, .0, .0)
                    c.spark(p, wisp * 1.65, WHITE, k)
                }
            }
            if (ready) {
                for (i in 0 until 8) {
                    val angle = i * PI / 4.0
                    val d = right.scale(cos(angle)).add(up.scale(sin(angle)))
                    val len = when (i % 4) {
                        0 -> 2.86 + .23 * pulse
                        2 -> 1.91 + .17 * pulse
                        else -> 1.22 + .09 * pulse
                    }
                    val tip = at.add(d.scale(core * len))
                    c.stroke(at, tip, core * .51, ICE, .53, .0, .0)
                    c.stroke(at, tip, core * .119, WHITE, 1.0, .0, .28)
                }
            }
        }
    }
}
