package work.nekow.axiombreaker.grasp

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.LevelReader
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.level.material.Fluid
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.common.NeoForgeMod
import work.nekow.axiombreaker.rift.RiftSight
import work.nekow.axiombreaker.ease
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt

/** Geometry shared by the renderer and the server. The starting ray fixes the
 * column and the lever arm. Neither elapsed time nor yaw enters the lift. */
internal object Grasp {
    // The original palette indices are also stored on disk. Keep their
    // coordinate space intact for existing islands, including 65³ saves.
    const val RADIUS = 32
    const val DEPTH = RADIUS * 2 + 1
    const val ABOVE = 16
    const val EDGE = 32
    val radii = listOf(4, 8, EDGE / 2)
    fun edge(radius: Int) = minOf(EDGE, radius * 2 + 1)
    val shares = listOf(0, 25, 50, 75, 100) // zero selects a single unit
    const val CAPACITY = (RADIUS * 2 + 1) * (RADIUS * 2 + 1) * (DEPTH + ABOVE)
    const val RISE = 128
    const val DRAW = 62
    const val IMPLODE = 14
    fun flight(core: Vec3, end: Vec3) = 4 + (core.distanceTo(end) / 41.0).roundToInt().coerceIn(1, 5)
    const val RANGE = 112.0
    const val REACH = 192.0
    const val HOLD = 72000

    fun lever(player: Player, hit: Vec3): Double = hypot(hit.x - player.x, hit.z - player.z).coerceAtLeast(5.0)

    fun view(eye: Vec3, mark: GraspMark, fov: Int = 70): GraspView {
        var low = mark.anchor
        var high = mark.anchor
        for (p in mark.cells.keys) {
            if (p.x < low.x || p.z < low.z) low = BlockPos(minOf(low.x, p.x), low.y, minOf(low.z, p.z))
            if (p.x > high.x || p.z > high.z || p.y > high.y)
                high = BlockPos(maxOf(high.x, p.x), maxOf(high.y, p.y), maxOf(high.z, p.z))
        }
        val x = eye.x - eye.x.coerceIn(low.x.toDouble(), high.x + 1.0)
        val z = eye.z - eye.z.coerceIn(low.z.toDouble(), high.z + 1.0)
        val farX = maxOf(abs(eye.x - low.x), abs(eye.x - high.x - 1.0))
        val farZ = maxOf(abs(eye.z - low.z), abs(eye.z - high.z - 1.0))
        return GraspView(hypot(x, z), high.y + 1.0 - eye.y, fov.coerceIn(30, 110), hypot(farX, farZ))
    }

    fun height(start: Float, pitch: Float, lever: Double, limit: Int, clearance: Int, view: GraspView) =
        GraspPull.height(start, pitch, lever, limit, clearance, view)

    fun center(anchor: BlockPos): Vec3 = Vec3.atCenterOf(anchor)

    fun hasWater(state: BlockState) = Fluids.WATER.isSame(state.fluidState.type)

    fun hasLiftableFluid(fluid: Fluid) = Fluids.WATER.isSame(fluid) || Fluids.LAVA.isSame(fluid)

    fun hasLiftableFluid(state: BlockState) = hasLiftableFluid(state.fluidState.type)

    // Grass can spread onto dirt exposed by a partial conversion. A direct
    // soil transition keeps its binding, a removal to air always severs it.
    private val amounts = listOf(BlockStateProperties.LAYERS, BlockStateProperties.CANDLES,
        BlockStateProperties.FLOWER_AMOUNT, BlockStateProperties.SEGMENT_AMOUNT, BlockStateProperties.EGGS,
        BlockStateProperties.PICKLES)

    fun sameMatter(a: BlockState, b: BlockState): Boolean {
        if (a === b) return true
        fun soil(s: BlockState) = s.block === Blocks.DIRT || s.block === Blocks.GRASS_BLOCK ||
            s.block === Blocks.MYCELIUM
        if (a.block !== b.block) {
            // A current becomes a bubble column and kelp changes its tip as
            // it grows. The original water is still present in these cells.
            fun water(s: BlockState) = s.block === Blocks.WATER || s.block === Blocks.BUBBLE_COLUMN ||
                s.block === Blocks.KELP || s.block === Blocks.KELP_PLANT
            return soil(a) && soil(b) || water(a) && water(b)
        }
        if ((hasLiftableFluid(a) || hasLiftableFluid(b)) && !a.fluidState.type.isSame(b.fluidState.type)) return false
        // A second slab or another layer is new matter, even though the
        // block ID did not change. Leaf distance and stair shape are not.
        val slab = BlockStateProperties.SLAB_TYPE
        if (a.hasProperty(slab) && a.getValue(slab) != b.getValue(slab)) return false
        return amounts.none { a.hasProperty(it) && a.getValue(it) != b.getValue(it) }
    }

