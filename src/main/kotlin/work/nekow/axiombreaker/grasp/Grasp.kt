package work.nekow.axiombreaker.grasp

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.LevelReader
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.rift.RiftSight
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

/** Geometry shared by the renderer and the server. The starting ray fixes the
 * column and the lever arm. Neither elapsed time nor yaw enters the lift. */
internal object Grasp {
    const val RADIUS = 32
    const val DEPTH = RADIUS * 2 + 1
    const val ABOVE = 16
    val radii = listOf(4, 8, 16, RADIUS)
    const val CAPACITY = (RADIUS * 2 + 1) * (RADIUS * 2 + 1) * (DEPTH + ABOVE)
    const val RISE = 128
    const val DRAW = 62
    const val RANGE = 112.0
    const val REACH = 192.0
    const val HOLD = 72000

    fun lever(player: Player, hit: Vec3): Double = hypot(hit.x - player.x, hit.z - player.z).coerceAtLeast(5.0)

    fun height(start: Float, pitch: Float, lever: Double, limit: Int): Double {
        if (!start.isFinite() || !pitch.isFinite() || !lever.isFinite()) return 0.0
        // Continue linearly near the poles, where a tangent would flip signs.
        fun slope(angle: Float): Double {
            val a = angle.toDouble().coerceIn(-68.0, 68.0)
            return tan(Math.toRadians(a)) + (angle - a) * .124
        }
        // The first few degrees remain precise. A long pull gains leverage
        // even at close range. There is no easing or accumulated velocity.
        val degrees = (start - pitch).toDouble().coerceAtLeast(.0)
        val normal = (slope(start) - slope(pitch)) * lever
        val sweep = degrees * (.30 + .014 * degrees)
        return maxOf(normal, sweep).coerceIn(0.0, limit.toDouble())
    }

    fun center(anchor: BlockPos): Vec3 = Vec3.atCenterOf(anchor)

    fun hasWater(state: BlockState) = Fluids.WATER.isSame(state.fluidState.type)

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
        if (hasWater(a) != hasWater(b)) return false
        // A second slab or another layer is new matter, even though the
        // block ID did not change. Leaf distance and stair shape are not.
        val slab = BlockStateProperties.SLAB_TYPE
        if (a.hasProperty(slab) && a.getValue(slab) != b.getValue(slab)) return false
        return amounts.none { a.hasProperty(it) && a.getValue(it) != b.getValue(it) }
    }

    /** Resolve the visible face once when transmutation begins. Turning to
     * aim never drags the emitter across the terrain or toward the player. */
    fun focus(mark: GraspMark, eye: Vec3): Vec3 {
        val anchor = mark.anchor
        val floor = mark.cells.keys.minOf { it.y }
        val center = center(anchor).add(.0, (floor - anchor.y) * .5, .0)
        val ray = eye.subtract(center)
        val extent = maxOf(abs(ray.x), abs(ray.y), abs(ray.z), .01)
        val face = center.add(ray.scale(minOf(.77, (mark.radius * 1.13 + 3.0) / extent)))
        return Vec3(face.x, maxOf(anchor.y + 3.3 - mark.lift, face.y + .65), face.z)
    }

    fun core(focus: Vec3, amount: Int, total: Int) = focus.add(.0, .9 * amount / total.coerceAtLeast(1), .0)

    private fun scale(amount: Int) = ((cbrt(amount.toDouble()) - 1) / (DEPTH - 1)).coerceIn(.0, 1.0)
    fun power(amount: Int) = if (amount <= 0) .0 else .24 + .76 * scale(amount).pow(.68)
    fun blastRadius(amount: Int) = if (amount <= 0) .0 else 16.0 + 112.0 * scale(amount)

    // Ignore taps. Keep a deliberate single-block window before accelerating
    // through the remaining layers. Each subsequent draw gets its own window.
    fun converted(ticks: Int, total: Int, remaining: Int): Int {
        val n = minOf(total, remaining)
        if (ticks < 3 || n <= 0) return 0
        val u = ((ticks.coerceIn(8, DRAW) - 8).toDouble() / (DRAW - 8))
        return 1 + ((n - 1) * u.pow(1.87)).roundToInt()
    }

    fun mate(pos: BlockPos, state: BlockState): BlockPos? {
        if (!state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) return null
        return if (state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER)
            pos.above() else pos.below()
    }

    fun portion(ticks: Int, total: Int, order: List<BlockPos>, cells: Map<BlockPos, BlockState>) =
        portion(ticks, total, order) { cells[order[it]] }

    inline fun portion(ticks: Int, total: Int, order: List<BlockPos>, stateAt: (Int) -> BlockState?): Int {
        val n = converted(ticks, total, order.size)
        if (n == 0 || n == order.size) return n
        val tail = order[n - 1]
        val state = stateAt(n - 1) ?: return n
        return if (mate(tail, state) == order[n]) n - 1 else n
    }

    /** Linear-time bottom-up sweep. Bucket by height, then walk each layer
     * in a continuous zig-zag so a partial layer has one advancing front. */
    fun order(anchor: BlockPos, cells: Map<BlockPos, BlockState>, level: LevelReader? = null): List<BlockPos> {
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
                if (state.isSolidRender || state.block === Blocks.WATER ||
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
            if (partner.y > p.y && partner in cells) {
                order.add(partner)
                sorted[index(anchor, partner)] = null
            }
        }
        val stack = ArrayDeque<BlockPos>()
        for (p in sorted) {
            if (p == null) continue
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
    fun ray(player: Player, range: Double, skip: Set<BlockPos> = emptySet(), water: Boolean = false): BlockHitResult {
        val level = player.level()
        val from = player.eyePosition
        val end = from.add(player.lookAngle.scale(range))
        val ctx = ClipContext(from, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
        // From shore grab the surface, even when the bottom is out of range.
        // Underwater keep aiming through the water surrounding the camera.
        val surface = water && !player.isUnderWater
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
                        if (surface && hasWater(state)) state.fluidState.getShape(level, pos).clip(from, end, pos) ?: solid
                        else solid
                    }
                }
            }
        }, { miss(end) })
    }

    fun inside(anchor: BlockPos, p: BlockPos) = abs(p.x - anchor.x) <= RADIUS &&
        abs(p.z - anchor.z) <= RADIUS && p.y - anchor.y in 1 - DEPTH..ABOVE
}
