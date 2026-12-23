package work.nekow.axiombreaker.glass

import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.renderpearl.api.pipeline.*
import com.mojang.renderpearl.api.textures.FilterMode
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.StagedVertexBuffer
import net.minecraft.client.renderer.state.level.LevelRenderState
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import net.minecraft.util.context.ContextKey
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.EventPriority
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.*
import net.neoforged.neoforge.event.GameShuttingDownEvent
import org.joml.Matrix4f
import work.nekow.axiombreaker.Manifestation
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.grasp.GraspAfterheat
import java.util.Optional
import java.util.OptionalDouble
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.roundToInt

/** PD extracts the silver rims. Submit their exact interiors together, sampling
 * one read-only copy of the finished world before the hand and HUD are drawn. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object GlassOptics {
    private fun id(path: String) = Identifier.fromNamespaceAndPath("axiombreaker", path)
    private val key = ContextKey<MutableList<Facet>>(id("glass_facets"))
    private val pipeline = RenderPipeline.builder()
        .withLocation(id("pipeline/prism"))
        .withBindGroupLayout(BindGroupLayouts.PROJECTION)
        .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
        .withBindGroupLayout(BindGroupLayout.builder()
            .withUniform("SceneColor", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("SceneDepth", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("VolumeNoise", UniformType.COMBINED_IMAGE_SAMPLER).build())
        .withVertexShader(id("core/prism"))
        .withFragmentShader(id("core/prism"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withCull(false)
        .build()

    @JvmStatic @SubscribeEvent
    fun register(event: RegisterRenderPipelinesEvent) {
        event.registerOptionalPipeline(pipeline)
        SpellClouds.register(event)
    }

    private var extracting: LevelRenderState? = null
    private var cloudOverlap = .0
    private var staged: StagedVertexBuffer? = null
    private var copy: TextureTarget? = null
    private var volumeNoise: DynamicTexture? = null
    private var primed: CompiledRenderPipeline? = null
    private var primedTransparency = false

    /** RG and BA hold adjacent Z slices of two independent noise fields.
     * Hardware interpolation handles XY, so each 3D octave costs one tap. */
    private fun noiseTexture(): DynamicTexture {
        volumeNoise?.let { return it }
        val random = java.util.Random(0x6c756d656eL)
        val cells = IntArray(256 * 256) { random.nextInt() and 0x00ff00ff }
        val image = NativeImage(256, 256, false)
        for (y in 0..255) for (x in 0..255) {
            val next = ((y + 71) and 255) * 256 + ((x + 37) and 255)
            image.setPixelABGR(x, y, cells[y * 256 + x] or (cells[next] shl 8))
        }
        return DynamicTexture({ "Grasp turbulent density" }, image).also { volumeNoise = it }
    }

    // Bracket the normal-priority PD extract callback. No live scene references
    // cross into the render pass, even for a paused or late-starting playback.
    @JvmStatic @SubscribeEvent(priority = EventPriority.HIGHEST)
    fun begin(event: ExtractLevelRenderStateEvent) {
        extracting = event.renderState
        cloudOverlap = .0
        event.renderState.setRenderData(key, null)
    }

    // PD fragments are composited before clouds, even in OIT. Soften the
    // deck only when it is between the camera and the active spell.
    fun cloudSpan(bounds: AABB, weight: Double = 1.0) {
        val state = extracting ?: return
        if (weight <= cloudOverlap || !state.cameraRenderState.cullFrustum.isVisible(bounds)) return
        val y = state.cameraRenderState.pos.y
        val top = state.cloudHeight + 4.0
        val overlap = minOf(maxOf(bounds.maxY, y) - state.cloudHeight, top - minOf(bounds.minY, y))
        cloudOverlap = maxOf(cloudOverlap, ease((overlap + 8) / 22) * weight)
    }

    @JvmStatic @SubscribeEvent(priority = EventPriority.LOWEST)
    fun end(event: ExtractLevelRenderStateEvent) {
        val state = event.renderState
        SpellClouds.prepareFrame(state, cloudOverlap, !state.getRenderData(key).isNullOrEmpty() || GraspAfterheat.active(state))
        extracting = null
    }

    internal class Facet(val a: Vec3, val b: Vec3, val c: Vec3, val nodes: PrismMotion.Face,
                         val color: Int, val angle: Float, val crack: Float) {
        // A full-screen impact is composited last, over all ordinary lenses.
        val depth = when (color ushr 16 and 255) {
            12, 17, 22, 30, 34, 40 -> -1.0
            39 -> -.75
            33, 37, 45 -> -.5
            19, 20, 23, 27, 29, 41 -> Double.MAX_VALUE
            36, 42, 44 -> Double.MAX_VALUE * .875
            31, 43 -> Double.MAX_VALUE * .75
            16, 35, 46 -> Double.MAX_VALUE * .5
            else -> a.lengthSqr() + b.lengthSqr() + c.lengthSqr()
        }
    }

    class Lens(private val batch: MutableList<Facet>, origin: Manifestation, camera: Vec3) {
        private val offset = origin.center.subtract(camera)
        private val f = origin.forward
        private fun relative(v: Vec3) = offset.add(v.x * f.z + v.z * f.x, v.y, v.z * f.z - v.x * f.x)

        // Material 9 is a pair of wedges with opposite screen displacements.
        // Their shared centerline never follows the blade back to the captive.
        fun slit(start: Vec3, end: Vec3, mid: Vec3, half: Vec3, strength: Double) {
            if (strength <= .01) return
            val color = ((strength * 255).roundToInt() shl 24) or (9 shl 16)
            val a = relative(start)
            val b = relative(end)
            batch.add(Facet(a, b, relative(mid.subtract(half)), PrismMotion.Face(0, 0, 3), color, 0f, 0f))
            batch.add(Facet(a, b, relative(mid.add(half)), PrismMotion.Face(2, 2, 5), color, 0f, 0f))
        }

        // Material 10 fades from the advancing rim to the clear inner edge.
        fun wave(a: Vec3, b: Vec3, c: Vec3, d: Vec3, power: Double) {
            if (power < .01) return
            val color = ((power * 255).roundToInt() shl 24) or (10 shl 16)
            val p = relative(a)
            val r = relative(c)
            batch.add(Facet(p, relative(b), r, PrismMotion.Face(1, 1, 4), color, 0f, 0f))
            batch.add(Facet(p, r, relative(d), PrismMotion.Face(1, 4, 4), color, 0f, 0f))
        }

        fun submit(triangle: PrismMotion.Triangle, face: PrismMotion.Face, petal: PrismMotion.Petal, power: Double) {
            // The side index occupies two bits of blue. Keep the upper six
            // for the position of the contact highlight along the pane.
            val color = ((power * 255).roundToInt().coerceIn(0, 255) shl 24) or (petal.index shl 16) or
                ((petal.glimmer * 63).roundToInt() shl 2)
            batch.add(Facet(relative(triangle.a), relative(triangle.b), relative(triangle.c),
                face, color, petal.angle.toFloat(), petal.crack.toFloat()))
        }
    }

    fun visible(origin: Manifestation): Boolean {
        val camera = extracting?.cameraRenderState ?: return true
        val box = AABB.ofSize(origin.center, 48.0, 2 * (origin.focusY + 22.0), 48.0)
        return camera.cullFrustum.isVisible(box)
    }

    fun lens(origin: Manifestation): Lens? {
        val state = extracting ?: return null
        if (RenderSystem.getCompiledPipelineNullable(pipeline) == null) return null
        val batch = state.getRenderData(key) ?: ArrayList<Facet>(288).also { state.setRenderData(key, it) }
        return Lens(batch, origin, state.cameraRenderState.pos)
    }

    // Material 12 carries a world-space point on the blade and its direction.
    // The vertex shader projects both with the same matrices as the PD scene.
    fun impact(anchor: Vec3, along: Vec3, phase: Double, power: Double) {
        val state = extracting ?: return
        if (power < .005 || RenderSystem.getCompiledPipelineNullable(pipeline) == null) return
        val batch = state.getRenderData(key) ?: ArrayList<Facet>(5).also { state.setRenderData(key, it) }
        val p = anchor.subtract(state.cameraRenderState.pos)
        val color = ((power * 255).roundToInt() shl 24) or (12 shl 16) or ((phase * 255).roundToInt() shl 8)
        batch.add(Facet(p, p, p, PrismMotion.Face(0, 1, 2), color,
            atan2(along.z, along.x).toFloat(), asin(along.y.coerceIn(-1.0, 1.0)).toFloat()))
    }

    /** All Grasp surfaces share the single depth/color copy with Glass and
     * Rift. Relight the ground before adding mist, plasma and lens exposure. */
    fun grasp(mode: Int, center: Vec3, right: Vec3, up: Vec3, time: Double, detail: Double, power: Double,
              spin: Double = .0) {
        val state = extracting ?: return
        if (power < .004 || RenderSystem.getCompiledPipelineNullable(pipeline) == null) return
        val batch = state.getRenderData(key) ?: ArrayList<Facet>(24).also { state.setRenderData(key, it) }
        val p = center.subtract(state.cameraRenderState.pos)
        val color = ((power.coerceAtMost(1.0) * 255).roundToInt() shl 24) or (mode shl 16)
        fun face(a: Vec3, b: Vec3, c: Vec3, uv: PrismMotion.Face) {
            batch.add(Facet(a, b, c, uv, color, time.toFloat(), detail.toFloat()))
        }
        if (mode == 16 || mode == 17 || mode == 19 || mode == 20 || mode in 22..23 ||
            mode == 25 || mode == 27 || mode in 29..32 || mode in 34..37 || mode == 39 || mode in 40..46) {
            // Two low bits identify the screen triangle's corners. The other
            // fourteen carry the extra angular phase accrued while suspended.
            val rotation = ((spin % (2 * Math.PI)) * (16384 / (2 * Math.PI))).roundToInt() and 16383
            batch.add(Facet(p, p, p, PrismMotion.Face(0, 1, 2),
                color or (rotation shl 2), time.toFloat(), detail.toFloat()))
            return
        }
        val a = p.subtract(right).subtract(up)
        val b = p.add(right).subtract(up)
        val c = p.add(right).add(up)
        val d = p.subtract(right).add(up)
        face(a, b, c, PrismMotion.Face(0, 3, 5))
        face(a, c, d, PrismMotion.Face(0, 5, 2))
    }

    @JvmStatic @SubscribeEvent
    fun draw(event: RenderLevelStageEvent.AfterLevel) {
        val batch = event.levelRenderState.getRenderData(key)
        val shader = RenderSystem.getCompiledPipelineNullable(pipeline)
        val renderer = Minecraft.getInstance().gameRenderer
        val transparency = renderer.useImprovedTransparency()
        val idle = batch.isNullOrEmpty() && !GraspAfterheat.active(event.levelRenderState)
        if (shader == null || (idle && shader === primed && transparency == primedTransparency)) {
            copy?.destroyBuffers()
            copy = null
            return
        }
        val target = renderer.mainRenderTarget()
        val color = target.colorTextureView ?: return
        val depth = target.depthTextureView ?: return
        val source = copy?.takeIf { it.width == target.width && it.height == target.height &&
            it.colorTexture?.format == color.texture().format && it.depthTexture?.format == depth.texture().format }
            ?: run {
                copy?.destroyBuffers()
                TextureTarget("Ninefold scene", target.width, target.height, color.texture().format,
                    depth.texture().format).also { copy = it }
            }
        val buffer = staged ?: StagedVertexBuffer({ "Ninefold facets" }, 24576).also { staged = it }
        buffer.endDraw()
        val draw = buffer.appendDraw(DefaultVertexFormat.POSITION_TEX_COLOR, PrimitiveTopology.TRIANGLES)
        val writer = buffer.getVertexBuilder(draw)
        if (idle) {
            // Some GL drivers defer native code generation to the first draw.
            // Prime both world rendering modes when first used or reloaded.
            // This zero-area triangle does not cover any pixels.
            repeat(3) {
                writer.addVertex(0f, 0f, -1f).setUv(0f, 0f).setColor(13 shl 16)
            }
        } else GraspAfterheat.write(event.levelRenderState, writer)
        batch?.sortByDescending { it.depth }
        for (face in batch.orEmpty()) {
            fun vertex(p: Vec3, node: Int) {
                // Green/blue retain the material coordinates after separation.
                val attributes = face.color or ((node / 3) shl 8) or (node % 3)
                writer.addVertex(p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                    .setUv(face.angle, face.crack).setColor(attributes)
            }
            vertex(face.a, face.nodes.a)
            vertex(face.b, face.nodes.b)
            vertex(face.c, face.nodes.c)
        }
        buffer.upload()
        val info = buffer.getExecuteInfo(draw) ?: return
        val view = RenderSystem.getDynamicUniforms().writeTransform(Matrix4f(event.modelViewMatrix))
        val encoder = RenderSystem.getDevice().createCommandEncoder()
        encoder.copyTextureToTexture(color.texture(), requireNotNull(source.colorTexture), 0, 0, 0, 0, 0, target.width, target.height)
        encoder.copyTextureToTexture(depth.texture(), requireNotNull(source.depthTexture), 0, 0, 0, 0, 0, target.width, target.height)
        val samplers = RenderSystem.getSamplerCache()
        val noise = noiseTexture()
        encoder.createRenderPass({ "Ninefold refraction" }, color, Optional.empty(), depth, OptionalDouble.empty()).use { pass ->
            RenderSystem.bindDefaultUniforms(pass)
            pass.setUniform("DynamicTransforms", view)
            pass.setUniform("SceneColor", requireNotNull(source.colorTextureView), samplers.getClampToEdge(FilterMode.LINEAR))
            pass.setUniform("SceneDepth", requireNotNull(source.depthTextureView), samplers.getClampToEdge(FilterMode.NEAREST))
            pass.setUniform("VolumeNoise", noise.textureView, samplers.getRepeat(FilterMode.LINEAR))
            pass.setPipeline(shader)
            pass.setVertexBuffer(0, info.vertexBuffer().slice())
            pass.setIndexBuffer(info.indexBuffer(), info.indexType())
            pass.drawIndexed(info.indexCount(), 1, info.firstIndex(), info.baseVertex(), 0)
        }
        primed = shader
        primedTransparency = transparency
    }

    @JvmStatic @SubscribeEvent
    fun finish(event: RenderFrameEvent.Post) {
        staged?.endFrame()
        if (copy != null && Minecraft.getInstance().level == null) {
            copy?.destroyBuffers()
            copy = null
        }
    }

    @JvmStatic @SubscribeEvent
    fun close(event: GameShuttingDownEvent) {
        primed = null
        volumeNoise?.close()
        volumeNoise = null
        staged?.close()
        staged = null
        copy?.destroyBuffers()
        copy = null
    }
}