    /** Centre on the matter being converted, including after earlier shots. */
    fun focus(order: List<BlockPos>, amount: Int): Vec3 {
        var lo = order.first()
        var hi = lo
        for (i in 1 until amount) {
            val p = order[i]
            if (p.x < lo.x || p.y < lo.y || p.z < lo.z)
                lo = BlockPos(minOf(lo.x, p.x), minOf(lo.y, p.y), minOf(lo.z, p.z))
            if (p.x > hi.x || p.y > hi.y || p.z > hi.z)
                hi = BlockPos(maxOf(hi.x, p.x), maxOf(hi.y, p.y), maxOf(hi.z, p.z))
        }
        return Vec3.atCenterOf(lo).lerp(Vec3.atCenterOf(hi), .5)
    }

    fun coreRadius(target: Int, progress: Double) = .13 + (.6 + 4.25 * power(target)) * ease(progress)

    private fun scale(amount: Int) = ((cbrt(amount.toDouble()) - 1) / (EDGE - 1)).coerceIn(.0, 1.0)
    fun power(amount: Int) = if (amount <= 0) .0 else .24 + .76 * scale(amount).pow(.68)
    fun blastRadius(amount: Int) = if (amount <= 0) .0 else 8.0 + 24.0 * scale(amount)

    // Leave the final sixteen ticks for the last orbital fragments to sink
    // into the core. Visible disintegration alone never unlocks a throw.
    fun converted(ticks: Int, total: Int, remaining: Int): Int {
        val n = minOf(total, remaining)
        if (ticks < 3 || n <= 0) return 0
        return (n * ease((ticks - 2) / 44.0)).roundToInt().coerceIn(1, n)
    }

    fun quota(share: Int, order: List<BlockPos>, cells: Map<BlockPos, BlockState>): Int {
        return completePair((order.size * share / 100).coerceIn(1, order.size), order, cells)
    }

    fun completePair(n: Int, order: List<BlockPos>, cells: Map<BlockPos, BlockState>): Int {
        if (n == 0 || n == order.size) return n
        val tail = order[n - 1]
        return if (mate(tail, cells.getValue(tail)) == order[n]) n + 1 else n
    }

    fun mate(pos: BlockPos, state: BlockState): BlockPos? {
        if (!state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) return null
        return if (state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER)
            pos.above() else pos.below()
    }

    fun portion(ticks: Int, total: Int, order: List<BlockPos>, cells: Map<BlockPos, BlockState>) =
        portion(ticks, total, order) { cells[order[it]] }

    inline fun portion(ticks: Int, total: Int, order: List<BlockPos>, spent: Int = 0,
                       stateAt: (Int) -> BlockState?): Int {
        val n = (converted(ticks, total, spent + order.size) - spent).coerceAtLeast(0)
        if (n == 0 || n == order.size) return n
        val tail = order[n - 1]
        val state = stateAt(n - 1) ?: return n
        return if (mate(tail, state) == order[n]) n - 1 else n
    }

