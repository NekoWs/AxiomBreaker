package work.nekow.axiombreaker.rift

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import kotlin.math.*

/** Extrude the line where the blade enters the ground down its plane.
 * Both banks travel forward. Expose the mouth, but keep the far bank
 * intact above the underground part of the cut. */
internal object RiftCliff {
    private const val SAFE_RADIUS = 3.0
    private const val MAX_DEPTH = 47

    // Sample the gesture itself, not the much wider damage fan. A wall
    // in front of a level sweep must not turn it into a ground strike.
    private fun contact(cut: RiftPlane, surface: (Int, Int) -> Int?): Vec3? {
        // Try the lower end first on diagonal gestures. Reversing the
        // swipe then selects the same contact on uneven ground.
        val end = if (cut.along.y > 0) -1.0 else 1.0
        for (fraction in doubleArrayOf(0.0, end * .5, -end * .5, end, -end)) {
            val ray = cut.forward.add(cut.along.scale(cut.slope * fraction)).normalize()
            if (ray.y >= -.025) continue
            var hillside = 0
            for (i in 1..ceil(cut.reach).toInt()) {
                val x = floor(cut.eye.x + ray.x * i).toInt()
                val z = floor(cut.eye.z + ray.z * i).toInt()
                val height = surface(x, z)
                if (height == null) {
                    hillside = 0
                    continue
                }
                val y = height + 1.0
                if (y >= cut.eye.y) {
                    // A rising hillside may meet the ray on its face,
                    // above the caster's feet. Ignore isolated fence posts.
                    if (++hillside >= 3 && -ray.y * i >= .75)
                        return cut.eye.add(ray.scale(i - 1.0))
                    continue
                }
                hillside = 0
                if (cut.eye.y + ray.y * i > y) continue
                val t = ((y - cut.eye.y) / ray.y).coerceIn(i - 1.0, i.toDouble())
                return cut.eye.add(ray.scale(t))
            }
        }
        return null
    }

    class Column(val surface: BlockPos, val top: Int, val bottom: Int, val priority: Double, val graze: Boolean)

    fun trace(cut: RiftPlane, surface: (Int, Int) -> Int?, graze: Boolean = false, emit: (Column) -> Unit): Boolean {
        val n = if (cut.normal.y < 0) cut.normal.reverse() else cut.normal
        val h = hypot(n.x, n.z)
        if ((!cut.sweepsGround && !graze) || h < .025) return false
        val hit = contact(cut, surface) ?: return false
        val entry = floor(hit.y - 1e-6).toInt()
        // On the actual blade, every block down advances n.y / h blocks.
        // Compress very shallow angles smoothly towards 2:1 so a grazing
        // cut still reaches depth within the player's loaded terrain.
        val slope = n.y / h
        val advance = if (slope > 1.0) 2.0 - 1.0 / slope else max(.16, slope)
        // The horizontal component of the upward normal points downhill.
        // March along the dominant tangent axis so every x/z is unique.
        val ux = n.x / h
        val uz = n.z / h
        val acrossX = abs(ux) >= abs(uz)
        val across = if (acrossX) ux else uz
        val along = if (acrossX) uz else ux
        val center = if (acrossX) hit.x else hit.z
        val origin = if (acrossX) hit.z else hit.x
        val eyeAlong = if (acrossX) cut.eye.z else cut.eye.x
        val radius = ceil(cut.reach).toInt()
        val start = -7.0 / across
        val end = (20.0 + (if (graze) 16 else MAX_DEPTH) * advance) / across
        val low = floor(min(start, end)).toInt()
        val high = ceil(max(start, end)).toInt()
        val columns = ArrayList<Column>()
        for (row in floor(eyeAlong).toInt() - radius..floor(eyeAlong).toInt() + radius) {
            val line = floor(center - (row + .5 - origin) * along / across).toInt()
            for (col in line + low..line + high) {
                val x = if (acrossX) col else row
                val z = if (acrossX) row else col
                val dx = x + .5 - cut.eye.x
                val dz = z + .5 - cut.eye.z
                // At steep pitches the 3D fan also contains ground behind
                // the caster. Never open a second lip across their feet.
                if (dx * dx + dz * dz < SAFE_RADIUS * SAFE_RADIUS || dx * ux + dz * uz < 0) continue
                val u = x + .5 - hit.x
                val v = z + .5 - hit.z
                val t = u * uz - v * ux
                val d = u * ux + v * uz
                // Spend most of the volume near the impact, then narrow
                // the distant wings without truncating the centre line.
                val strength = 1.0 / (1.0 + t * t / 1444.0)
                val width = if (graze) 4.0 + 2.5 * strength else 4.5 + 13.0 * strength + .6 * sin(t * .19)
                val lip = -.29 * width + .55 * sin(t * .10) + .3 * sin(t * .47)
                val depth = if (graze) (10.0 + 6.0 * strength).roundToInt()
                    else (16.0 + 27.0 * strength + 2.2 * sin(t * .16) + 1.1 * sin(t * .53))
                        .roundToInt().coerceAtMost(MAX_DEPTH)
                // Both edges advance with depth. The near edge catches up
                // gradually, leaving a narrowing but connected opening.
                // Solve for q once per x/z, avoiding gaps and duplicate edits.
                val taper = min(advance * .35, (width - 3.0) * .31 / depth)
                val first = max(0, ceil((d - lip - width) / (advance - taper)).toInt())
                val last = min(depth - 1, floor((d - lip) / (advance + taper)).toInt())
                if (first > last) continue
                val y = surface(x, z) ?: continue
                var top = min(y, entry - first)
                var bottom = entry - last
                while (top >= bottom && !cut.contains(dx, top + .5 - cut.eye.y, dz, .6)) top--
                while (bottom <= top && !cut.contains(dx, bottom + .5 - cut.eye.y, dz, .6)) bottom++
                if (top < bottom) continue
                // A thin lip would leave a sheet of floating turf or snow.
                if ((!graze && top == entry) || y - top < 3) top = y
                if (graze) bottom = max(bottom, top - 15)
                val priority = abs(t) + .65 * (entry - top).coerceAtLeast(0)
                columns.add(Column(BlockPos(x, y, z), top, bottom, priority, graze))
            }
        }
        // Never fall back to lifting the terrain if an edge is unloaded,
        // a column is protected, or the excavation budget is exhausted.
        columns.sortBy { it.priority }
        for (column in columns) emit(column)
        return true
    }
}
