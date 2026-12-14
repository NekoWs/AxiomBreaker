package work.nekow.axiombreaker.mixin

import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.gen.Invoker

/** Keep the renderer's species-specific pose and scale (slimes, fish, giants). */
@Mixin(LivingEntityRenderer::class)
internal interface SpiritPose {
    @Invoker("setupRotations")
    fun axiomBreakerRotate(state: LivingEntityRenderState, stack: PoseStack, yaw: Float, scale: Float)

    @Invoker("scale")
    fun axiomBreakerScale(state: LivingEntityRenderState, stack: PoseStack)
}
