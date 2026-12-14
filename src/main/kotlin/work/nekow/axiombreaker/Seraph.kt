package work.nekow.axiombreaker

import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Three articulated fans on each side. The same feathers that open around
 * the captive turn their tips inwards and are swallowed at the second stroke. */
internal class Seraph(private val mesh: CanvasMesh, private val m: EclipseMotion, private val scale: Double) {
    private val time = m.age - SpellTiming.LIFT
    private val lift = ease((m.cut + 12) / 10) * (1 - ease(m.cut / 4))
    private val draw = ease((m.fold + 11) / 6) * (1 - m.clasp)
    private val crush = m.clasp
    private val left = 1 - m.consume
    private val detail = !mesh.crowded && !mesh.pixelSamples

    fun render() {
        if (time <= .0 || left <= .001) return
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
                val delay = (1 - u) * .8 + .23 * wing
                val lash = ease((m.fold + 5 - delay) / 3.4)
                val angle = .042 * sin(time * .12 + wing * .75 - 2 * u) +
                    (1 - fan) * (.95 - wing * .78) + (.24 - .19 * wing) * (lift + draw)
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
                val span = scale * (.19 + .81 * fan) * left
                val skew = .23 * sin(i * 53.6 + wing)
                val strength = fan * scale * left
                val breadth = when (wing) { 0 -> 1.08; 1 -> .93; else -> .82 } *
                    (1.08 - .48 * u) * strength * (if (mesh.crowded) 1.48 else 1.0)
                for (side in -1..1 step 2) {
                    // The sweep reaches the far shoulder last. The primaries
                    // carry that impulse outwards before the fans fold back.
                    val lag = .39 * (1 - side) + .62 * u + .16 * wing
                    val kick = m.recoilAfter(lag)
                    val tilt = angle - (.23 - .18 * wing) * kick
                    val c = cos(tilt)
                    val s = sin(tilt)
                    val lunge = 1 + .16 * kick - .14 * draw
                    // A swept elbow gives the shoulders volume from a side view.
                    // During the clasp the elbow stays out as the tips overtake it.
                    fun pose(px: Double, py: Double, pz: Double, reach: Double): Vec3 {
                        val dx = px * c - py * s
                        val dy = px * s + py * c
                        val recoil = kick * (if (wing == 0) 1 else -1)
                        val shunt = recoil * 2.23 + (if (wing == 0) .86 else -.86) * draw
                        val ax = dx * lunge + side * shunt
                        val ay = dy + .74 * recoil + .79 * lift * u
                        val az = pz - 4.1 * kick * reach * (1 - wing * .7)
                        val inward = lash * reach
                        val bend = PI * (.69 * u + wing * .56)
                        return Vec3(
                            side * span * (ax * (1 - .28 * crush) * (1 - inward) - 1.53 * inward),
                            span * (ay * (1 - inward) + 3.5 * cos(bend) * inward) / Manifestation.VERTICAL_SCALE,
                            span * (az * (1 - inward) + 3.8 * sin(bend) * inward + 2.6 * crush * (1 - reach))
                        )
                    }
                    val root = pose(x, y, depth, .0)
                    val tip = pose(endX + skew, endY + liftTip * u, depth - 4.25 * u + skew * 2, 1.0)
                    val elbow = pose(.47 * x + .53 * endX + 1.24, .5 * (y + endY) - 1.2 + .33 * wing,
                        depth - 2.55 + .87 * cos(PI * u), .28)
                    val heat = .5 + .5 * sin(u * 13 - .19 * time + wing)
                    feather(root, elbow, tip, breadth, heat, side, wing, i, m.cut - lag)
                    if (mesh.crowded || fan < .1) continue
                    val inner = root.scale(.71).add(.0, .27 * strength, -.96 * strength)
                    val cover = root.lerp(tip, .39 + .08 * skew).add(.0, .0, -1.18 * strength)
                    val bend = inner.lerp(cover, .47).add(.0, -.54 * strength, -.59 * strength)
                    val across = Vec3(-(cover.y - inner.y), cover.x - inner.x, .0).normalize().scale(breadth * .64)
                    val color = blend(0x855332, 0xffdb88, heat)
                    mesh.panel(inner, bend.add(across), cover, bend.subtract(across), 0x361d27, color)
                    mesh.line(inner, cover, .105 * strength, GOLD, .012 * strength, PEARL)
                }
            }
        }
    }

    private fun feather(root: Vec3, elbow: Vec3, tip: Vec3, width: Double, heat: Double, side: Int,
                        wing: Int, index: Int, elapsed: Double) {
        val steps = if (mesh.crowded) 4 else 6
        val profile = root.subtract(tip)
        val normal = Vec3(profile.y, -profile.x, .0).normalize().scale(width * side)
        val ivory = blend(0xffdf9b, PEARL, heat)
        val middle = blend(0xc27739, 0xfde3b9, heat * .71)
        var a = root
        var b = root
        var mid = root
        repeat(steps) { j ->
            val v = (j + 1.0) / steps
            val burn = ease((elapsed + 1 - 4.6 * v) / 3.4)
            val smoke = (burn * (.56 + .16 * wing) + crush * .39).coerceAtMost(1.0)
            val ash = blend(0x553136, 0x0c0912, smoke)
            val pearl = blend(ivory, 0x421c1a, smoke)
            val ember = blend(blend(GOLD, 0xcb421c, burn), PEARL, 4 * burn * (1 - burn))
            val belly = sin(PI * v).pow(.73)
            val p = root.lerp(elbow, v).lerp(elbow.lerp(tip, v), v)
            val edge = p.add(normal.scale(belly * (.85 - .29 * v)))
            val back = p.subtract(normal.scale(belly * (.73 - .24 * v)))
            val ridge = p.add(.0, .0, -.31 * width * belly)
            val lower = blend(ash, middle, v * (1 - smoke))
            val upper = blend(ash, pearl, ease((v + .06) * 1.7))
            mesh.panel(a, edge, ridge, mid, lower, upper)
            mesh.panel(mid, ridge, back, b, upper, blend(ash, ember, .22 + .62 * v))
            if (detail || index % 2 == 0) {
                mesh.line(a, edge, .087 * width, if (j < 2) ember else pearl, .068 * width, ember)
            }
            if (detail && j > 1 && j < steps - 1) {
                val barb = b.lerp(back, .75)
                mesh.line(mid, barb, .039 * width, ash, .014 * width, GOLD)
            }
            a = edge
            b = back
            mid = ridge
        }
    }

    private companion object {
        const val GOLD = 0xffbd52
        const val PEARL = 0xfffbe6
    }
}
