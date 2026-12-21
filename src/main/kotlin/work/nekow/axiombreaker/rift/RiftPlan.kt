package work.nekow.axiombreaker.rift

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState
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
    private val seen = LongOpenHashSet()
    private val cells = Long2ObjectOpenHashMap<Part>()
    private val queue = ArrayList<Part>()
    private val ground = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MIN_VALUE) }
    private var excavated = 0

    private fun read(pos: BlockPos): BlockState? {
        if (!level.isInWorldBounds(pos)) return null
        return sight.chunk(pos.x, pos.z)?.getBlockState(pos)
    }

    fun collect() {
        RiftFault.trace(cut, sight::surface, ::fault)
        RiftTerrain.visit(cut, maxOf(level.minY, floor - 24), level.maxY, ::seed)
        var index = 0
        while (index < queue.size && queue.size < MAX_BLOCKS) {
            val pos = queue[index++].pos
            for (face in Direction.entries) include(pos.relative(face))
            // A detached roof or ornament often has a gap over its wall.
            // Cross air only, never a protected block or a fluid.
            val top = sight.top(pos.x, pos.z) ?: continue
            if (top > pos.y + 1 && read(pos.above())?.isAir == true)
                bridge(pos, Direction.UP, minOf(24, top - pos.y))
        }
        rows()
    }

    private fun fault(top: BlockPos, depth: Int) {
        if (excavated >= MAX_EXCAVATION) return
        // Thin, elevated surfaces belong to the moving banks, not the soil.
        if ((1..3).any { read(top.below(it))?.isAir != false }) return
        val column = ArrayDeque<Part>()
        val cover = top.above()
        val state = read(cover)
        if (state != null && !state.isAir && RiftMove.friable(level, cover, state)) column.add(Part(cover, state))
        for (dy in 0 until minOf(depth, MAX_EXCAVATION - excavated - column.size)) {
            val pos = top.below(dy)
            val material = read(pos) ?: break
            if (!RiftMove.friable(level, pos, material)) break
            column.add(Part(pos, material))
        }
        if (column.isEmpty()) return
        job.faults.add(column)
        excavated += column.size
        // Keep the subsoil out of the move queue even if the fault stops
        // at a veto. An overhanging wall or roof is still free to move.
        ground.put(BlockPos.asLong(top.x, 0, top.z), column.first().pos.y)
    }

    private fun seed(pos: BlockPos) {
        if (queue.size >= MAX_BLOCKS) return
        val top = sight.top(pos.x, pos.z) ?: return
        // Don't start from the buried part of a downward stroke. The
        // surface intersection is already handled by the fault.
        if (pos.y <= floor && top <= floor) return
        if (pos.y <= top && read(pos)?.isAir == false) {
            // On a solid plateau sample the interior sparsely. Keep every
            // exposed intersection across the view before growing inward.
            if (pos.y == top || (pos.x + pos.y * 3 + pos.z * 5) and 15 == 0 ||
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
        if (cells.size >= MAX_BLOCKS || !seen.add(pos.asLong()) || pos.y < floor - 24 ||
            !plane.includes(pos) || pos.y <= ground.get(BlockPos.asLong(pos.x, 0, pos.z))) return
        val state = read(pos) ?: return
        if (!RiftMove.movable(level, pos, state)) return
        if (pos.y <= floor) {
            // The foundation stays anchored. A hanging section can extend
            // below foot level, provided there is open space underneath it.
            if ((sight.top(pos.x, pos.z) ?: return) <= floor ||
                (1..12).none { read(pos.below(it))?.isAir == true }) return
        }
        if (pos.distToCenterSqr(cut.eye) < 4.0) return
        val cell = Part(pos, state)
        cells.put(pos.asLong(), cell)
        queue.add(cell)
    }

    /** Each bank translates away from the plane, so its discrete rows
     * never cross. Move through like material only as a complete chain. */
    private fun rows() {
        // Allow for the 96 blocks of bank above or below the fan.
        val passes = Array(2) { Array((cut.reach.toInt() + 96) / 32 + 1) { ArrayDeque<List<Part>>() } }
        for (part in queue) {
            val step = plane.stepAt(part.pos)
            val target = part.pos.offset(step)
            if (cells.containsKey(target.asLong()) || read(target)?.isAir != true) continue
            val row = ArrayList<Part>()
            var cell: Part? = part
            while (cell != null && plane.stepAt(cell.pos) == step) {
                row.add(cell)
                cell = cells.get(cell.pos.subtract(step).asLong())
            }
            val band = sqrt(part.pos.distToCenterSqr(cut.eye)).toInt() / 32
            passes[if (row.size == 1) 0 else 1][band].add(row)
        }
        // Let windowed walls, roofs and floating pieces snap into place
        // before the deep rows. Interleave distance bands within each pass.
        for (bands in passes) {
            val active = ArrayDeque(bands.filter { it.isNotEmpty() })
            while (active.isNotEmpty()) {
                val band = active.removeFirst()
                job.rows.add(band.removeFirst())
                if (band.isNotEmpty()) active.addLast(band)
            }
        }
    }

    private companion object {
        const val MAX_BLOCKS = 98_304
        const val MAX_EXCAVATION = 32_768
    }
}
