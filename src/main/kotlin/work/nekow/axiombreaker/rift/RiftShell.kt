package work.nekow.axiombreaker.rift

import com.mojang.blaze3d.vertex.QuadInstance
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.block.BlockAndTintGetter
import net.minecraft.client.renderer.block.BlockQuadOutput
import net.minecraft.client.renderer.block.ModelBlockRenderer
import net.minecraft.client.renderer.chunk.ChunkSectionLayer
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.resources.model.geometry.BakedQuad
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import work.nekow.axiombreaker.rift.RiftSlide.Part
import java.util.EnumMap

/** Use the vanilla tesselator, including the actual block variants, tint and
 * lighting. Cull against the moving bank alone to expose the new underside.
 * Resolve the render type once per material, never once per face. */
internal class RiftShell(
    level: ClientLevel, origin: BlockPos, blocks: Long2ObjectOpenHashMap<Part>,
    previous: RiftShell? = null,
) {
    private class Patch(val part: Part, val neighbors: Int) {
        val faces = ArrayList<Face>(3)
    }
    private class Face(val x: Float, val y: Float, val z: Float, val quad: BakedQuad,
                       val layer: ChunkSectionLayer, val solid: Boolean, source: QuadInstance) {
        // ModelBlockRenderer reuses the same scratch instance for every quad.
        val light = QuadInstance().apply {
            for (i in 0..3) {
                setColor(i, source.getColor(i))
                setLightCoords(i, source.getLightCoords(i))
            }
            setOverlayCoords(source.overlayCoords())
        }
    }

    private val patches = Long2ObjectOpenHashMap<Patch>()
    private val layers = EnumMap<ChunkSectionLayer, MutableList<Face>>(ChunkSectionLayer::class.java)

    init {
        val mc = Minecraft.getInstance()
        val view = object : BlockAndTintGetter by level {
            override fun getBlockState(pos: BlockPos) =
                blocks.get(pos.asLong())?.state ?: Blocks.AIR.defaultBlockState()
        }
        val models = mc.modelManager.blockStateModelSet
        val renderer = ModelBlockRenderer(mc.options.ambientOcclusion().get(), true, mc.blockColors)
        val cutoutLeaves = mc.options.cutoutLeaves().get()
        var opaque = false
        var solid = false
        lateinit var patch: Patch
        val output = BlockQuadOutput { x, y, z, quad, instance ->
            val layer = if (opaque) ChunkSectionLayer.SOLID else quad.materialInfo().layer()
            patch.faces.add(Face(x, y, z, quad, layer, solid, instance))
        }
        for (part in blocks.values) {
            val pos = part.pos
            val state = part.state
            val index = pos.asLong()
            var neighbors = 0
            for (face in Direction.entries) {
                val near = blocks.get(BlockPos.offset(index, face)) ?: continue
                neighbors = neighbors or (1 shl (face.ordinal + if (near.state.isSolidRender) 0 else 6))
            }
            if (state.isSolidRender && neighbors == 63) continue
            // New batches usually change a small fraction of the exposed
            // faces. Only retessellate their boundary until the final relight.
            val old = previous?.patches?.get(index)
            if (old?.part === part && old.neighbors == neighbors) patch = old
            else {
                patch = Patch(part, neighbors)
                opaque = ModelBlockRenderer.forceOpaque(cutoutLeaves, state)
                solid = state.isSolidRender
                renderer.tesselateBlock(output, (pos.x - origin.x).toFloat(), (pos.y - origin.y).toFloat(),
                    (pos.z - origin.z).toFloat(), view, pos, state, models.get(state), state.getSeed(pos))
            }
            patches.put(index, patch)
            for (face in patch.faces) layers.getOrPut(face.layer) { ArrayList() }.add(face)
        }
    }

    fun submit(event: SubmitCustomGeometryEvent, offset: Vec3) {
        val stack = event.poseStack
        stack.pushPose()
        stack.translate(offset)
        for ((layer, faces) in layers) {
            val material = when (layer) {
                ChunkSectionLayer.SOLID -> RenderTypes.solidMovingBlock()
                ChunkSectionLayer.CUTOUT -> RenderTypes.cutoutMovingBlock()
                ChunkSectionLayer.TRANSLUCENT -> RenderTypes.translucentMovingBlock()
            }
            event.submitNodeCollector.submitCustomGeometry(stack, material) { pose, buffer ->
                val at = pose.copy()
                for (face in faces) {
                    if (face.solid) {
                        val n = face.quad.direction()
                        if ((face.x + offset.x + .5) * n.stepX + (face.y + offset.y + .5) * n.stepY +
                            (face.z + offset.z + .5) * n.stepZ >= .0) continue
                    }
                    at.set(pose)
                    at.translate(face.x, face.y, face.z)
                    buffer.putBakedQuad(at, face.quad, face.light)
                }
            }
        }
        stack.popPose()
    }
}
