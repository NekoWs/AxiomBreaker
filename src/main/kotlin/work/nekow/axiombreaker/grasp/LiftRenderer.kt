package work.nekow.axiombreaker.grasp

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

/** A detached moving-block render state for the lifted terrain, using the vanilla feature renderer. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object LiftRenderer {
    private val air = Blocks.AIR.defaultBlockState()
    private val key = ContextKey<List<Frame>>(Identifier.fromNamespaceAndPath("axiombreaker", "lift_terrain"))

    private class Lift(
        val level: ClientLevel,
        val blocks: Map<BlockPos, BlockState>,
        val surface: List<Surface>,
        val height: () -> Double,
    )

    // Vanilla moving-block rendering disables neighbour culling. A full
    // cube only needs a submit if the eye can see one of its open faces.
    // Non-occluding blocks (leaves, stairs, plants) keep the entire model.
    private class Surface(val pos: BlockPos, private val faces: Int) {
        private fun open(face: Direction) = faces and (1 shl face.ordinal) != 0

        fun visible(eye: Vec3): Boolean = faces == -1 ||
            eye.x <= pos.x && open(Direction.WEST) || eye.x >= pos.x + 1 && open(Direction.EAST) ||
            eye.y <= pos.y && open(Direction.DOWN) || eye.y >= pos.y + 1 && open(Direction.UP) ||
            eye.z <= pos.z && open(Direction.NORTH) || eye.z >= pos.z + 1 && open(Direction.SOUTH)
    }

    private class LiftBlock(
        val original: BlockPos,
        private val terrain: Map<BlockPos, BlockState>,
        private val liftY: Int,
    ) : MovingBlockRenderState() {
        // The actual light engine still contains the uncut terrain. Keep
        // newly exposed surfaces lit by the field instead of sampling stone.
        override fun getBrightness(layer: LightLayer, pos: BlockPos): Int {
            val value = lightEngine.getLayerListener(layer).getLightValue(pos)
            return if (layer == LightLayer.BLOCK) maxOf(value, 11) else value
        }

        override fun getBlockState(pos: BlockPos): BlockState =
            terrain[pos.offset(0, -liftY, 0)] ?: air
    }

    private class Frame(val height: Double, val blocks: List<LiftBlock>)
    private val lifts = LinkedHashMap<Long, Lift>()

    fun show(id: Long, level: ClientLevel, blocks: Map<BlockPos, BlockState>, height: () -> Double) {
        lifts.entries.removeIf { it.value.level !== level }
        // Keep an immutable snapshot of the cut, including neighbors of the visible blocks.
        val terrain = blocks.entries.associate { (pos, state) -> pos.immutable() to state }
        val surface = terrain.entries.mapNotNull { (pos, state) ->
            if (state.renderShape != RenderShape.MODEL) return@mapNotNull null
            if (!state.isSolidRender) return@mapNotNull Surface(pos, -1)
            var faces = 0
            for (face in Direction.entries) if (terrain[pos.relative(face)]?.isSolidRender != true)
                faces = faces or (1 shl face.ordinal)
            if (faces == 0) null else Surface(pos, faces)
        }
        lifts[id] = Lift(level, terrain, surface, height)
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
            val blocks = ArrayList<LiftBlock>(lift.surface.size)
            for (face in lift.surface) {
                if (!face.visible(eye)) continue
                val pos = face.pos
                if (!event.frustum.isVisible(AABB(pos).move(0.0, height, 0.0))) continue
                val dest = pos.offset(0, step, 0)
                blocks += LiftBlock(pos, lift.blocks, step).apply {
                    randomSeedPos = pos
                    blockPos = dest
                    blockState = lift.blocks.getValue(pos)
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
