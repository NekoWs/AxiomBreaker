package work.nekow.axiombreaker

import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Each fan sweeps one sixth of a sphere, from the shoulder behind the
 * captive (v = 0) to the tips meeting in front (v = 1). In world units. */
internal class WingFold(private val m: EclipseMotion, val wing: Int, val side: Int, u: Double) {
    // Scoop from below, fold the crown over it, and close the sides last.
    private val delay = when (wing) { 2 -> .0; 0 -> 1.0; else -> 2.0 } + .25 * (1 - side) + 1.5 * u
    val turn = ease((m.cut - 2 - delay) / 9.75)
    private val bow = 4 * turn * (1 - turn)
    private val sector = (1 - wing + (u - .5) * (if (wing == 2) -1 else 1)) * PI / 3
    private val angle = (if (side > 0) sector else PI - sector) + m.orbit

    // The two poles go under first. The fluted ridge of each wing lingers
    // on the equator, where the six streams of the vortex take over.
    private val crest = sin(PI * u).pow(4)
    fun sink(v: Double) = ease((m.fold + 2.9 - 2.6 * sin(PI * v) - 2.2 * crest) / 4)

    fun at(v: Double): Vec3 {
        val belly = sin(PI * v)
        val a = angle + 1.32 * (v - .5)
        val radius = m.wingRadius + (.24 + .94 * crest) * belly - 2.4 * sink(v)
        val reach = radius * belly + bow * (3.8 * belly + 4.6 * v * v * v)
        return Vec3(cos(a) * reach, sin(a) * reach, cos(PI * v) * radius - 5.8 * bow * v * v)
    }
}

/** Three articulated fans on each side. The same feathers that open around
 * the captive turn their tips inwards and are swallowed at the second stroke. */
internal class Seraph(private val mesh: CanvasMesh, private val m: EclipseMotion, private val scale: Double) {
    private val time = m.age - SpellTiming.LIFT
    private val lift = ease((m.cut + 12) / 10) * (1 - ease(m.cut / 4))
    private val detail = !mesh.crowded && !mesh.pixelSamples

    private fun stage(p: Vec3) = Vec3(p.x * scale, p.y * scale / Manifestation.VERTICAL_SCALE, p.z * scale)

    fun render() {
        if (time <= .0) return
        for (wing in 0..2) {
            val open = ease((time - wing * 4.1) / 18)
            if (open < .01) continue
            val count = when {
                mesh.crowded -> 10
                wing == 0 -> 18
                else -> 15
            }
            for (i in 0 until count) {
                val u = i.toDouble() / (count - 1)
                val fan = ease((time - wing * 4.1 - 8 * u) / 17)
                if (fan <= .002) continue
                val angle = .042 * sin(time * .12 + wing * .75 - 2 * u) +
                    (1 - fan) * (.95 - wing * .78) + (.24 - .19 * wing) * lift
                val y = when (wing) {
                    0 -> 1.12 + 7.4 * u + 1.76 * sin(PI * u)
                    1 -> .30 + 2.25 * u + .64 * sin(PI * u)
                    else -> -.47 - 1.55 * u - .31 * sin(PI * u)
                }
                val x = 1.13 + (9.75 - 1.57 * wing) * u
                val endX = when (wing) {
                    0 -> 4.8 + 16.5 * sin(1.76 * u) - 3.6 * u.pow(4)
                    1 -> 4.7 + 19.1 * u - 1.2 * u.pow(5)
                    else -> 3.1 + 14.8 * u
                }
                val endY = when (wing) {
                    0 -> 1.45 + 4.46 * u + 11.2 * u * u * u
                    1 -> -2.15 - 1.82 * sin(PI * u) + 6.2 * u.pow(4)
                    else -> -6.23 - 2.65 * sin(PI * u) + 1.95 * u * u
                }
                val depth = 1.64 + wing * .76 + 2.83 * sin(PI * u) - 2.2 * u
                val liftTip = .49 * sin(time * .19 - 4.1 * u + wing)
                val span = scale * (.19 + .81 * fan)
                val skew = .23 * sin(i * 53.6 + wing)
                val strength = fan * scale
                val breadth = when (wing) { 0 -> 1.08; 1 -> .93; else -> .82 } *
                    (1.08 - .48 * u) * strength * (if (mesh.crowded) 1.48 else 1.0)
                for (side in -1..1 step 2) {
                    // The sweep reaches the far shoulder last. The primaries
                    // carry that impulse outwards before the fans fold back.
                    val lag = .39 * (1 - side) + .62 * u + .16 * wing
                    val fold = WingFold(m, wing, side, u)
                    if (fold.sink(.5) == 1.0) continue
                    val kick = m.recoilAfter(lag)
                    val tilt = angle - (.23 - .18 * wing) * kick
                    val c = cos(tilt)
                    val s = sin(tilt)
                    val lunge = 1 + .16 * kick
                    fun pose(px: Double, py: Double, pz: Double, reach: Double): Vec3 {
                        val dx = px * c - py * s
                        val dy = px * s + py * c
                        val recoil = kick * (if (wing == 0) 1 else -1)
                        val ax = dx * lunge + side * recoil * 2.23
                        val ay = dy + .74 * recoil + .79 * lift * u
                        val az = pz - 4.1 * kick * reach * (1 - wing * .7)
                        return Vec3(side * span * ax, span * ay / Manifestation.VERTICAL_SCALE, span * az)
                    }
                    val root = pose(x, y, depth, .0)
                    val tip = pose(endX + skew, endY + liftTip * u, depth - 4.25 * u + skew * 2, 1.0)
                    val elbow = pose(.47 * x + .53 * endX + 1.24, .5 * (y + endY) - 1.2 + .33 * wing,
                        depth - 2.55 + .87 * cos(PI * u), .28)
                    val heat = .5 + .5 * sin(u * 13 - .19 * time + wing)
                    feather(root, elbow, tip, breadth, heat, i, count, m.cut - lag, fold)
                    if (mesh.crowded || fan < .1 || fold.turn == 1.0) continue
                    val left = 1 - fold.turn
                    var inner = root.scale(.71).add(.0, .27 * strength, -.96 * strength)
                    var cover = root.lerp(tip, .39 + .08 * skew).add(.0, .0, -1.18 * strength)
                    if (fold.turn > .0) {
                        inner = inner.lerp(stage(fold.at(.0)), fold.turn)
                        cover = cover.lerp(stage(fold.at(.36)).scale(.86), fold.turn)
                    }
                    val bend = inner.lerp(cover, .47).add(.0, -.54 * strength, -.59 * strength)
                    val across = Vec3(-(cover.y - inner.y), cover.x - inner.x, .0).normalize().scale(breadth * .64 * left)
                    val color = blend(blend(0x855332, 0xffdb88, heat), 0x361d27, fold.turn)
                    mesh.panel(inner, bend.add(across), cover, bend.subtract(across), 0x361d27, color)
                    mesh.line(inner, cover, .105 * strength * left, GOLD, .012 * strength * left, PEARL)
                }
            }
        }
    }

