package work.nekow.axiombreaker.rift

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import kotlin.math.*

/** An oblique blade meeting the ground leaves a sloping scarp. Lock
 * the strike to the contact elevation: following every surface height
 * independently would bend the line around roofs and skip terrain steps. */
internal object RiftCliff {
    private const val SAFE_RADIUS = 3.0
    private const val MAX_WIDTH = 20.0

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

    private class Column(val surface: BlockPos, val depth: Int, val priority: Double)

    fun trace(cut: RiftPlane, surface: (Int, Int) -> Int?, emit: (BlockPos, Int) -> Unit): Boolean {
        val n = if (cut.normal.y < 0) cut.normal.reverse() else cut.normal
        val h = hypot(n.x, n.z)
        if (!cut.sweepsGround || h < .025) return false
        val hit = contact(cut, surface) ?: return false
        // The exposed face runs farther along a shallow swing. Looking
        // down steeply brings it close to vertical without an overhang.
        val incline = ((cut.pitch - 6.0) / 62.0).coerceIn(0.0, 1.0)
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
        val span = ceil(MAX_WIDTH / abs(across)).toInt()
        val columns = ArrayList<Column>()
        for (row in floor(eyeAlong).toInt() - radius..floor(eyeAlong).toInt() + radius) {
            val line = floor(center - (row + .5 - origin) * along / across).toInt()
            for (col in line - span..line + span) {
                val x = if (acrossX) col else row
                val z = if (acrossX) row else col
                val dx = x + .5 - cut.eye.x
                val dz = z + .5 - cut.eye.z
                if (dx * dx + dz * dz < SAFE_RADIUS * SAFE_RADIUS ||
                    !cut.contains(dx, hit.y - cut.eye.y, dz, .6)) continue
                val u = x + .5 - hit.x
                val v = z + .5 - hit.z
                val t = u * uz - v * ux
                val d = u * ux + v * uz
                // Spend most of the volume near the impact, then narrow
                // the distant wings without truncating the centre line.
                val strength = 1.0 / (1.0 + t * t / 1444.0)
                val run = (1.5 + 11.5 * (1.0 - incline)) * strength
                val width = 3.5 + 12.0 * strength + .54 * run + .7 * sin(t * .19)
                val lip = -.18 * width + .6 * sin(t * .10) + .32 * sin(t * .47)
                val f = (d - lip) / width
                if (f !in 0.0..1.0) continue
                val y = surface(x, z) ?: continue
                // Carve the incline from the surface down so no shelf
                // of earth is left hanging above the cut.
                val relief = 16.0 + 27.0 * strength + 2.2 * sin(t * .16) + 1.1 * sin(t * .53)
                val near = .26 + 2.3 * f
                val far = .05 + (1.0 - f) * width / max(1.0, run)
                val profile = minOf(near, far, 1.0)
                // Keep the bottom below the contact level even where a
                // building or a rise in the land elevates the height map.
                val height = (y + 1 - floor(hit.y).toInt()).coerceIn(0, 48)
                val depth = (relief * profile).roundToInt() + height
                // Reserve a continuous deep centre on both distant wings
                // before widening them. Near sections get the full profile.
                val margin = max(0.0, abs(f - .56) * width - 1.2)
                val priority = max(0.0, abs(t) - 28.0) * margin + abs(t) * .001
                columns.add(Column(BlockPos(x, y, z), depth, priority))
            }
        }
        // Never fall back to lifting the terrain if an edge is unloaded,
        // a column is protected, or the excavation budget is exhausted.
        columns.sortBy { it.priority }
        for (column in columns) emit(column.surface, column.depth)
        return true
    }
}
