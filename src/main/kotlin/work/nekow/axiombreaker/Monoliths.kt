package work.nekow.axiombreaker

import net.minecraft.world.phys.Vec3
import work.nekow.particledrawing.math.Vec3 as EffectVec
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

internal class Monoliths(private val ground: GroundSurface, private val glass: Boolean = false) {
    private val stonesEnd = if (glass) SpellTiming.CLOSE + 4 else SpellTiming.CLOSE - 7
    private val steles = List(12) { index ->
        val theta = (index + .5) * TURN / 12
        val foot = Vec3(cos(theta) * 17.6, 0.0, sin(theta) * 17.6)
        Stele(index, theta, foot, 6.35 + 2.14 * sin(index * 2.6), spawnFloor(foot, STELE_RADIUS))
    }
    private val rubble = Random(177).let { random ->
        List(if (glass) 224 else 86) { index ->
            val angle = random.nextDouble() * TURN
            val radius = random.nextDouble(7.5, 18.0)
            val lift = if (glass) random.nextDouble(1.6, 8.2) else random.nextDouble(1.3, 4.5)
            val size = .06 + .36 * random.nextDouble() * random.nextDouble()
            val delay = random.nextDouble(0.0, 16.0).let { if (index == 0) 0.0 else it }
            val foot = Vec3(cos(angle) * radius, 0.0, sin(angle) * radius)
            Debris(angle, radius, lift, size, delay, spawnFloor(foot, size * INITIAL_SCALE * BLOCK_RADIUS))
        }
    }

    private class Stele(val index: Int, val theta: Double, val foot: Vec3, val height: Double, val floor: Double)
    private class Debris(
        val angle: Double, val radius: Double, val lift: Double,
        val size: Double, val delay: Double, val floor: Double
    )

    fun render(mesh: SpellMesh, age: Double, lifts: List<Tether>, camera: EffectVec) {
        // Keep the view out of the seal clear when casting at close range.
        fun visibility(p: Vec3, radius: Double) =
            if (glass) 1.0 else ease((sqrt(p.distanceToSqr(camera.x, camera.y, camera.z)) - 1.3) / radius)
        eachStone(age, lifts,
            { center, width, height, depth, yaw, band, glint ->
                val k = visibility(center, 3.7)
                if (k > .015) slab(mesh, center, width * k, height * k, depth * k, yaw, band, glint)
            },
            { center, size, angle, dark, light ->
                val r = size * visibility(center, 8.0)
                if (glass || r > .012) mesh.block(center, r, angle, dark, light)
            })
    }

    /**
     * Smallest vertical gap in blocks over the cached collision surfaces, using conservative
     * footprints. Returns positive infinity when no rendered piece is above sampled geometry.
     */
    fun minimumGroundClearance(age: Double): Double {
        var minimum = Double.POSITIVE_INFINITY
        fun measure(center: Vec3, radius: Double, halfHeight: Double) {
            val top = ground.floorAt(center, radius, Double.NEGATIVE_INFINITY)
            minimum = minOf(minimum, center.y - halfHeight - top)
        }
        eachStone(age, emptyList(),
            { center, width, height, depth, _, _, _ -> measure(center, width + depth, height) },
            { center, size, angle, _, _ -> measure(center, size * BLOCK_RADIUS, blockHalfHeight(size, angle)) })
        return minimum
    }

    private fun spawnFloor(foot: Vec3, radius: Double): Double {
        val top = ground.floorAt(foot, radius, Double.NEGATIVE_INFINITY)
        return if (top.isFinite()) top else 0.0
    }