    /** Break the volume into 3³ clumps. Start near its core and open the
     * face towards the viewer so the growing star appears through a breach. */
    fun order(anchor: BlockPos, cells: Map<BlockPos, BlockState>, level: LevelReader? = null,
              eye: Vec3? = null): List<BlockPos> {
        val sorted = arrayOfNulls<BlockPos>(CAPACITY)
        for (p in cells.keys) sorted[index(anchor, p)] = p
        val attached = mutableMapOf<BlockPos, MutableList<BlockPos>>()
        if (level != null) {
            // A partial layer can otherwise remove the very block a flower,
            // wall torch or door still needs. Pull those dependants first.
            var absent = BlockPos.ZERO
            val probe = object : LevelReader by level {
                override fun getBlockState(pos: BlockPos) =
                    if (pos == absent) Blocks.AIR.defaultBlockState() else level.getBlockState(pos)
                override fun getFluidState(pos: BlockPos) = getBlockState(pos).fluidState
                override fun isEmptyBlock(pos: BlockPos) = pos == absent || level.isEmptyBlock(pos)
            }
            for ((p, state) in cells) {
                if (state.isSolidRender || state.block is LiquidBlock ||
                    mate(p, state)?.y?.let { it < p.y } == true) continue
                for (face in Direction.entries) {
                    absent = p.relative(face)
                    if (absent !in cells || absent == mate(p, state)) continue
                    if (!state.canSurvive(probe, p)) attached.getOrPut(absent) { mutableListOf() }.add(p)
                }
            }
        }
        val order = ArrayList<BlockPos>(cells.size)
        fun append(p: BlockPos) {
            sorted[index(anchor, p)] = null
            order.add(p)
            val partner = mate(p, cells.getValue(p)) ?: return
            if (partner.y > p.y && partner in cells && sorted[index(anchor, partner)] != null) {
                order.add(partner)
                sorted[index(anchor, partner)] = null
            }
        }
        val stack = ArrayDeque<BlockPos>()
        val sequence = if (cells.size < 64) sorted.asSequence() else {
            val groups = Array(128) { ArrayList<BlockPos>() }
            val low = cells.keys.minOf { it.y }
            val high = cells.keys.maxOf { it.y }
            val cy = (high + low) * .5
            val toward = eye?.subtract(anchor.x.toDouble(), cy, anchor.z.toDouble())?.normalize() ?: Vec3.ZERO
            for (p in sorted) {
                if (p == null) continue
                val x = Math.floorDiv(p.x - anchor.x, 3)
                val z = Math.floorDiv(p.z - anchor.z, 3)
                val y = Math.floorDiv(p.y - low, 3)
                val d = kotlin.math.sqrt((x * x + z * z) * 9.0 + (low + y * 3 + 1 - cy).let { it * it })
                val front = 3 * x * toward.x + (low + y * 3 + 1 - cy) * toward.y + 3 * z * toward.z
                val noise = ((x * 73856093 xor z * 19349663 xor y * 83492791) ushr 9) and 7
                groups[((d - .98 * front) * 1.38 + noise).toInt().coerceIn(groups.indices)].add(p)
            }
            groups.asSequence().flatMap { it.asSequence() }
        }
        for (p in sequence) {
            if (p == null) continue
            if (sorted[index(anchor, p)] == null) continue
            // A cluster can expose the upper half first. Its lower half
            // owns the pair and must append both in one operation.
            val partner = mate(p, cells.getValue(p))
            if (partner != null && partner.y < p.y && cells[partner]?.let { mate(partner, it) } == p) continue
            if (attached.isEmpty()) { append(p); continue }
            stack.addLast(p)
            while (stack.isNotEmpty()) {
                val head = stack.last()
                val deps = attached.remove(head)
                if (deps != null) {
                    stack.addAll(deps)
                } else {
                    stack.removeLast()
                    if (sorted[index(anchor, head)] != null) append(head)
                }
            }
        }
        return order
    }

    fun index(anchor: BlockPos, p: BlockPos): Int {
        val row = (p.y - anchor.y + DEPTH - 1) * DEPTH + p.z - anchor.z + RADIUS
        val x = if (row and 1 == 0) p.x - anchor.x else anchor.x - p.x
        return row * DEPTH + x + RADIUS
    }

    fun position(anchor: BlockPos, index: Int): BlockPos {
        require(index in 0 until CAPACITY)
        val row = index / DEPTH
        val x = index % DEPTH - RADIUS
        return anchor.offset(if (row and 1 == 0) x else -x, row / DEPTH - DEPTH + 1, row % DEPTH - RADIUS)
    }

    /** Check each visited chunk before asking vanilla for its hit shape. A
     * crosshair beyond the sent world never loads terrain. Charged shots see
     * through the remaining marked blocks, including at partial charge. */
    fun ray(player: Player, range: Double, skip: Set<BlockPos> = emptySet(), fluid: Boolean = false): BlockHitResult {
        val level = player.level()
        val from = player.eyePosition
        val end = from.add(player.lookAngle.scale(range))
        val ctx = ClipContext(from, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
        // From shore grab the surface, even when the bottom is out of range.
        // Keep aiming through the liquid surrounding the camera.
        val waterSurface = fluid && !player.isUnderWater
        val lavaSurface = fluid && !player.isEyeInFluid(NeoForgeMod.LAVA_TYPE.value())
        fun miss(point: Vec3) = BlockHitResult.miss(point, Direction.UP, BlockPos.containing(point))
        return BlockGetter.traverseBlocks(from, end, ctx, { context, pos ->
            when {
                !level.isInsideBuildHeight(pos) -> null
                !level.worldBorder.isWithinBounds(pos) || !level.isLoaded(pos) ||
                    (player is ServerPlayer && !RiftSight.tracked(player, pos)) -> miss(Vec3.atCenterOf(pos))
                pos in skip -> null
                else -> {
                    val state = level.getBlockState(pos)
                    if (state.isAir) null
                    else {
                        val solid = context.getBlockShape(state, level, pos).clip(from, end, pos)
                        if (waterSurface && hasWater(state) || lavaSurface && Fluids.LAVA.isSame(state.fluidState.type))
                            state.fluidState.getShape(level, pos).clip(from, end, pos) ?: solid
                        else solid
                    }
                }
            }
        }, { miss(end) })
    }

    fun inside(anchor: BlockPos, p: BlockPos) = abs(p.x - anchor.x) <= RADIUS &&
        abs(p.z - anchor.z) <= RADIUS && p.y - anchor.y in 1 - DEPTH..ABOVE
}
