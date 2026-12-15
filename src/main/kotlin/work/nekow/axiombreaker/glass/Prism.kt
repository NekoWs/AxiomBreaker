package work.nekow.axiombreaker.glass

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.*
import work.nekow.axiombreaker.glass.PrismMotion.Companion.STEPS
import work.nekow.axiombreaker.glass.PrismMotion.Triangle
import kotlin.math.*

/** The engraved edges, reflection paths and optical pass all use the same vertices. */
internal class Prism(private val origin: Manifestation, ground: GroundSurface) {
    private val fragments by lazy {
        PrismMotion(SpellTiming.CLOSE.toDouble(), origin.focusY, 1.0).flights(ground)
    }

    fun render(mesh: CanvasMesh, age: Double, distance: Double) {
        if (!GlassOptics.visible(origin)) return
        val motion = PrismMotion(age, origin.focusY, focusScale(distance))
        val lens = if (mesh.pixelSamples) null else GlassOptics.lens(origin)
        if (motion.m.close >= .0) {
            falling(mesh, motion, lens)
            return
        }
        val petals = Array(9) { motion.Petal(it) }
        // Preserve the same wake duration at every frame rate. The faster
        // closing arcs need finer angular steps than the straight attack lanes.
        val samples = when {
            age < 107 -> 0
            mesh.pixelSamples -> 5
            age < 135 -> if (mesh.crowded) 3 else 6
            mesh.crowded -> 8
            else -> 16
        }
        val history = Array(samples) { j ->
            PrismMotion(age - 1.92 * (j + 1) / samples, origin.focusY, focusScale(distance))
        }
        val mirrors = Array(9) { Vec3.ZERO }
        for (petal in petals) {
            if (petal.open < .001) continue
            val nodes = petal.nodes()
            mirrors[petal.index] = nodes[13]
            val size = motion.scale * petal.open
            val tint = petal.tint
            if (mesh.pixelSamples) streams(mesh, motion, petal)
            else for (face in PrismMotion.faces) {
                pane(mesh, lens, face.triangle(nodes), face, petal, petal.power)
            }
            for (row in 0 until STEPS) {
                val k = row * 3
                val flash = (.5 + .5 * cos(row * .68 - petal.angle * 2)).pow(8)
                if (!mesh.pixelSamples) {
                    mesh.line(nodes[k], nodes[k+3], (.058 + .068 * flash) * size, tint, .038 * size, WHITE)
                    mesh.line(nodes[k+2], nodes[k+5], .042 * size, ICE, .016 * size, tint)
                    mesh.line(nodes[k+1], nodes[k+4], .029 * size, WHITE, .011 * size, tint)
                }
                val crack = petal.crack - row * .94
                if (crack > .0) {
                    fun split(a: Int, b: Int, progress: Double, width: Double) {
                        if (progress <= .0) return
                        val from = nodes[a]
                        val to = from.lerp(nodes[b], ease(progress))
                        val w = width * size
                        mesh.line(from, to, w, tint, w * .45, WHITE)
                        if (progress < 1.6) mesh.grain(to, .2 * size * sin(PI * progress / 1.6), WHITE)
                    }
                    split(k+1, k+4, crack, .105)
                    if (row in 1 until STEPS - 1) {
                        // Both diagonals end at the next row's rib, or start on this one.
                        val root = if (row % 2 == 0) k+4 else k+1
                        val edge = if (row % 2 == 0) k else k+3
                        split(root, edge, crack - .86, .067)
                        split(root, edge+2, crack - 1.18, .048)
                    }
                }
            }
            attack(mesh, motion, petal, history, lens)
            glint(mesh, nodes[3 * STEPS + 1], (.22 + .42 * cos(petal.angle).pow(8)) * size, tint)
        }
        reflections(mesh, motion, petals, mirrors)
        if (age in 124.0..143.0) impacts(mesh, motion, petals)
    }

    private fun pane(mesh: CanvasMesh, lens: GlassOptics.Lens?, tri: Triangle,
                     face: PrismMotion.Face, p: PrismMotion.Petal, power: Double) {
        if (power < .003) return
        if (lens != null) lens.submit(tri, face, p, power)
        else {
            val shade = .31 + .27 * sin(p.angle + tri.center.y)
            mesh.glow(tri.a, tri.b, tri.c, tri.c, blend(BLUE, p.tint, shade), .46 * power, .13 * power)
        }
    }

