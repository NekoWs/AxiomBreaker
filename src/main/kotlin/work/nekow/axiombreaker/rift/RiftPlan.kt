package work.nekow.axiombreaker.rift

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.BlockTags
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.SnowyBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.rift.RiftTerrain.Part
import work.nekow.axiombreaker.rift.RiftTerrain.Slice
import kotlin.math.sqrt

/** Plan from the released fan. Discover all intersections before growing
 * any single bank, so a near wall cannot hide the skyline behind it. */
internal class RiftPlan(private val level: ServerLevel, private val job: Slice) {
    private val sight = job.sight
    private val plane = job.plane
    private val cut = plane.cut
    private val floor = minOf(job.caster.blockY - 1,
        sight.surface(job.caster.blockX, job.caster.blockZ) ?: job.caster.blockY - 1)
    private val side = Direction.getApproximateNearest(plane.normal.x, plane.normal.y, plane.normal.z)
    private val across = arrayOf(side, side.opposite)
    private val seen = LongOpenHashSet()
    private val cells = Long2ObjectOpenHashMap<Part>()
    private val queue = ArrayList<Part>()
    private val direct = Long2ObjectLinkedOpenHashMap<Part>()
    private val ground = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MIN_VALUE) }
    private val foothills = LongLinkedOpenHashSet()
    private var excavated = 0
    private var carried = 0
    private var moveLimit = MAX_BLOCKS
    private var digLimit = MAX_EXCAVATION

    private fun read(pos: BlockPos): BlockState? {
        if (!level.isInWorldBounds(pos)) return null
        return sight.chunk(pos.x, pos.z)?.getBlockState(pos)
    }

    private fun removal(pos: BlockPos, state: BlockState) =
        Part(pos, state, if (state.hasBlockEntity()) level.getBlockEntity(pos) else null)

    fun collect() {
        // Reserve the ground under the blade, then let the same stroke
        // displace exposed ridges and buildings above the local foundation.
        job.cliff = RiftCliff.trace(cut, sight::surface, emit = ::cliff)
        if (job.cliff) {
            // Share the existing packet budget between both operations.
            moveLimit -= excavated
            digLimit += excavated
        } else if (cut.upright) RiftFault.trace(cut, sight::surface, ::fault)
        RiftTerrain.visit(cut, maxOf(level.minY, floor - 24), level.maxY, ::seed)
        // At steep pitches the sampled plane can already be far below
        // the foundation while the opening still touches a mountain.
        val contacts = foothills.iterator()
        while (contacts.hasNext()) include(BlockPos.of(contacts.nextLong()))
        var index = 0
        while (index < queue.size && queue.size + carried < moveLimit) {
            val pos = queue[index++].pos
            for (face in Direction.entries) include(pos.relative(face))
            // A detached roof or ornament often has a gap over its wall.
            // Cross air only, never a protected block or a fluid.
            val top = sight.top(pos.x, pos.z) ?: continue
            if (top > pos.y + 1 && read(pos.above())?.isAir == true)
                bridge(pos, Direction.UP, minOf(24, top - pos.y))
        }
        // Clear fixtures and liquids before moving the supports around
        // them. A support may have claimed a loose layer discovered earlier.
        for (part in direct.values) {
            part.sever = true
            job.faults.addFirst(ArrayDeque(listOf(part)))
            excavated++
        }
        rows()
        // One end of a diagonal can catch the ground even if the other
        // points skyward. Only nick the ground if nothing else was hit.
        if (!job.busy && !job.cliff && !cut.upright && cut.dipsDown)
            RiftCliff.trace(cut, sight::surface, graze = true, emit = ::cliff)
    }

    // Only the snow touching a snowy surface is bound to that surface.
    // The rest of a snow wall still splits like ordinary masonry.
    private fun snowCap(pos: BlockPos, state: BlockState) =
        RiftMove.snowPack(state) && read(pos.below())?.block is SnowyBlock

    private fun attached(pos: BlockPos, state: BlockState) =
        RiftMove.cover(state) || RiftMove.loose(state) || snowCap(pos, state)

    // Only dry attachments move. Liquids have their own cut positions,
    // even when there is no movable support beneath them.
    private fun cover(pos: BlockPos): List<Part> {
        var layers: ArrayList<Part>? = null
        for (dy in 1..MAX_COVER) {
            val p = pos.above(dy)
            val state = read(p) ?: break
            if (!attached(p, state)) break
            if (layers == null) layers = ArrayList()
            layers.add(Part(p, state))
        }
        return layers ?: emptyList()
    }

    // Keep the snow and its support in one change so neighbour updates
    // cannot invalidate the saved SNOWY state halfway through a column.
    private fun append(column: ArrayDeque<Part>, pos: BlockPos, state: BlockState) {
        val part = removal(pos, state)
        if (state.block is SnowyBlock && column.lastOrNull()?.state?.`is`(BlockTags.SNOW) == true &&
            column.last().pos.y == pos.y + 1) part.cover = listOf(column.removeLast())
        column.add(part)
    }

    // Low terraces, snow and small outcrops belong to the ground.
    // A ridge must also meet the blade: do not lift a distant skyline
    // just because the plane extended below its base.
    private fun raised(x: Int, z: Int, high: Int): Boolean {
        if (high < floor + MIN_RISE) return false
        val foot = BlockPos(x, floor + 1, z)
        val crest = BlockPos(x, high, z)
        return plane.inGap(foot) || plane.stepAt(foot) != plane.stepAt(crest)
    }

    private fun cliff(slice: RiftCliff.Column) {
        val limit = if (slice.graze) MAX_EXCAVATION else MAX_CLIFF
        if (excavated >= limit) return
        val surface = slice.surface
        val open = slice.top == surface.y
        val top = when {
            !open -> slice.top
            slice.graze -> surface.y + cover(surface).size
            else -> sight.cliffTop(surface)
        }
        // A canopy or a floating roof cannot shield the floor beneath
        // it. Require real, movable relief where the ridge meets its base.
        if (open && !slice.graze && raised(surface.x, surface.z, surface.y)) {
            val foot = BlockPos(surface.x, floor + 1, surface.z)
            val state = read(foot)
            if (state != null && plane.includes(foot) && RiftMove.movable(level, foot, state)) {
                if (plane.inGap(foot)) foothills.add(foot.asLong())
                return
            }
        }
        // A buried slice starts inside the rock. Do not tunnel under
        // bedrock by skipping the solid cap above its upper boundary.
        if (!open) {
            val probe = BlockPos.MutableBlockPos(surface.x, surface.y, surface.z)
            for (y in surface.y downTo top + 1) {
                probe.setY(y)
                val state = read(probe) ?: return
                if (!state.isAir && !RiftMove.breakable(level, probe, state)) return
            }
        }
        ground.put(BlockPos.asLong(surface.x, 0, surface.z), top)
        val bottom = maxOf(level.minY, slice.bottom)
        val column = ArrayDeque<Part>()
        for (y in top downTo bottom) {
            val pos = BlockPos(surface.x, y, surface.z)
            val state = read(pos) ?: break
            if (state.isAir) continue
            if (!RiftMove.breakable(level, pos, state)) break
            append(column, pos, state)
            if (++excavated == limit) break
        }
        if (column.isNotEmpty()) job.faults.add(column)
    }

    private fun fault(surface: BlockPos, depth: Int) {
        if (excavated >= MAX_EXCAVATION) return
        // Thin raised floors move with buildings. A sheet at ground
        // level or a liquid surface must open even above an air pocket.
        if (surface.y > floor && read(surface)?.fluidState?.isEmpty == true &&
            (1..3).any { read(surface.below(it))?.isAir != false }) return
        var top = surface
        // The motion heightmap misses flowers, torches and thin snow.
        while (top.y - surface.y < MAX_COVER && read(top.above())?.isAir == false) top = top.above()
        ground.put(BlockPos.asLong(top.x, 0, top.z), top.y)
        val column = ArrayDeque<Part>()
        val ridge = (surface.y - floor).coerceIn(0, 96)
        var solid = 0
        var liquid = 0
        var pos = top
        while (solid < depth + ridge && excavated < MAX_EXCAVATION) {
            val state = read(pos) ?: break
            if (!RiftMove.breakable(level, pos, state)) break
            if (solid >= depth && (solid + liquid >= depth + ridge || !plane.inGap(pos) ||
                    !cut.contains(Vec3.atCenterOf(pos).subtract(cut.eye), .6))) break
            // Give water its own depth allowance. Every cell remains an
            // independent edit, including the water above a veto or bedrock.
            if (!state.fluidState.isEmpty && liquid < MAX_COVER) liquid++
            else if (pos.y <= surface.y) solid++
            append(column, pos, state)
            excavated++
            pos = pos.below()
        }
        if (column.isNotEmpty()) job.faults.add(column)
    }

    private fun seed(pos: BlockPos) {
        if (queue.size + carried >= moveLimit) return
        val top = sight.top(pos.x, pos.z) ?: return
        // Don't start from the buried part of a downward stroke. The
        // surface intersection is already handled by the fault.
        if (pos.y <= floor && top <= floor || pos.y <= ground.get(BlockPos.asLong(pos.x, 0, pos.z))) return
        if (job.cliff) {
            if (!raised(pos.x, pos.z, top)) return
            if (pos.y <= floor) {
                include(BlockPos(pos.x, floor + 1, pos.z))
                return
            }
        }
        val hit = if (pos.y <= top) read(pos) else null
        if (hit != null && !hit.isAir) {
            if (!hit.fluidState.isEmpty) {
                include(pos)
                // Cut through the thickness of a water wall, not only
                // its centre voxel, without following the entire ocean.
                for (face in across) {
                    for (n in 1..12) {
                        val next = pos.relative(face, n)
                        if (!plane.inGap(next) || read(next)?.fluidState?.isEmpty != false) break
                        include(next)
                    }
                }
                return
            }
            if (attached(pos, hit)) {
                include(pos)
                for (dy in 1..MAX_COVER) {
                    val below = pos.below(dy)
                    val state = read(below) ?: break
                    if (attached(below, state)) continue
                    include(below)
                    break
                }
                return
            }

            // On a solid plateau sample the interior sparsely. Keep every
            // exposed intersection across the view before growing inward.
            if (pos.y == top || !RiftMove.movable(level, pos, hit) || (pos.x + pos.y * 3 + pos.z * 5) and 15 == 0 ||
                Direction.entries.any { read(pos.relative(it))?.isAir == true }) include(pos)
            return
        }
        // Cross a small opening in a wall or a storey directly over the cut.
        // Stop on the first obstacle, even when that block cannot move.
        if (side.axis == Direction.Axis.Y) {
            if (pos.y <= top + 1) {
                bridge(pos, Direction.UP, minOf(5, top - pos.y))
                if (pos.y > floor + 1) bridge(pos, Direction.DOWN, 1)
            }
        } else if (pos.y > floor) {
            bridge(pos, side, 2)
            bridge(pos, side.opposite, 2)
        }
    }

    private fun bridge(pos: BlockPos, face: Direction, distance: Int) {
        for (i in 1..distance) {
            val next = pos.relative(face, i)
            if (read(next)?.isAir != true) {
                include(next)
                break
            }
        }
    }

    private fun include(pos: BlockPos) {
        if (cells.size + carried >= moveLimit || !seen.add(pos.asLong()) || pos.y < floor - 24 ||
            pos.y <= ground.get(BlockPos.asLong(pos.x, 0, pos.z))) return
        val aboveContact = job.cliff && pos.y > floor && foothills.contains(BlockPos.asLong(pos.x, floor + 1, pos.z))
        if (!plane.includes(pos, aboveContact)) return
        if (job.cliff && (pos.y <= floor || (sight.top(pos.x, pos.z) ?: return) < floor + MIN_RISE)) return
        val state = read(pos) ?: return
        if (state.isAir || pos.distToCenterSqr(cut.eye) < 4.0) return
        val snow = snowCap(pos, state)
        if (snow || !RiftMove.movable(level, pos, state)) {
            if (plane.inGap(pos) && excavated + direct.size < digLimit &&
                RiftMove.breakable(level, pos, state)) direct.put(pos.asLong(), removal(pos, state))
            if (snow) include(pos.below())
            return
        }
        if (pos.y <= floor) {
            // The foundation stays anchored. A hanging section can extend
            // below foot level, provided there is open space underneath it.
            if ((sight.top(pos.x, pos.z) ?: return) <= floor ||
                (1..12).none { read(pos.below(it))?.isAir == true }) return
        }
        val cell = Part(pos, state)
        val layers = cover(pos)
        if (cells.size + carried + 1 + layers.size > moveLimit) return
        cell.cover = layers
        carried += layers.size
        for (layer in layers) {
            seen.add(layer.pos.asLong())
            direct.remove(layer.pos.asLong())
        }
        if (layers.isNotEmpty()) {
            val above = layers.last().pos.above()
            if (read(above)?.fluidState?.isEmpty == false) include(above)
        }
        cells.put(pos.asLong(), cell)
        queue.add(cell)
    }

    /** Each bank translates away from the plane, so its discrete rows
     * never cross. Move through like material only as a complete chain. */
    private fun rows() {
        // Allow for the 96 blocks of bank above or below the fan.
        val passes = Array(2) { Array((cut.reach.toInt() + 96) / 32 + 1) { ArrayDeque<List<Part>>() } }
        val arrivals = LongOpenHashSet()
        for (part in queue) {
            val step = plane.stepAt(part.pos)
            val target = part.pos.offset(step)
            if (cells.containsKey(target.asLong()) || !level.worldBorder.isWithinBounds(target)) continue
            val landing = read(target) ?: continue
            val wet = landing.`is`(Blocks.WATER) && target.y > ground.get(BlockPos.asLong(target.x, 0, target.z))
            val row = ArrayList<Part>()
            var cell: Part? = part
            while (cell != null && plane.stepAt(cell.pos) == step) {
                row.add(cell)
                cell = cells.get(cell.pos.subtract(step).asLong())
            }
            // A known obstruction pins the whole chain. Only sever the
            // material in the opening, never an unseen or vetoed row.
            if (!landing.isAir && !wet) {
                for (stuck in row) {
                    if (!plane.inGap(stuck.pos) || excavated + stuck.cost > digLimit) continue
                    if (stuck.cover.any { RiftMove.loose(it.state) && !plane.inGap(it.pos) }) continue
                    stuck.sever = true
                    job.faults.add(ArrayDeque(listOf(stuck)))
                    excavated += stuck.cost
                }
                continue
            }
            if (wet) part.waterAtTarget = landing
            if (carried > 0) arrivals.add(target.asLong())
            val band = sqrt(part.pos.distToCenterSqr(cut.eye)).toInt() / 32
            passes[if (row.size == 1) 0 else 1][band].add(row)
        }
        // Let windowed walls, roofs and floating pieces snap into place
        // before the deep rows. Interleave distance bands within each pass.
        for (bands in passes) {
            val active = ArrayDeque(bands.filter { it.isNotEmpty() })
            while (active.isNotEmpty()) {
                val band = active.removeFirst()
                val row = band.removeFirst()
                if (carried == 0 || attach(row, arrivals)) job.rows.add(row)
                if (band.isNotEmpty()) active.addLast(band)
            }
        }
    }

    // The opposite bank gets first claim to its solid destinations. A
    // tall sand column must not overwrite a wall or vanish outside the cut.
    private fun attach(row: List<Part>, arrivals: LongOpenHashSet): Boolean {
        if (row.none { it.cover.isNotEmpty() }) return true
        val step = plane.stepAt(row.first().pos)
        for (part in row) {
            if (part.cover.isEmpty()) continue
            part.carry = part.cover.all {
                val target = it.pos.offset(step)
                !arrivals.contains(target.asLong()) &&
                    level.worldBorder.isWithinBounds(target) && read(target)?.isAir == true
            }
            if (!part.carry && part.cover.any { RiftMove.loose(it.state) && !plane.inGap(it.pos) }) return false
        }
        for (part in row) if (part.carry) {
            for (layer in part.cover) arrivals.add(layer.pos.offset(step).asLong())
        }
        return true
    }

    companion object {
        private const val MIN_RISE = 6
        private const val MAX_COVER = 32
        const val MAX_BLOCKS = 98_304
        const val MAX_EXCAVATION = 32_768
        // Deep ground cuts borrow room from the movement budget.
        const val MAX_CLIFF = 61_440
    }
}
