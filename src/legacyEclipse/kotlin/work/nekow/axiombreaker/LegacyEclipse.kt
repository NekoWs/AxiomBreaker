package work.nekow.axiombreaker

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import com.mojang.renderpearl.api.pipeline.BlendFactor
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.CompareOp
import com.mojang.renderpearl.api.pipeline.DepthStencilState
import com.mojang.renderpearl.api.pipeline.RenderPipeline
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import work.nekow.particledrawing.api.procedural.ProceduralPlayback
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.renderer.texture.OverlayTexture
import kotlin.math.atan2

@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object LegacyEclipse {
    private data class Scene(val origin: Manifestation, val playback: ProceduralPlayback)
    private val scenes = mutableListOf<Scene>()

    // All of the stage lighting is in the vertex colors.
    private val pearl = RenderPipeline.builder(RenderPipelines.ENTITY_EMISSIVE_SNIPPET)
        .withLocation(Identifier.fromNamespaceAndPath("axiombreaker", "pipeline/pearl"))
        .withShaderDefine("NO_OVERLAY")
        .withShaderDefine("NO_CARDINAL_LIGHTING")
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withCull(false)
        .build()
    // Light falls off to zero at the edge of the corona. Keep depth testing
    // against the eclipsing body and terrain, but never write the glow to depth.
    private val sunlight = RenderPipeline.builder(RenderPipelines.ENTITY_EMISSIVE_SNIPPET)
        .withLocation(Identifier.fromNamespaceAndPath("axiombreaker", "pipeline/sunlight"))
        .withShaderDefine("NO_OVERLAY")
        .withShaderDefine("NO_CARDINAL_LIGHTING")
        .withColorTargetState(ColorTargetState(BlendFunction(BlendFactor.SRC_ALPHA, BlendFactor.ONE)))
        .withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .withCull(false)
        .build()
    private val corona = RenderType.create("axiombreaker_sunlight", RenderSetup.builder(sunlight)
        .withTexture("Sampler0", Identifier.withDefaultNamespace("textures/block/snow.png"))
        .createRenderSetup())
    private val ivory = RenderType.create("axiombreaker_pearl", RenderSetup.builder(pearl)
        .withTexture("Sampler0", Identifier.withDefaultNamespace("textures/block/snow.png"))
        .createRenderSetup())

    @JvmStatic @SubscribeEvent
    fun pipelines(event: RegisterRenderPipelinesEvent) {
        event.registerPipeline(pearl)
        event.registerPipeline(sunlight)
        Apparition.eclipsePreview = { origin, playback ->
            val scene = Scene(origin, playback)
            scenes.add(scene)
            playback.own { scenes.remove(scene) }
        }
    }

    @JvmStatic @SubscribeEvent
    fun submit(event: SubmitCustomGeometryEvent) {
        val state = event.levelRenderState
        for ((origin, playback) in scenes) {
            val age = playback.age + state.worldPartialTicks
            val sun = origin.rite.eclipse(age) ?: continue
            val alpha = (255 * sun.opacity).toInt()
            if (alpha == 0) continue
            val relative = origin.center.subtract(state.cameraRenderState.pos)
            val poses = event.poseStack
            poses.pushPose()
            poses.translate(relative.x, relative.y, relative.z)
            poses.rotate(Axis.YP.rotation(atan2(origin.forward.x, origin.forward.z).toFloat()))
            poses.translate(0.0, origin.skyY, 46.0)
            poses.rotate(Axis.XP.rotation(-.37f))
            val facing = if (origin.pixel) org.joml.Quaternionf(state.cameraRenderState.orientation) else null
            event.submitNodeCollector.submitCustomGeometry(poses, ivory) { pose, buffer ->
                if (facing == null) sun.render(StoneMesh(pose, buffer, alpha))
                else PixelCloud(pose, buffer, facing, age, alpha).apply {
                    sun.render(this)
                    flush()
                }
            }
            if (!origin.pixel) {
                event.submitNodeCollector.submitCustomGeometry(poses, corona) { pose, buffer ->
                    sun.light(StoneMesh(pose, buffer))
                }
            }
            poses.popPose()
        }
    }
}

private class StoneMesh(
    private val pose: PoseStack.Pose,
    private val buffer: VertexConsumer,
    private val opacity: Int = 255,
) : SpellMesh, EclipseLight {
    private fun point(vertex: Vec3, color: Int, across: Float, vertical: Float, alpha: Int = opacity) {
        buffer.addVertex(pose, vertex.x.toFloat(), vertex.y.toFloat(), vertex.z.toFloat())
            .setColor(color or (alpha shl 24)).setUv(across, vertical).setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(15728880).setNormal(0f, 1f, 0f)
    }

    /** One falloff band on the depth-tested additive layer. */
    override fun glow(a: Vec3, b: Vec3, c: Vec3, d: Vec3, tint: Int, from: Double, to: Double) {
        val hot = (from * 255).toInt().coerceIn(0, 255)
        val cold = (to * 255).toInt().coerceIn(0, 255)
        if (hot + cold == 0) return
        point(a, tint, .5f, .5f, hot)
        point(b, tint, .5f, .5f, hot)
        point(c, tint, .5f, .5f, cold)
        point(d, tint, .5f, .5f, cold)
    }

    override fun panel(first: Vec3, second: Vec3, third: Vec3, fourth: Vec3, tint: Int, end: Int) {
        point(first, tint, 0f, 0f)
        point(second, tint, 1f, 0f)
        point(third, end, 1f, 1f)
        point(fourth, end, 0f, 1f)
    }
}