    private fun attack(mesh: CanvasMesh, m: PrismMotion, p: PrismMotion.Petal,
                       history: Array<PrismMotion>, lens: GlassOptics.Lens?) {
        val t = p.elapsed
        val s = m.scale * p.open
        val charge = ease((m.age - 108) / 8) * (1 - ease((t + 3) / 2))
        glint(mesh, p.tip, s * (.32 + .65 * charge), p.tint)
        if (charge > .01) {
            // A thin sight line retracts into the point before each discharge.
            val end = p.tip.lerp(m.center, .72 * charge)
            mesh.line(p.tip, end, .062 * charge * s, p.tint, .002, WHITE)
            for (i in 0..4) {
                val distance = (1 - ease((m.age - 108 - i * .94) / 5)) * 3.8
                if (distance < .01) continue
                val a = i * 2 * PI / 5
                val q = p.tip.add(p.edge.scale(cos(a) * distance * s))
                    .add(p.axis.cross(p.edge).scale(sin(a) * distance * s))
                mesh.line(q, q.lerp(p.tip, .54), .013 * s, p.tint, .095 * s * charge, WHITE)
            }
        }
        // Jets leave the far face only after the break-through, so they cannot
        // precede the brief stop on contact.
        if (t in .65..4.2) {
            val u = (t - .65) / 3.55
            val advance = 1 - (1 - u).pow(3)
            val w = s * sin(u * PI)
            val v = p.lane(-1.0).subtract(m.center).normalize()
            val across = Vec3(-v.y, v.x, .0).normalize()
            val depth = across.cross(v)
            repeat(if (mesh.crowded) 4 else 9) { i ->
                val a = i * 2.4 + p.index
                val q = across.scale(cos(a)).add(depth.scale(sin(a)))
                val r = (11 + 5 * sin(i * 4.3)) * advance * s
                val end = m.center.add(v.scale(r)).add(q.scale(r * .16))
                val start = end.lerp(m.center, .53 * (1 - u))
                mesh.line(start, end, .024 * w, p.tint, .13 * w, WHITE)
                if (i % 3 == 0) mesh.grain(end, .21 * w, p.tint)
            }
        }
        if (t in .0..6.3) {
            // A stationary slit remains in the attack plane after the blade exits.
            val fade = ease(t / .34) * (1 - ease((t - 2) / 4.3))
            val near = p.lane(11.8)
            val far = p.lane(-1.5 - 13.2 * ease((t - .56) / 2.4))
            val axis = near.subtract(far).normalize()
            val across = Vec3(-axis.y, axis.x, .0).normalize()
            val half = across.scale(.75 * s * fade)
            val mid = near.lerp(far, .5)
            lens?.slit(near, far, mid, half, fade)
            for (side in -1..1 step 2) {
                val lip = mid.add(half.scale(side * .62))
                mesh.line(near, lip, .006, BLUE, .085 * fade * s, p.tint)
                mesh.line(lip, far, .085 * fade * s, WHITE, .005, p.tint)
            }
        }
        if (history.isEmpty()) return
        // Swept edges follow the actual sampled poses, including the 180° flip.
        // Never carry the incoming streak across the hit stop.
        val strength = when {
            m.age >= 136.8 -> .85
            t >= 3.0 -> .58 * (1 - ease((t - 4.8) / 1.6))
            t >= .65 -> 1.0
            t >= .0 -> 1 - ease(t / .36)
            t >= -3 -> ease((t + 3) / 1.5)
            else -> .56 * ease((m.age - 107) / 2) * (1 - ease((m.age - 114) / 3))
        }
        if (strength < .01) return
        var a = p.at(.71, -1.0)
        var b = p.at(.71, 1.0)
        var point = p.tip
        var heel = p.tail
        for ((i, past) in history.withIndex()) {
            if (t > .65 && past.age < PrismMotion.hitAt(p.group)) break
            val prev = past.Petal(p.index)
            val taper = 1 - (i + 1.0) / history.size
            val c = prev.at(.71, -taper)
            val d = prev.at(.71, taper)
            val width = strength * (1 - i.toDouble() / history.size)
            val tail = strength * taper
            if (!mesh.pixelSamples) {
                mesh.glow(a, b, d, c, p.tint, .32 * width, .32 * tail)
                mesh.line(a, c, .089 * s * width, WHITE, .089 * s * tail, p.tint)
                mesh.line(b, d, .052 * s * width, p.tint, .052 * s * tail, BLUE)
            } else {
                mesh.grain(c, .16 * width, p.tint)
                mesh.grain(d, .14 * width, ICE)
            }
            if (m.age > 137.0) {
                mesh.line(heel, prev.tail, .18 * s * width, p.tint, .18 * s * tail, WHITE)
                heel = prev.tail
            }
            mesh.line(point, prev.tip, .18 * s * width, WHITE, .18 * s * tail, p.tint)
            a = c
            b = d
            point = prev.tip
        }
    }

