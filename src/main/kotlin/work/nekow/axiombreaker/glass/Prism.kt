package work.nekow.axiombreaker.glass

import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.*
import work.nekow.axiombreaker.glass.PrismMotion.Companion.STEPS
import work.nekow.axiombreaker.glass.PrismMotion.Triangle
import kotlin.math.*

/** The engraved edges, reflection paths and optical pass all use the same vertices. */
internal class Prism(private val origin: Manifestation) {
    fun render(mesh: CanvasMesh, age: Double, distance: Double) {
        if (!GlassOptics.visible(origin)) return
        val motion = PrismMotion(age, origin.focusY, focusScale(distance))
        val lens = if (mesh.pixelSamples) null else GlassOptics.lens(origin)
        if (motion.m.close >= .0) {
            shock(mesh, lens, motion.m.close, motion.center, focusScale(distance))
            return
        }
        val petals = Array(9) { motion.Petal(it) }
        // Stop the wake at contact. Nothing bridges the individual facets.
        val samples = when {
            age < 107 || age >= PrismMotion.lastPass -> 0
            mesh.pixelSamples || mesh.crowded -> 3
            else -> 5
        }
        val history = Array(samples) { j ->
            PrismMotion(age - .78 * (j + 1) / samples, origin.focusY, focusScale(distance))
        }
        val mirrors = Array(9) { Vec3.ZERO }
        for (petal in petals) {
            if (petal.open < .001 || petal.elapsed >= PrismMotion.FADED) continue
            attack(mesh, motion, petal, history, lens)
            if (petal.separating) {
                passage(mesh, motion, motion.Passage(petal), lens)
                continue
            }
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
            }
            glint(mesh, nodes[3 * STEPS + 1], (.22 + .42 * cos(petal.angle).pow(8)) * size, tint)
        }
        reflections(mesh, motion, petals, mirrors)
    }

    private fun passage(mesh: CanvasMesh, m: PrismMotion, pass: PrismMotion.Passage, lens: GlassOptics.Lens?) {
        val p = pass.incoming
        val t = p.elapsed
        val sample = ease(t / .58)
        if (mesh.pixelSamples && sample < 1.0) streams(mesh, m, p, 1 - sample)
        for ((k, face) in PrismMotion.faces.withIndex()) {
            val (tri, free, power) = pass.piece(k)
            if (power < .006) continue
            val shine = power * free * (.5 + .5 * sin(2.31 * k + 3.8 * t))
            val tint = blend(p.tint, WHITE, shine)
            if (mesh.pixelSamples) {
                val count = (3 / mesh.spacing).roundToInt().coerceAtLeast(1)
                for (i in 0 until count) {
                    val u = i.toDouble() / count
                    mesh.grain(tri.a.lerp(tri.b, u), .16 * sample * power, tint)
                    mesh.grain(tri.b.lerp(tri.c, u), .11 * sample * power, ICE)
                    mesh.grain(tri.c.lerp(tri.a, u), .13 * sample * power, BLUE)
                }
            } else {
                pane(mesh, lens, tri, face, p, p.power * power)
                fun edge(a: Vec3, b: Vec3, i: Int, j: Int) {
                    // Keep the original rib and bevel on the glass that is still
                    // intact. Only expose the interior edges as they tear free.
                    val width = power * if (i % 3 == j % 3) .038 else .052 * free
                    if (width > .001) mesh.line(a, b, width, tint, width * .36, ICE)
                }
                edge(tri.a, tri.b, face.a, face.b)
                edge(tri.b, tri.c, face.b, face.c)
                edge(tri.c, tri.a, face.c, face.a)
                if (shine > .63) mesh.grain(tri.a, .22 * shine, WHITE)
            }
        }
    }

    private fun pane(mesh: CanvasMesh, lens: GlassOptics.Lens?, tri: Triangle,
                     face: PrismMotion.Face, p: PrismMotion.Petal, power: Double) {
        if (power < .003) return
        if (lens != null) lens.submit(tri, face, p, power)
        else {
            val shade = .31 + .27 * sin(p.angle + tri.center.y)
            val row = (face.a / 3 + face.b / 3 + face.c / 3) / 3.0
            val glint = 1 - ease(abs(row + 3 - 15 * p.glimmer) / 2.3)
            val ink = blend(blend(BLUE, p.tint, shade), WHITE, glint * .68)
            mesh.glow(tri.a, tri.b, tri.c, tri.c, ink, .46 * power, .13 * power)
        }
    }

    private fun attack(mesh: CanvasMesh, m: PrismMotion, p: PrismMotion.Petal,
                       history: Array<PrismMotion>, lens: GlassOptics.Lens?) {
        val t = p.elapsed
        val s = m.scale * p.open
        val charge = ease((m.age - 108) / 8) * (1 - ease((t + 3) / 2))
        if (!p.separating) glint(mesh, p.tip, s * (.32 + .65 * charge), p.tint)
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
        if (t in .0..1.4) {
            val hit = 1 - ease(t / 1.4)
            glint(mesh, m.center.add(.0, .0, -.78 * s), 1.8 * s * hit, p.tint)
        }
        if (t in .05..2.55) {
            val u = (t - .05) / 2.5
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
                mesh.grain(end, (.16 + .08 * cos(i * 3.1)) * w, if (i % 2 == 0) p.tint else WHITE)
            }
        }
        if (p.separating) {
            // A short refraction at the wound, confined to the contact point.
            val flash = ease(t / .17) * (1 - ease((t - .26) / 1.04))
            if (flash > .01) {
                val shift = p.lane(1.0).subtract(m.center)
                val half = Vec3(-shift.y, shift.x, .0).normalize().scale(.68 * flash)
                lens?.slit(p.lane(3.8), p.lane(-2.45), m.center, half, flash)
            }
            return
        }
        if (history.isEmpty()) return
        val strength = if (t >= -3) ease((t + 3) / 1.5) * (1 - ease((t + .58) / .58))
            else .56 * ease((m.age - 107) / 2) * (1 - ease((m.age - 114) / 3))
        if (strength < .01) return
        var a = p.at(.71, -1.0)
        var b = p.at(.71, 1.0)
        var point = p.tip
        for ((i, past) in history.withIndex()) {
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
            mesh.line(point, prev.tip, .18 * s * width, WHITE, .18 * s * tail, p.tint)
            a = c
            b = d
            point = prev.tip
        }
    }

    private fun streams(mesh: CanvasMesh, m: PrismMotion, p: PrismMotion.Petal, weight: Double = 1.0) {
        val size = weight * p.open * m.scale * sqrt(mesh.spacing)
        for (lane in -4..4) {
            val rate = .019 + .003 * cos(p.index * 1.73 + lane)
            val count = ((if (lane == -4) 39 else 31) * p.power / mesh.spacing).toInt()
            for (j in 0 until count) {
                val u = (j.toDouble() / count - (m.m.fold + 4) * rate + lane * .07).mod(1.0)
                val v = p.at(u, lane * .25 + .052 * sin(m.m.fold * .21 + j * 3))
                val shine = .5 + .5 * sin(19 * u + p.angle - m.m.fold * .32)
                val gleam = 1 - ease(abs(u * STEPS + 3 - 15 * p.glimmer) / 2.3)
                val ink = when (lane) {
                    -4 -> blend(p.tint, WHITE, shine)
                    4 -> blend(BLUE, ICE, u)
                    0 -> blend(0x251252, 0xbb81ff, shine)
                    else -> blend(0x080521, 0x5969ab, u * shine)
                }
                mesh.grain(v.x, v.y, v.z, size * (.20 + .089 * shine), blend(ink, p.tint, .82 * gleam))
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

    // The impact displaces the air around the source. Both sides of the
    // same expanding front are visible from a profile or an overhead view.
    private fun shock(mesh: CanvasMesh, lens: GlassOptics.Lens?, t: Double, center: Vec3, scale: Double) {
        val n = if (mesh.crowded) 64 else 128
        val radius = scale * (1.2 + 15.2 * (1 - (1 - t / SHOCK_TICKS).pow(3)))
        val swell = ease(t / .86)
        val fade = 1 - ease((t - 2.0) / (SHOCK_TICKS - 2.0))
        val force = scale * swell * fade
        if (force < .002) return
        fun rim(i: Int): Vec3 {
            val a = 2 * PI * i / n
            val h = force * (.24 * cos(3 * a + .12 * t) + .14 * sin(7 * a))
            return center.add(radius * cos(a), h, radius * sin(a))
        }
        fun inner(p: Vec3) = p.lerp(center, .22 * fade).add(.0, -.53 * force, .0)
        var a = rim(0)
        var d = inner(a)
        for (i in 1..n) {
            val b = rim(i)
            val c = inner(b)
            val seed = sin(i * 35.451 + .8)
            val crest = (.70 + .30 * cos(i * 14 * PI / n - t * .3)) * force
            val ink = if (i % 3 == 0) ICE else 0xffcc75
            lens?.wave(a, b, c, d, crest * .76)
            mesh.glow(a, b, c, d, ICE, .36 * crest)
            mesh.line(a, b, .15 * crest, WHITE, .078 * crest, ink)

            // Break the wave into staggered facets while the leading edge
            // is still advancing. Each sliver is carried radially outwards.
            val v = a.subtract(center).normalize()
            val across = b.subtract(a).normalize()
            val spread = (.1 + .9 * cos(i * 13.81)) * ease(t / 5)
            val pos = a.add(v.scale(3.5 * spread)).add(.0, seed * (.31 + .61 * t) * swell, .0)
            val point = pos.add(v.scale((2.45 + 1.8 * seed) * crest)).add(.0, (1.13 + 2.4 * seed) * crest, .0)
            val edge = across.scale((.28 + .19 * sin(i * 11.13)) * crest)
            val root = pos.subtract(v.scale((1.36 + 1.14 * sin(i * 3.75)) * crest))
            val ridge = pos.add(.0, .33 * crest, .0)
            mesh.panel(root, pos.add(edge), point, ridge, BLUE, ink)
            mesh.panel(root, ridge, point, pos.subtract(edge), ink, WHITE)
            mesh.line(ridge, point, .10 * crest, WHITE, .004, ink)
            if (i % 3 == 0) mesh.grain(point, .16 * crest, WHITE)
            if (i % 4 == 0) glint(mesh, a, crest * (.72 + .53 * seed), ink)
            a = b
            d = c
        }
    }

    private fun glint(mesh: CanvasMesh, p: Vec3, size: Double, tint: Int) {
        if (size < .01) return
        mesh.grain(p, min(size * .32, if (mesh.pixelSamples) .38 else .21), WHITE)
        for (side in -1..1 step 2) {
            mesh.line(p, p.add(side * size, .0, .0), .071 * size, WHITE, .002, tint)
            mesh.line(p, p.add(.0, side * size * .65, .0), .051 * size, WHITE, .002, tint)
        }
    }

    companion object {
        private const val SHOCK_TICKS = 10.0
        const val SHOCK_END = SpellTiming.CLOSE + SHOCK_TICKS
        private const val ICE = 0x99efff
        private const val BLUE = 0x313e96
        private const val WHITE = 0xfffef0
    }
}
