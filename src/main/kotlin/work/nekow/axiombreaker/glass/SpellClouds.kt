package work.nekow.axiombreaker.glass

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline
import com.mojang.renderpearl.api.pipeline.DepthStencilState
import com.mojang.renderpearl.api.pipeline.RenderPipeline
import net.minecraft.client.CloudStatus
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.state.level.LevelRenderState
import net.minecraft.resources.Identifier
import net.minecraft.util.Util
import net.neoforged.neoforge.client.CustomCloudsRenderer
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent
import org.joml.Matrix4fc

/** Classic clouds render after PD and before our optical pass. Retain the
 * vanilla colour, fog, mesh and terrain test, but leave terrain depth intact.
 * Improved transparency already has a separate cloud depth attachment. */
internal object SpellClouds : CustomCloudsRenderer {
    private fun transparent(base: RenderPipeline, name: String) = base.toBuilder()
        .withLocation(Identifier.fromNamespaceAndPath("axiombreaker", "pipeline/$name"))
        .withDepthStencilState(DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
        .build()

    private val fancy = transparent(RenderPipelines.CLOUDS, "clouds")
    private val flat = transparent(RenderPipelines.FLAT_CLOUDS, "flat_clouds")
    fun register(event: RegisterRenderPipelinesEvent) {
        event.registerOptionalPipeline(fancy)
        event.registerOptionalPipeline(flat)
    }

    private var lastFrame = 0L
    private var fade = .0

    fun prepareFrame(state: LevelRenderState, overlap: Double, optics: Boolean) {
        if (state.customCloudsRenderer != null || state.cloudColor ushr 24 == 0) {
            fade = .0
            return
        }
        // A rapid pan past an island should not switch the whole sky in
        // one frame. Let the clouds return even after the last effect ends.
        if (overlap > .0 || fade > .0) {
            val now = Util.getMillis()
            val dt = (now - lastFrame).coerceIn(0, 50).toDouble()
            lastFrame = now
            fade += (overlap - fade).coerceIn(-dt / 260, dt / 120)
            if (fade < .001) fade = .0
            val alpha = ((state.cloudColor ushr 24) * (1 - .79 * fade)).toInt().coerceAtLeast(1)
            state.cloudColor = (state.cloudColor and 0xffffff) or (alpha shl 24)
        }
        if (!optics) return
        val renderer = Minecraft.getInstance().gameRenderer
        if (renderer.useImprovedTransparency()) return
        val status = renderer.gameRenderState().optionsRenderState.cloudStatus
        if (status != CloudStatus.OFF) state.customCloudsRenderer = this
    }

    override fun renderClouds(state: LevelRenderState, status: CloudStatus, matrix: Matrix4fc,
                              pass: RenderPass): Boolean {
        val compiled = RenderSystem.getCompiledPipelineNullable(if (status == CloudStatus.FANCY) fancy else flat)
            ?: return false
        // Vanilla has already prepared the cloud buffers for this frame.
        Minecraft.getInstance().levelRenderer.cloudRenderer().render(status, object : RenderPass by pass {
            override fun setPipeline(pipeline: CompiledRenderPipeline) = pass.setPipeline(compiled)
        })
        return true
    }
}
