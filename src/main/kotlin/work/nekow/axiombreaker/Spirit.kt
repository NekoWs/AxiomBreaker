package work.nekow.axiombreaker

import com.mojang.math.Axis
import net.minecraft.client.model.EntityModel
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.context.ContextKey
import net.neoforged.neoforge.client.event.RenderLivingEvent
import work.nekow.axiombreaker.mixin.SpiritPose
import kotlin.math.*

/** The same actor rises without its held items or armour. The original model
 * supplies the silhouette, so a quadruped never turns into a humanoid spirit. */
internal class Spirit(val body: Captive, val age: Double) {
    val rise = ease((age - GazeTiming.DRAIN) / 16)
    val pressure = .41 * ease((age - GazeTiming.SECOND_FALL) / 16) + .59 * ease((age - 308) / 26)
    val fracture = body.brokenAt?.let { (age - it).coerceAtLeast(.0) }
    private val crush = ease((fracture ?: .0) / 4)
    private val escape = if (body.freed) ease((age - GazeTiming.VERDICT - 2) / 7) else .0
    private val strength = (1 - crush) * (1 - escape)
    private val tremor = age * (.27 + .019 * salt(body.id)) + body.seed
    val sway = (.29 * sin(tremor) + .11 * sin(tremor * 2.4)) * rise * strength
    val alpha = ease((age - GazeTiming.DRAIN) / 3) * strength
    val lift = (-.65 + rise * (2.17 + .34 * sin(tremor)) - 1.26 * pressure) * strength
    val breadth = (1.22 + .15 * rise - .34 * pressure) * (1 - .91 * crush)
    val height = (1.0 + .43 * rise - .38 * pressure + .07 * sin(tremor * 1.31)) * (1 - .96 * crush)
    val tilt = 12 * sin(tremor * .59) + pressure * 5 * sin(age * 1.31)
    val hue = blend(0x98f9eb, 0xffe9b0, pressure * pressure)

    companion object {
        val key = ContextKey<Spirit>(Identifier.fromNamespaceAndPath("axiombreaker", "spirit"))

        // A renderer and the state it just extracted are a matching pair.
        // The bus erases their shared generic argument.
        @Suppress("UNCHECKED_CAST")
        fun submit(event: RenderLivingEvent.Pre<*, *, *>) {
            val state = event.renderState
            val soul = state.getRenderData(key) ?: return
            val renderer = event.renderer as LivingEntityRenderer<*, LivingEntityRenderState, *>
            val model = renderer.model as EntityModel<LivingEntityRenderState>
            val texture = renderer.getTextureLocation(state)
            val poses = event.poseStack
            val draw = event.submitNodeCollector
            val scale = state.scale
            val sx = scale * soul.breadth.toFloat()
            val sy = scale * soul.height.toFloat()
            poses.pushPose()
            try {
                val pose = renderer as SpiritPose
                pose.axiomBreakerRotate(state, poses, state.bodyRot, scale)
                poses.rotateDegrees(Axis.ZP, soul.tilt.toFloat())
                poses.scale(-sx, -sy, sx)
                pose.axiomBreakerScale(state, poses)
                poses.translate(.0, -1.501, .0)
                draw.submitModel(model, state, poses, RenderTypes.entityTranslucentCull(texture),
                    LightCoordsUtil.FULL_BRIGHT, OverlayTexture.pack(.91f, false),
                    ink(soul.hue, .92 * soul.alpha), null, 0)
                // A second faint skin slips off at a different speed, with
                // exposed edges that show through the cold silhouette.
                poses.translate(.077 * sin(soul.age * .38), .025, .0)
                poses.scale(1.09f, 1.025f, 1.09f)
                draw.submitModel(model, state, poses, RenderTypes.entityTranslucentEmissive(texture),
                    LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY,
                    ink(0x87e8d5, .32 * soul.alpha), null, 0)
            } finally {
                poses.popPose()
            }
            event.isCanceled = true
        }
    }
}
