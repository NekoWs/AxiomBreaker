package work.nekow.axiombreaker.grasp

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.rift.RiftSight
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tan

/** Geometry shared by the renderer and the server. The starting ray fixes the
 * column and the lever arm. Neither elapsed time nor yaw enters the lift. */
internal object Grasp {
    const val RADIUS = 4
    const val DEPTH = 9
    const val ABOVE = 8
    const val CAPACITY = (RADIUS * 2 + 1) * (RADIUS * 2 + 1) * (DEPTH + ABOVE)
    const val RISE = 32
    const val DRAW = 45
    const val RANGE = 64.0
    const val REACH = 96.0
    const val HOLD = 72000

    fun lever(player: Player, hit: Vec3): Double = hypot(hit.x - player.x, hit.z - player.z).coerceAtLeast(5.0)

    fun height(start: Float, pitch: Float, lever: Double, limit: Int): Double {
        if (!start.isFinite() || !pitch.isFinite() || !lever.isFinite()) return 0.0
        // Continue linearly near the poles, where a tangent would flip signs.
        fun slope(angle: Float): Double {
            val a = angle.toDouble().coerceIn(-68.0, 68.0)
            return tan(Math.toRadians(a)) + (angle - a) * .124
        }
        return ((slope(start) - slope(pitch)) * lever).coerceIn(0.0, limit.toDouble())
    }

    fun center(anchor: BlockPos): Vec3 = Vec3.atCenterOf(anchor).add(.0, -4.0, .0)

    // Grass can spread onto dirt exposed by a partial conversion. A direct
    // soil transition keeps its binding, a removal to air always severs it.
    private val amounts = listOf(BlockStateProperties.LAYERS, BlockStateProperties.CANDLES,
        BlockStateProperties.FLOWER_AMOUNT, BlockStateProperties.SEGMENT_AMOUNT, BlockStateProperties.EGGS,
        BlockStateProperties.PICKLES)

    fun sameMatter(a: BlockState, b: BlockState): Boolean {
        if (a === b) return true
        fun soil(s: BlockState) = s.block === Blocks.DIRT || s.block === Blocks.GRASS_BLOCK ||
            s.block === Blocks.MYCELIUM
        if (a.block !== b.block) return soil(a) && soil(b)
        // A second slab or another layer is new matter, even though the
        // block ID did not change. Leaf distance and stair shape are not.
        val slab = BlockStateProperties.SLAB_TYPE
        if (a.hasProperty(slab) && a.getValue(slab) != b.getValue(slab)) return false
        return amounts.none { a.hasProperty(it) && a.getValue(it) != b.getValue(it) }
    }

    /** Resolve the visible face once when transmutation begins. Turning to
     * aim never drags the emitter across the terrain or toward the player. */
    fun focus(anchor: BlockPos, lift: Int, eye: Vec3): Vec3 {
        val center = center(anchor)
        val ray = eye.subtract(center)
        val extent = maxOf(abs(ray.x), abs(ray.y), abs(ray.z), .01)
        val face = center.add(ray.scale(minOf(.68, 6.45 / extent)))
        return Vec3(face.x, max(anchor.y + 3.3 - lift, face.y + .65), face.z)
    }

    fun core(focus: Vec3, amount: Int, total: Int) = focus.add(.0, .9 * amount / total.coerceAtLeast(1), .0)

    fun power(amount: Int) = sqrt(amount / 729.0).coerceIn(.0, 1.25)
    fun blastRadius(amount: Int) = 4.8 + 5.9 * power(amount).coerceAtMost(1.0)
    // The first tick buys precisely one block, even from a whole mountain.
    fun converted(ticks: Int, total: Int, remaining: Int) = if (ticks <= 0 || total <= 0) 0 else
        (1 + (ticks.coerceAtMost(DRAW) - 1) * (total - 1) / (DRAW - 1)).coerceAtMost(remaining)

    fun mate(pos: BlockPos, state: BlockState): BlockPos? {
        if (!state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) return null
        return if (state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER)
            pos.above() else pos.below()
    }

    fun portion(ticks: Int, total: Int, order: List<BlockPos>, cells: Map<BlockPos, BlockState>): Int {
        val n = converted(ticks, total, order.size)
        if (n == 0 || n == order.size) return n
        val tail = order[n - 1]
        val state = cells[tail] ?: return n
        return if (mate(tail, state) == order[n]) n - 1 else n
    }

    /** Keep nearby voxels together while breaking up perfectly circular layers.
     * At a tie, upper blocks go first so flowers do not lose their supports. */
    fun order(anchor: BlockPos, cells: Map<BlockPos, BlockState>): List<BlockPos> {
        val center = anchor.below(4)
        val sorted = cells.keys.sortedWith(compareByDescending<BlockPos> { it.distSqr(center) }
            .thenByDescending { it.y }.thenBy { it.hashCode() * -1640531527 })
        val order = LinkedHashSet<BlockPos>()
        for (p in sorted) {
            if (!order.add(p)) continue
            val partner = mate(p, cells.getValue(p)) ?: continue
            if (partner in cells) order.add(partner)
        }
        return order.toList()
    }

    /** Check each visited chunk before asking vanilla for its hit shape. A
     * crosshair beyond the sent world never loads terrain. Charged shots see
     * through the remaining marked blocks, including at partial charge. */
    fun ray(player: Player, range: Double, skip: Set<BlockPos> = emptySet()): BlockHitResult {
        val level = player.level()
        val from = player.eyePosition
        val end = from.add(player.lookAngle.scale(range))
        val ctx = ClipContext(from, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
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
                    else context.getBlockShape(state, level, pos).clip(from, end, pos)
                }
            }
        }, { miss(end) })
    }

    fun inside(anchor: BlockPos, p: BlockPos) = abs(p.x - anchor.x) <= RADIUS &&
        abs(p.z - anchor.z) <= RADIUS && p.y - anchor.y in 1 - DEPTH..ABOVE
}