    private fun impacts(mesh: CanvasMesh, m: PrismMotion, blades: Array<PrismMotion.Petal>) {
        for (group in 0..3) {
            val bite = group == 3
            val t = if (bite) m.age - 139 else blades[group].elapsed
            if (t !in .0..3.95) continue
            val tint = if (bite) WHITE else blades[group].tint
            val strength = 1 - ease((t - .48) / 3.45)
            val out = 1 - (1 - t / 4).pow(3)
            val size = m.scale * strength
            val r = (1.15 + (if (bite) 7.3 else 5.6) * out) * m.scale
            val focus = m.center.add(.0, if (group == 1) -1.65 * out * m.scale else .0, .0)
            val bank = when (group) { 0 -> -.5; 1 -> .0; 2 -> .83; else -> -.24 }
            val tilt = when (group) { 0 -> .83; 1 -> 1.46; 2 -> -.74; else -> .48 }
            fun ring(a: Double, radius: Double): Vec3 {
                val x = cos(a) * radius
                val y = sin(a) * radius * cos(tilt)
                return focus.add(x * cos(bank) - y * sin(bank), x * sin(bank) + y * cos(bank), radius * sin(a) * sin(tilt))
            }
            val count = if (mesh.crowded) 24 else 48
            for (i in 0 until count) {
                val a = i * 2 * PI / count
                val b = (i + 1) * 2 * PI / count
                val hot = (.77 + .42 * sin(3 * a + t)) * size
                mesh.line(ring(a, r), ring(b, r), .21 * hot, WHITE, .12 * hot, tint)
                if (i % 2 == 0) {
                    val reach = r * (.53 + .38 * sin(i * 7.34))
                    mesh.line(ring(a, reach), ring(a, reach + out * (2 + 1.8 * cos(i * 3.42))),
                        .13 * hot, WHITE, .005, tint)
                }
            }
            glint(mesh, focus.add(.0, .0, -2.4 * m.scale), 3.8 * size, tint)
        }
    }

    private fun streams(mesh: CanvasMesh, m: PrismMotion, p: PrismMotion.Petal) {
        val size = p.open * m.scale * sqrt(mesh.spacing)
        for (lane in -4..4) {
            val rate = .019 + .003 * cos(p.index * 1.73 + lane)
            val count = ((if (lane == -4) 39 else 31) * p.power / mesh.spacing).toInt()
            for (j in 0 until count) {
                val u = (j.toDouble() / count - (m.m.fold + 4) * rate + lane * .07).mod(1.0)
                val v = p.at(u, lane * .25 + .052 * sin(m.m.fold * .21 + j * 3))
                val shine = .5 + .5 * sin(19 * u + p.angle - m.m.fold * .32)
                val ink = when (lane) {
                    -4 -> blend(p.tint, WHITE, shine)
                    4 -> blend(BLUE, ICE, u)
                    0 -> blend(0x251252, 0xbb81ff, shine)
                    else -> blend(0x080521, 0x5969ab, u * shine)
                }
                mesh.grain(v.x, v.y, v.z, size * (.20 + .089 * shine), ink)
            }
        }
    }

    // Three travelling pulses. At each bounce a small mirror on the central
    // rib tips into the bisecting plane, steering the ray to the next petal.
    private fun reflections(mesh: CanvasMesh, m: PrismMotion, petals: Array<PrismMotion.Petal>, nodes: Array<Vec3>) {
        val level = ease((m.age - 76) / 6) * (1 - ease((m.age - 107) / 7))
        if (level <= .0) return
        for (ray in 0..2) {
            val head = (m.age - 76) * .236 + ray * 3
            val tint = petals[ray].tint
            for (step in floor(head).toInt() - 2..floor(head).toInt()) {
                val progress = head - step
                val tail = (progress - 1.38).coerceAtLeast(.0)
                val lead = progress.coerceAtMost(1.0)
                if (tail >= lead) continue
                val i = (step * 4).mod(9)
                val a = nodes[i]
                val b = nodes[(i + 4) % 9]
                val c = nodes[(i + 8) % 9]
                val w = m.scale * level * (1 - .78 * m.m.cutHit)
                val from = a.lerp(b, tail)
                val to = a.lerp(b, lead)
                val strength = (1 - progress / 2.4).coerceAtLeast(.0)
                mesh.line(from, to, .032 * w, tint, (.045 + .082 * strength) * w, WHITE)
                if (progress < 1) {
                    mesh.grain(to, .42 * w, WHITE)
                    mesh.line(from.lerp(to, .78), to, .023 * w, tint, .16 * w, WHITE)
                }
                val hit = (1 - abs(progress - 1) * 1.8).coerceAtLeast(.0)
                if (hit <= .0) continue
                val incident = b.subtract(a).normalize()
                val normal = incident.subtract(c.subtract(b).normalize()).normalize()
                val u = normal.cross(incident).normalize().scale(.52 * hit * w)
                val v = normal.cross(u).scale(1.6)
                mesh.panel(b.add(u), b.add(v), b.subtract(u), b.subtract(v), tint, WHITE)
                glint(mesh, b, 1.13 * hit * w, tint)
            }
        }
    }