    private inline fun eachStone(
        age: Double, lifts: List<Tether>,
        stele: (Vec3, Double, Double, Double, Double, Int, Double) -> Unit,
        block: (Vec3, Double, Double, Int, Int) -> Unit
    ) {
        if (age <= 6 || age >= stonesEnd) return
        // From t92 to t100 the hover clock slows to zero with continuous velocity.
        val remaining = (100 - age).coerceIn(0.0, 8.0)
        val time = if (age < 92) age else 96 - remaining * remaining / 16
        val pull = ease((time - SpellTiming.LIFT) / 42)
        // Let the banks kick apart on contact, then settle back into the fold.
        val impact = age - SpellTiming.CUT
        val cut = ease(impact / 2.5) * (1.27 - .27 * ease((impact - 2.5) / 6))
        val foldEnd = if (glass) SpellTiming.CLOSE else stonesEnd
        val fold = ease((age - SpellTiming.FOLD) / (foldEnd - SpellTiming.FOLD))
        val scatter = ease((age - SpellTiming.FOLD + 2) / 6)
        val close = if (glass) ease((age - SpellTiming.CLOSE) / (stonesEnd - SpellTiming.CLOSE)) else fold

        for (item in steles) {
            val start = SealMotion.ignition(item.index)
            val rise = ease((time - start) / (48 - start))
            if (rise <= 0) continue
            val buoyancy = ease((time - 34) / 18)
            val bottom = item.floor + CLEARANCE + buoyancy * (.44 + .23 * sin(time * .13 + item.index))
            val yaw = PI / 2 - item.theta + buoyancy * .13 * sin(time * .09 + item.index)
            // The pair nearest the caster frame the scene below the victim.
            val near = ease((-item.foot.z - 7.0) / 10.0)
            val rowHeight = item.height / ROWS * (1 - near * (.27 + .17 * buoyancy))
            val tether = lifts.maxOfOrNull { it.charge(item.index) } ?: .0
            var spacing = .0
            for (row in 0 until ROWS) {
                // Each crest climbs a column. Open the joints below the active
                // band and let them settle in order without intersecting rows.
                val charge = maxOf(.32 * SealMotion.crest(item.theta, age - row * 1.42) * buoyancy,
                    tether, SealMotion.beat(age - row * .44)) * (1 - scatter)
                if (row > 0) spacing += .13 * charge * rise
                val height = rowHeight * rise * (row + .5) + spacing
                val split = cut * cutWeight(item.foot.x, height)
                val scale = (1 - .38 * split) * (1 - .68 * scatter) * (1 - close)
                val halfHeight = rowHeight * .5 * rise * scale
                val width = (.64 - .14 * near) * scale * when (row) {
                    0 -> 1.0
                    ROWS - 1 -> .78
                    else -> .86
                }
                val depth = .255 * scale
                val spot = if (cut == 0.0) item.foot else
                    fracturePosition(item.foot, height, split, fold, close)
                val nominal = (bottom + height + spot.y - halfHeight) * (1 - close)
                val floor = if (cut == 0.0) nominal
                    else ground.floorAt(spot, width + depth, nominal - CLEARANCE, .9) + CLEARANCE
                val litAt = start + 2 + row * 2.6
                val inscription = ease((time - litAt) / 3) * (1 - .78 * ease((time - litAt - 4) / 8))
                val glint = maxOf(.78 * inscription * (1 - .72 * fold), .62 * sin(PI * split), charge)
                stele(Vec3(spot.x, floor + halfHeight, spot.z), width, halfHeight, depth,
                    yaw + .26 * charge + .46 * split + (if (item.foot.x < 0) -1 else 1) * 1.55 * fold, row, glint)
            }
        }

        for (item in rubble) {
            val rise = ease((time - 24 - item.delay) / 30)
            if (rise <= 0) continue
            val theta = item.angle + .22 * rise + 2.05 * pull
            val distance = item.radius * (1 - .38 * pull) + 1.15 * pull
            val surge = SealMotion.crest(theta, age - item.lift) * rise * (1 - scatter)
            val altitude = (item.lift + .63 * sin(time * .16 + item.angle)) * rise +
                (if (glass) 2.75 else .88) * pull + .86 * surge
            val angle = item.angle + (time - 24) * .026 + 2.1 * pull
            val anchor = Vec3(cos(theta) * distance, 0.0, sin(theta) * distance)
            val split = cut * cutWeight(anchor.x, altitude)
            val position = if (cut == 0.0) anchor else fracturePosition(anchor, altitude, split, fold, close)
            val size = item.size * (INITIAL_SCALE + (1 - INITIAL_SCALE) * rise) *
                (1 - .16 * split - .26 * fold - .25 * scatter) * (1 - close)
            val shade = .5 + .5 * sin(item.angle * 3)
            val dark = if (glass) blend(0x10152c, 0x343d62, shade) else blend(0x130e19, 0x493435, shade)
            val vein = if (sin(item.angle * 14) > .0) 0xffcc79 else if (glass) 0x79dbff else 0xeb9852
            val light = blend(if (glass) 0x7487af else 0x897067, vein, maxOf(.36 + .26 * pull, .88 * sin(PI * split), surge))
            val nominal = (item.floor + altitude + position.y) * (1 - close)
            val floor = ground.floorAt(position, size * BLOCK_RADIUS, nominal, 1.2 * rise) + CLEARANCE
            val spin = angle + .52 * split + (if (anchor.x < 0) -1 else 1) * 2.2 * fold
            block(Vec3(position.x, floor + blockHalfHeight(size, spin), position.z), size, spin, dark, light)
        }
    }

    private fun cutWeight(x: Double, height: Double): Double =
        maxOf(ease((height - 2) / 4), .8 * ease((abs(x) - 6) / 9))

    // Split along a climbing diagonal in the local X/Y plane, then roll each bank
    // around the open center in X/Z. Keep the roll low and close it at ground level.
    private fun fracturePosition(anchor: Vec3, height: Double, split: Double, fold: Double, close: Double): Vec3 {
        val side = if (anchor.x < 0) -1.0 else 1.0
        val seam = (height - 3.5 - .23 * anchor.x >= 0)
        val slide = split * (if (seam) 1.0 else -1.0)
        val x = anchor.x + 1.16 * slide + .8 * side * fold
        val z = anchor.z + .48 * side * split
        val roll = side * .88 * fold
        val cosine = cos(roll)
        val sine = sin(roll)
        val radius = (1 - .13 * fold) * (1 - close)
        return Vec3((x * cosine + z * sine + side * 1.48 * split) * radius,
            .46 * slide - fold * minOf(height * .30, 1.4),
            (z * cosine - x * sine) * radius * (1 - .16 * fold))
    }

