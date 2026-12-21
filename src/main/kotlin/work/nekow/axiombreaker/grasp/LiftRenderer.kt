package work.nekow.axiombreaker.grasp

import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.block.MovingBlockRenderState
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.resources.Identifier
import net.minecraft.util.context.ContextKey
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.RenderShape
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import kotlin.math.floor
import kotlin.math.roundToInt

/** A detached moving-block render state for the lifted terrain, using the vanilla feature renderer. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object LiftRenderer {
    private val air = Blocks.AIR.defaultBlockState()
    private val key = ContextKey<List<Frame>>(Identifier.fromNamespaceAndPath("axiombreaker", "lift_terrain"))

    private class Terrain(box: AABB, points: List<BlockPos>, blocks: Array<BlockState>) {
        // One empty sentinel cell on each side lets all six neighbour reads
        // use constant strides. Ordinals are one-based. Zero is empty.
        private val x0 = box.minX.roundToInt() - 1
        private val y0 = box.minY.roundToInt() - 1
        private val z0 = box.minZ.roundToInt() - 1
        private val sx = box.maxX.roundToInt() - x0 + 1
        private val sy = box.maxY.roundToInt() - y0 + 1
        private val sz = box.maxZ.roundToInt() - z0 + 1
        private val strideY = sx * sz
        private val states = arrayOfNulls<BlockState>(strideY * sy)
        private val ordinal = IntArray(states.size)
        private val order = IntArray(blocks.size)
        private val offsets = Direction.entries.map { it.stepX + it.stepY * strideY + it.stepZ * sx }.toIntArray()
        val masks = ByteArray(states.size)
        val surface = IntOpenHashSet()
        var consumed = 0
            private set

        init {
            for (i in points.indices) {
                val p = points[i]
                val index = index(p.x, p.y, p.z)
                states[index] = blocks[i]
                ordinal[index] = i + 1
                order[i] = index
            }
            for (index in order) update(index)
        }

        private fun index(x: Int, y: Int, z: Int) =
            (x - x0) + (z - z0) * sx + (y - y0) * strideY

        fun position(index: Int): BlockPos =
            BlockPos(x0 + index % sx, y0 + index / strideY, z0 + index / sx % sz)

        fun state(index: Int, prefix: Int): BlockState =
            if (ordinal[index] > prefix) states[index] ?: air else air

        fun state(x: Int, y: Int, z: Int, prefix: Int): BlockState {
            if (x !in x0 until x0 + sx || y !in y0 until y0 + sy || z !in z0 until z0 + sz) return air
            return state(index(x, y, z), prefix)
        }

        private fun update(index: Int) {
            val block = state(index, consumed)
            var mask = 0
            if (block.renderShape == RenderShape.MODEL) {
                if (!block.isSolidRender) mask = -1
                else for (i in offsets.indices) {
                    if (!state(index + offsets[i], consumed).isSolidRender) mask = mask or (1 shl i)
                }
            }
            masks[index] = mask.toByte()
            if (mask == 0) surface.remove(index) else surface.add(index)
        }

        fun consume(from: Int, to: Int) {
            require(from == consumed && to in from..order.size)
            consumed = to
            for (i in from until to) {
                val index = order[i]
                surface.remove(index)
                masks[index] = 0
            }
            for (i in from until to) {
                val index = order[i]
                for (offset in offsets) {
                    val near = index + offset
                    if (ordinal[near] > consumed) update(near)
                }
            }
        }
    }

    private class Lift(
        val level: ClientLevel,
        val terrain: Terrain,
        val height: () -> Double
    )

    private fun visible(pos: BlockPos, mask: Int, eye: Vec3): Boolean {
        fun open(face: Direction) = mask and (1 shl face.ordinal) != 0
        return mask == -1 ||
            eye.x <= pos.x && open(Direction.WEST) || eye.x >= pos.x + 1 && open(Direction.EAST) ||
            eye.y <= pos.y && open(Direction.DOWN) || eye.y >= pos.y + 1 && open(Direction.UP) ||
            eye.z <= pos.z && open(Direction.NORTH) || eye.z >= pos.z + 1 && open(Direction.SOUTH)
    }
    private class LiftBlock(
        val original: BlockPos,
        private val terrain: Terrain,
        private val prefix: Int,
        private val liftY: Int,
    ) : MovingBlockRenderState() {
        // The actual light engine still contains the uncut terrain. Keep
        // newly exposed surfaces lit by the field instead of sampling stone.
        override fun getBrightness(layer: LightLayer, pos: BlockPos): Int {
            val value = lightEngine.getLayerListener(layer).getLightValue(pos)
            return if (layer == LightLayer.BLOCK) maxOf(value, 11) else value
        }

        override fun getBlockState(pos: BlockPos): BlockState =
            terrain.state(pos.x, pos.y - liftY, pos.z, prefix)
    }

    private class Frame(val height: Double, val blocks: List<LiftBlock>)
    private val lifts = LinkedHashMap<Long, Lift>()

    fun show(id: Long, level: ClientLevel, box: AABB, points: List<BlockPos>, blocks: Array<BlockState>, height: () -> Double) {
        lifts.entries.removeIf { it.value.level !== level }
        lifts[id] = Lift(level, Terrain(box, points, blocks), height)
    }

    /** Newly consumed blocks expose only their surviving six neighbors. */
    fun consume(id: Long, from: Int, to: Int) {
        val lift = lifts[id] ?: return
        lift.terrain.consume(from, to)
    }

    fun hide(id: Long) {
        lifts.remove(id)
    }

    fun clear() {
        lifts.clear()
    }

    @JvmStatic @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        val level = Minecraft.getInstance().level
        lifts.entries.removeIf { it.value.level !== level }
    }

    @JvmStatic @SubscribeEvent
    fun extract(event: ExtractLevelRenderStateEvent) {
        val frames = ArrayList<Frame>()
        for (lift in lifts.values) {
            if (lift.level !== event.level) continue
            val height = lift.height()
            if (!height.isFinite() || height < 0) continue
            val step = floor(height).toInt()
            val eye = event.renderState.cameraRenderState.pos.add(.0, -height, .0)
            val terrain = lift.terrain
            val prefix = terrain.consumed
            val blocks = ArrayList<LiftBlock>(terrain.surface.size)
            val iterator = terrain.surface.iterator()
            while (iterator.hasNext()) {
                val index = iterator.nextInt()
                val pos = terrain.position(index)
                if (!visible(pos, terrain.masks[index].toInt(), eye)) continue
                if (!event.frustum.isVisible(AABB(pos).move(0.0, height, 0.0))) continue
                val dest = pos.offset(0, step, 0)
                blocks += LiftBlock(pos, terrain, prefix, step).apply {
                    randomSeedPos = pos
                    blockPos = dest
                    blockState = terrain.state(index, prefix)
                    biome = event.level.getBiome(pos)
                    cardinalLighting = event.level.cardinalLighting()
                    lightEngine = event.level.lightEngine
                }
            }
            if (blocks.isNotEmpty()) frames += Frame(height, blocks)
        }
        event.renderState.setRenderData(key, frames)
    }

    @JvmStatic @SubscribeEvent
    fun submit(event: SubmitCustomGeometryEvent) {
        val state = event.levelRenderState
        val frames = state.getRenderData(key) ?: return
        val camera = state.cameraRenderState.pos
        val poses = event.poseStack
        for (frame in frames) {
            for (block in frame.blocks) {
                val pos = block.original
                poses.pushPose()
                try {
                    poses.translate(pos.x - camera.x, pos.y + frame.height - camera.y, pos.z - camera.z)
                    event.submitNodeCollector.submitMovingBlock(poses, block, 0)
                } finally {
                    poses.popPose()
                }
            }
        }
    }
}
