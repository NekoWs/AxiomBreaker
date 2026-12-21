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

    fun selection(pos: BlockPos, radius: Int = Grasp.RADIUS) {
        val p = Vec3.atCenterOf(pos).add(.0, .546, .0)
        val corners = square(p, radius + .5, radius + .5)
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
        val pulse = if (landing) 1 - ease((t - 1) / 8.0) else .0
        val surge = if (field.lifting) field.speed else pulse
        if (box != null) {
            val skin = if (field.lifting) .72 + .28 * surge else if (field.charging) .83 else .89 * pulse
            if (skin > .01 && effects > .0) boundary(box, skin * effects, surge)
            edges(box, surge, field.charging)
            if (field.lifting && h > .01) {
                if (effects > .0 && field.signal.owner == Minecraft.getInstance().player?.uuid)
                    GlassOptics.grasp(20, box.center, Vec3.ZERO, Vec3.ZERO, t, .48,
                        effects * (.26 + .71 * surge) * ease(h / .78))
                frame.layer("shear", glow, ProceduralPriority.OUTLINE) { shear(it, box, h, surge) }
            }
        }
        if (field.lifting || landing && t < 16) {
            frame.layer("incision", glow, ProceduralPriority.OUTLINE) { c ->
                if (field.lifting) incision(c, Vec3.atCenterOf(field.signal.anchor).add(.0, .55, .0), h, surge, box?.xsize?.times(.5) ?: 4.5)
                else if (box != null) settle(c, box.center.add(.0, box.ysize * .5, .0), box.xsize * .5, box.ysize)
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
        if (field.charging) charge(field)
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

    private fun edges(box: AABB, surge: Double, charging: Boolean) {
        val top = square(box.center.add(.0, .5 * box.ysize, .0), .5 * box.xsize, .5 * box.zsize)
        val base = top.map { it.add(.0, -box.ysize, .0) }
        val w = (.035 + box.center.distanceTo(camera) * .00065).coerceAtMost(.113) * (1 + .45 * surge)
        val tint = if (charging) GOLD else CYAN
        fun lines(c: ProceduralCanvas, lit: Boolean) {
            fun edge(a: Vec3, b: Vec3, index: Int) {
                val u = (t * .025 + index * .227) % 1
                if (lit) {
                    c.stroke(a, b, w * 7.2, BLUE, .21 + surge * .19)
                    c.stroke(a, b, w * 3.3, if (charging && index in 4..7) GOLD else CYAN, .33 + surge * .2)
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

    private fun incision(c: ProceduralCanvas, p: Vec3, height: Double, speed: Double, radius: Double) {
        val corners = square(p, radius, radius)
        val strength = .35 + .65 * ease(height / 2.4)
        for (i in 0..3) {
            val a = corners[i]
            val b = corners[(i + 1) % 4]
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
        val amount = field.count
        if (amount <= 0) return
        val f = field.fraction.coerceIn(.0, 1.0)
        val power = Grasp.power(amount)
        val compression = ease((f - .70) / .30)
        // Hold a substantial stellar envelope even at maximum density.
        // Only release collapses the envelope into the outgoing beam.
        val distance = camera.distanceTo(at)
        val span = min(5.5 + 36.0 * power, max(3.0, distance * .36))
        val envelope = 1 - .92 * field.collapse
        val r = span * (1 - .40 * compression) * envelope
        val (right, up) = basis(at)
        if (effects > .0)
            GlassOptics.grasp(20, at, Vec3.ZERO, Vec3.ZERO, t, power, effects * (.48 + .52 * sqrt(f)))
        if (effects > .0 && field.signal.owner == Minecraft.getInstance().player?.uuid)
            GlassOptics.grasp(23, at, Vec3.ZERO, Vec3.ZERO, t, compression,
                effects * (.14 + .76 * sqrt(f)) * (1 - .74 * field.collapse))
        billboard(14, at, r * 3.4, t, f, 1.0)
        frame.layer("conversion", glow, ProceduralPriority.OUTLINE) { c ->
            // Sample recently consumed voxels at a fixed cost, independent of selection size.
            val first = Grasp.converted((field.elapsed - 11).coerceAtLeast(0), field.signal.total, field.order.size)
            val count = amount - first
            val budget = if (crowded) 68 else 144
            if (count > 0) for (i in 0 until min(count, budget)) {
                val seed = i * 43 + 91
                val index = first + ((i + noise(seed)) * count / min(count, budget)).toInt().coerceAtMost(count - 1)
                val start = Vec3.atCenterOf(field.order[index])
                val u = ((t * (.035 + .023 * noise(seed + 4))) + noise(seed)) % 1
                val bow = right.scale((noise(seed + 5) - .5) * span * 2).add(up.scale((noise(seed + 7) - .5) * span))
                fun path(v: Double) = start.lerp(at, ease(v)).add(bow.scale(sin(PI * v)))
                val strength = sin(PI * u) * (1 - .42 * compression) * envelope
                val p = path(u)
                val q = path(max(.0, u - .045))
                val w = .07 + .2 * power
                c.stroke(p, q, w * 4, BLUE, strength * .64, .0, .0)
                c.stroke(p, q, w, if (i % 3 == 0) PEARL else WHITE, strength, .0, .0)
                c.spark(p, w * 1.2, WHITE, strength)
            }
            // Radial corona is drawn inward as the material reaches peak density.
            for (i in 0..if (crowded) 45 else 106) {
                val u = (noise(i * 11) + t * (.022 + .04 * noise(i * 71))) % 1
                val theta = noise(i * 39) * TAU + .02 * t
                val direction = right.scale(cos(theta)).add(up.scale(sin(theta)))
                val distance = r + span * (.22 + noise(i * 21) * 1.9) * (1 - u)
                val p = at.add(direction.scale(distance))
                val tip = at.add(direction.scale(distance + span * (.07 + .3 * noise(i + 13))))
                val k = sin(PI * u) * (1 - .22 * compression) * envelope
                c.stroke(p, tip, .025 + .14 * power, if (i % 4 == 0) GOLD else ICE, k, .0, .0)
            }
            val axis = right.cross(up)
            for (i in 0..2) {
                val theta = t * (.018 + .009 * i) + i * TAU / 3
                val a = right.scale(cos(theta)).add(up.scale(sin(theta)))
                val b = right.scale(-sin(theta) * .53).add(up.scale(cos(theta) * .53))
                    .add(axis.scale(if (i % 2 == 0) .85 else -.85))
                val radius = span * (.91 + i * .17) * envelope
                val phase = -t * (.10 + .026 * i) + i * 2.1
                c.ring(at, a, b, radius, span * .019 * envelope, BLUE, .66, phase, .81, 56)
                c.ring(at, a, b, radius, span * .0045 * envelope, if (i == 1) GOLD else ICE,
                    .91, phase, .81, 56)
            }
            c.disc(at, right, up, r * .53, WHITE, .97, .86, 48)
            c.star(at, max(.12, r * .21), CYAN, .92, 2.6 + 2.4 * compression)
            for (sign in signs) {
                val end = at.add(right.scale(sign * span * (1.45 + compression * 1.8) * envelope))
                c.stroke(at, end, span * .09 * envelope, BLUE, .72, .0, .0)
                c.stroke(at, end, span * .018 * envelope, WHITE, .99, .0, .0)
            }
        }
    }
}
