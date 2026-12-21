package work.nekow.axiombreaker.rift

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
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
    private val seen = LongOpenHashSet()
    private val cells = Long2ObjectOpenHashMap<Part>()
    private val queue = ArrayList<Part>()
    private val ground = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MIN_VALUE) }
    private var excavated = 0
    private var carried = 0

    private fun read(pos: BlockPos): BlockState? {
        if (!level.isInWorldBounds(pos)) return null
        return sight.chunk(pos.x, pos.z)?.getBlockState(pos)
    }

    fun collect() {
        RiftFault.trace(cut, sight::surface, ::fault)
        RiftTerrain.visit(cut, maxOf(level.minY, floor - 24), level.maxY, ::seed)
        var index = 0
        while (index < queue.size && queue.size + carried < MAX_BLOCKS) {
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

    // Only the snow touching a snowy surface is bound to that surface.
    // The rest of a snow wall still splits like ordinary masonry.
    private fun snowCap(pos: BlockPos, state: BlockState) =
        RiftMove.snowPack(state) && read(pos.below())?.block is SnowyBlock

    private fun attached(pos: BlockPos, state: BlockState) =
        RiftMove.cover(state) || RiftMove.loose(state) || RiftMove.waterCover(state) || snowCap(pos, state)

    // A column's surface can be above the actual soil (water) or invisible
    // to the height map (snow and grass). Bind both to the same transaction.
    private fun cover(pos: BlockPos, moving: Boolean): List<Part> {
        var layers: ArrayList<Part>? = null
        for (dy in 1..MAX_COVER) {
            val p = pos.above(dy)
            val state = read(p) ?: break
            if (state.isAir) break
            if (RiftMove.waterCover(state)) {
                if (moving && !plane.inGap(p)) break
            } else if (!RiftMove.cover(state) && !snowCap(p, state) && !(moving && RiftMove.loose(state))) break
            if (layers == null) layers = ArrayList()
            layers.add(Part(p, state))
        }
        return layers ?: emptyList()
    }

    private fun fault(surface: BlockPos, depth: Int) {
        if (excavated >= MAX_EXCAVATION) return
        var top = surface
        while (surface.y - top.y < MAX_COVER) {
            val state = read(top) ?: return
            if (!RiftMove.waterCover(state) && !RiftMove.cover(state) && !snowCap(top, state)) break
            top = top.below()
        }
        // Thin floors belong to the moving banks. Ice at ground level is
        // anchored, so a sheet over an air pocket needs the fault instead.
        if ((1..3).any { read(top.below(it))?.isAir != false } &&
            (top.y > floor || read(top)?.`is`(BlockTags.ICE) != true)) return
        val column = ArrayDeque<Part>()
        val layers = cover(top, moving = false)
        // A tall ridge can extend far above the caster. Stop the extra
        // cut as soon as a sloped blade exits the opening.
        val ridge = (top.y - floor).coerceIn(0, 96)
        var waterDepth = 0
        var reachedBed = false
        dig@ for (dy in 0 until depth + ridge) {
            var pos = top.below(dy + waterDepth)
            var material = read(pos) ?: break
            // A frozen river can have several ice shelves. Treat water
            // beneath each as cover of the next solid layer, just like an
            // open river. Never cross rock into a buried aquifer.
            val submerged = RiftMove.waterCover(material)
            if (submerged) {
                if (reachedBed || column.lastOrNull()?.state?.`is`(BlockTags.ICE) != true) break
                do {
                    if (layers.size + waterDepth >= MAX_COVER) break@dig
                    waterDepth++
                    pos = pos.below()
                    material = read(pos) ?: break@dig
                } while (RiftMove.waterCover(material))
            }
            if (dy >= depth && (!plane.inGap(pos) || !cut.contains(Vec3.atCenterOf(pos).subtract(cut.eye), .6))) break
            if (!RiftMove.friable(level, pos, material)) break
            if (!material.`is`(BlockTags.ICE) && !material.`is`(BlockTags.SNOW)) reachedBed = true
            val part = Part(pos, material)
            if (dy == 0) part.cover = layers
            else if (submerged) part.cover = cover(pos, moving = false)
            if (excavated + part.cost > MAX_EXCAVATION) break
            excavated += part.cost
            if (dy > 0 && !submerged && material.block is SnowyBlock && RiftMove.snowPack(column.last().state)) {
                val snow = column.removeLast()
                part.cover = listOf(snow) + snow.cover
                snow.cover = emptyList()
            }
            column.add(part)
        }
        if (column.isEmpty()) return
        job.faults.add(column)
        // Keep the subsoil out of the move queue even if the fault stops
        // at a veto. An overhanging wall or roof is still free to move.
        ground.put(BlockPos.asLong(top.x, 0, top.z), top.y + layers.size)
    }

    private fun seed(pos: BlockPos) {
        if (queue.size + carried >= MAX_BLOCKS) return
        val top = sight.top(pos.x, pos.z) ?: return
        // Don't start from the buried part of a downward stroke. The
        // surface intersection is already handled by the fault.
        if (pos.y <= floor && top <= floor) return
        val hit = if (pos.y <= top) read(pos) else null
        if (hit != null && !hit.isAir) {
            if (attached(pos, hit)) {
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
        if (cells.size + carried >= MAX_BLOCKS || !seen.add(pos.asLong()) || pos.y < floor - 24 ||
            !plane.includes(pos) || pos.y <= ground.get(BlockPos.asLong(pos.x, 0, pos.z))) return
        val state = read(pos) ?: return
        if (snowCap(pos, state)) {
            include(pos.below())
            return
        }
        if (!RiftMove.movable(level, pos, state)) return
        if (pos.y <= floor) {
            // The foundation stays anchored. A hanging section can extend
            // below foot level, provided there is open space underneath it.
            if ((sight.top(pos.x, pos.z) ?: return) <= floor ||
                (1..12).none { read(pos.below(it))?.isAir == true }) return
        }
        if (pos.distToCenterSqr(cut.eye) < 4.0) return
        val cell = Part(pos, state)
        val layers = cover(pos, moving = true)
        if (cells.size + carried + 1 + layers.size > MAX_BLOCKS) return
        cell.cover = layers
        carried += layers.size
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
                    if (!plane.inGap(stuck.pos) || excavated + stuck.cost > MAX_EXCAVATION) continue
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
                if (!it.state.fluidState.isEmpty) return@all true
                val target = it.pos.offset(step)
                !arrivals.contains(target.asLong()) &&
                    level.worldBorder.isWithinBounds(target) && read(target)?.isAir == true
            }
            if (!part.carry && part.cover.any { RiftMove.loose(it.state) && !plane.inGap(it.pos) }) return false
        }
        for (part in row) if (part.carry) {
            for (layer in part.cover) if (part.carries(layer)) arrivals.add(layer.pos.offset(step).asLong())
        }
        return true
    }

    companion object {
        private const val MAX_COVER = 32
        const val MAX_BLOCKS = 98_304
        const val MAX_EXCAVATION = 32_768
    }
}