    private fun feather(root: Vec3, elbow: Vec3, tip: Vec3, width: Double, heat: Double,
                        index: Int, count: Int, elapsed: Double, fold: WingFold) {
        val turn = fold.turn
        val steps = when {
            mesh.pixelSamples || turn == .0 -> if (mesh.crowded) 4 else 6
            mesh.crowded -> 6
            else -> 12
        }
        val profile = root.subtract(tip)
        val normal = Vec3(profile.y, -profile.x, .0).normalize().scale(width * fold.side)
        val halfArc = fold.side * .67 * PI / (3 * (count - 1))
        val ivory = blend(0xffdf9b, PEARL, heat)
        val middle = blend(0xc27739, 0xfde3b9, heat * .71)
        var mid = if (turn == .0) root else root.lerp(stage(fold.at(.0)), turn)
        var a = mid
        var b = mid
        repeat(steps) { j ->
            val v = (j + 1.0) / steps
            val burn = ease((elapsed + 1 - 4.6 * v) / 3.4)
            val smoke = (burn * (.56 + .16 * fold.wing) + turn * .48).coerceAtMost(1.0)
            val sink = if (m.clasp == .0) .0 else (1.6 * fold.sink(v) + .24 * m.clasp).coerceAtMost(1.0)
            val ash = blend(blend(0x553136, 0x0c0912, smoke), BLACK, sink)
            val pearl = blend(blend(ivory, 0x421c1a, smoke), BLACK, sink)
            val fire = blend(blend(GOLD, 0xcb421c, burn), PEARL, 4 * burn * (1 - burn))
            val ember = blend(blend(fire, GOLD, turn), BLACK, sink)
            val belly = sin(PI * v).pow(.73)
            var p = root.lerp(elbow, v).lerp(elbow.lerp(tip, v), v)
            var top = normal.scale(belly * (.85 - .29 * v))
            var bottom = normal.scale(belly * (.73 - .24 * v))
            var ridge = p.add(.0, .0, -.31 * width * belly)
            if (turn > .0) {
                // Roll the vane around the sphere as well as its spine. A flat
                // screen-space normal would leave gaps from the side.
                val shell = fold.at(v)
                val tangent = stage(Vec3(-shell.y * halfArc, shell.x * halfArc, .0))
                val target = stage(shell)
                p = p.lerp(target, turn)
                top = top.lerp(tangent, turn)
                bottom = bottom.lerp(tangent, turn)
                ridge = ridge.lerp(target.scale(1 + .026 * belly), turn)
            }
            val edge = p.add(top)
            val back = p.subtract(bottom)
            val lower = blend(ash, middle, v * (1 - smoke))
            val upper = blend(ash, pearl, ease((v + .06) * 1.7))
            mesh.panel(a, edge, ridge, mid, lower, upper)
            mesh.panel(mid, ridge, back, b, upper, blend(ash, ember, (.22 + .62 * v) * (1 - .58 * turn)))
            if (detail || index % 2 == 0) {
                val glint = if (v <= .34) ember else blend(pearl, ember, turn)
                mesh.line(a, edge, .087 * width, glint, .068 * width, ember)
            }
            // A single highlight runs back from each tip to the equator on
            // the beat. Continue the same six ridges outside the horizon.
            if (index == count / 2 && turn > .0) {
                val pulse = ease(1 - abs(m.fold + 6 * (v - .5)) / 2)
                val w = scale * turn * (.14 + .15 * pulse) * (1 - sink)
                val glint = blend(ember, PEARL, pulse)
                mesh.line(mid.scale(1.01), ridge.scale(1.01), w, glint, w * belly, ember)
            }
            if (detail && v > .34 && j < steps - 1 && (steps == 6 || j % 2 == 1)) {
                val barb = b.lerp(back, .75)
                mesh.line(mid, barb, .039 * width, ash, .014 * width, blend(GOLD, BLACK, sink))
            }
            a = edge
            b = back
            mid = ridge
        }
    }

    private companion object {
        const val GOLD = 0xffbd52
        const val PEARL = 0xfffbe6
        const val BLACK = 0x030207
    }
}