    private fun falling(mesh: CanvasMesh, m: PrismMotion, lens: GlassOptics.Lens?) {
        val petals = Array(9) { m.Petal(it) }
        for (shard in fragments) {
            val t = m.age - shard.contact
            val p = petals[shard.petal]
            if (t >= .0) {
                if (shard.supported && (shard.last || shard.face % 7 == 0) && t < 4.8) {
                    val flash = 1 - ease(t / 4.8)
                    val size = (if (shard.last) 2.2 else .56) * flash
                    glint(mesh, shard.landing, size, p.tint)
                    if (shard.last) {
                        val r = .08 + 1.85 * (1 - flash)
                        fun ring(i: Int) = shard.landing.add(r * cos(PI * i / 16), .012, r * sin(PI * i / 16))
                        repeat(32) { i -> mesh.line(ring(i), ring(i+1), .078 * flash, p.tint, .042 * flash, WHITE) }
                    }
                }
                continue
            }
            val tri = shard.triangle(m.age)
            val power = shard.strength(m.age)
            val bright = .5 + .5 * sin(shard.face * 2.31 + p.angle + m.m.close * .47)
            val tint = blend(p.tint, WHITE, bright)
            val size = (if (shard.last) 1.9 else .65 + .55 * bright) * (1 - ease((t + 2) / 2))
            if (mesh.pixelSamples) {
                for (j in 0..3) {
                    val x = j * .25
                    mesh.grain(tri.a.lerp(tri.b, x), .092 * size, tint)
                    mesh.grain(tri.b.lerp(tri.c, x), .087 * size, ICE)
                    mesh.grain(tri.c.lerp(tri.a, x), .075 * size, BLUE)
                }
            } else {
                pane(mesh, lens, tri, PrismMotion.faces[shard.face], p, power)
                mesh.line(tri.a, tri.b, .054 * size, tint, .012 * size, ICE)
                mesh.line(tri.b, tri.c, .021 * size, ICE, .008 * size, p.tint)
            }
            if (shard.last && m.age > 168) {
                val glow = ease((m.age - 168) / 10)
                val width = .092 * size * glow
                val tip = tri.c
                mesh.line(tri.a, tip, width, 0x413a92, width * .65, WHITE)
                mesh.line(tri.b, tip, width * .62, ICE, width * .24, WHITE)
                // A slim dark core catches the light even against a daytime sky.
                var from = tri.center
                for (k in 1..9) {
                    val to = shard.position(m.age - k * .53)
                    val u = 1 - k / 10.0
                    mesh.line(from, to, width * 1.26 * u, blend(BLUE, ICE, u), width * u, BLUE)
                    mesh.line(from, to, width * .49 * u, WHITE, width * .31 * u, ICE)
                    from = to
                }
                glint(mesh, tip, glow * (.62 + .28 * cos(t)) * size, WHITE)
            }
            if (shard.last || (!mesh.crowded && bright > .84)) {
                val weight = if (shard.last) 1.0 else (bright - .84) / .16
                glint(mesh, tri.a, .38 * size * weight, tint)
                val trail = shard.position(m.age - if (shard.last) 2.2 else .8)
                mesh.line(trail, tri.center, .003 * size, BLUE, .054 * size * weight, tint)
            }
        }
    }

    private fun glint(mesh: CanvasMesh, p: Vec3, size: Double, tint: Int) {
        if (size < .01) return
        mesh.grain(p, size * .32, WHITE)
        for (side in -1..1 step 2) {
            mesh.line(p, p.add(side * size, .0, .0), .071 * size, WHITE, .002, tint)
            mesh.line(p, p.add(.0, side * size * .65, .0), .051 * size, WHITE, .002, tint)
        }
    }

    private companion object {
        const val ICE = 0x99efff
        const val BLUE = 0x313e96
        const val WHITE = 0xfffef0
    }
}