    private fun slab(mesh: SpellMesh, center: Vec3, w: Double, h: Double, d: Double, yaw: Double, row: Int, glint: Double) {
        val cosine = cos(yaw)
        val sine = sin(yaw)
        fun point(x: Double, y: Double, z: Double) = center.add(x * cosine + z * sine, y, z * cosine - x * sine)
        // Two cut faces around a recessed, luminous vein. The cap narrows into an obelisk.
        val crown = row == ROWS - 1
        val base = row == 0
        val top = if (crown) .08 else if (base) .85 else .97
        val low = if (base) 1.0 else .97
        val metal = blend(0x925c30, 0xffba53, glint)
        val edge = blend(0xe4ac5b, 0xfffee4, glint)
        val core = if (glass) blend(0x476c93, 0xb8fbff, glint) else blend(0x89512d, 0xffedb6, glint)
        val shade = if (glass) blend(0x0b0e22, 0x202f55, glint) else blend(0x080712, 0x201928, glint)
        val blue = if (glass) blend(0x263252, 0x557ead, glint) else blend(0x231d2c, 0x59414a, glint)
        val polish = .5 + .5 * sin(4.0 * yaw + row * 1.63 + 3 * glint)
        for (face in -1..1 step 2) {
            fun vertex(x: Double, y: Double, z: Double): Vec3 {
                val taper = low + (top - low) * (.5 + y * .5)
                return point(face * w * x * taper, y * h, face * d * z * taper)
            }
            fun strip(x0: Double, z0: Double, x1: Double, z1: Double, dark: Int, light: Int) {
                mesh.panel(vertex(x0, -1.0, z0), vertex(x1, -1.0, z1),
                    vertex(x1, 1.0, z1), vertex(x0, 1.0, z0), dark, light)
            }
            val width = .068 + .074 * glint
            strip(-width, .81, width, .81, if (base) metal else core, if (crown || glint > .55) edge else core)
            for (side in -1..1 step 2) {
                val x = side.toDouble()
                val lit = side * face == 1
                val bevel = if (lit) edge else metal
                strip(width * x, .81, .32 * x, 1.0, shade, if (lit) blue else shade)
                strip(.32 * x, 1.0, .81 * x, .94, if (lit) blue else shade, if (lit) 0x788eb3 else blue)
                if (mesh.crowded) {
                    strip(.81 * x, .94, x, .56, if (lit) metal else 0x593929, bevel)
                } else {
                    strip(.81 * x, .94, .88 * x, .87, metal, blend(bevel, 0xfff6cc, polish))
                    strip(.88 * x, .87, x, .56, shade, if (lit) metal else 0x58405a)
                }
                if (!mesh.crowded && !crown) {
                    // Inset cuts follow the slope of the dark facet. Leave a thin blue-black
                    // lip underneath the gold leaf instead of drawing a coplanar decal.
                    fun inlay(u: Double, y: Double, depth: Double = .0) =
                        vertex(u * x, y, 1.014 - (u - .32) * .06 / .49 + depth)
                    val y = if (row == 2 || base) -.76 else -.38 + .27 * sin(row * 4.17)
                    val incline = if (row == 3 || row == 4) -.39 else .46
                    val end = y + incline
                    mesh.panel(inlay(.32, y), inlay(.81, end), inlay(.81, end + .2), inlay(.32, y + .2),
                        0x080e20, shade)
                    mesh.panel(inlay(.32, y + .095, .012), inlay(.81, end + .095, .012),
                        inlay(.81, end + .18, .012), inlay(.32, y + .18, .012), metal, edge)
                    if (row == 2 || base) {
                        val jewel = blend(core, 0xfff6cf, glint)
                        mesh.panel(inlay(.38, .32), inlay(.55, -.19), inlay(.74, .32), inlay(.55, .84),
                            shade, jewel)
                    }
                    mesh.panel(inlay(.32, .89), inlay(.81, .89), inlay(.81, .98), inlay(.32, .98),
                        shade, blend(blue, bevel, .46 * polish))
                }
            }
            strip(1.0, -.56, 1.0, .56, shade, blue)
            // Seal the top and bottom of each shard so the fracture exposes gold.
            val y = face.toDouble()
            mesh.panel(vertex(-1.0, y, .81), vertex(1.0, y, .81), vertex(1.0, y, -.81),
                vertex(-1.0, y, -.81), if (face > 0) edge else shade, metal)
        }
    }

    private companion object {
        const val TURN = 2 * PI
        const val ROWS = 6
        const val CLEARANCE = .06
        const val INITIAL_SCALE = .27
        const val STELE_RADIUS = .932 // Half-width plus decorated half-depth.
        const val BLOCK_RADIUS = 1.72 // Bounds SpellMesh.block's horizontal extent under any rotation.

        fun blockHalfHeight(size: Double, angle: Double) = size *
            (abs(sin(angle)) + abs(cos(angle)) +
                .26 * abs(sin(angle)) / sqrt(1 + .26 * .26))
    }
}
