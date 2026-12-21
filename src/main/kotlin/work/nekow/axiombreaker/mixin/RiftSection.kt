package work.nekow.axiombreaker.mixin

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.chunk.RenderSectionRegion
import net.minecraft.client.renderer.chunk.SectionCopy
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher
import net.minecraft.core.BlockPos
import net.minecraft.world.level.BlockAndLightGetter
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.PalettedContainer
import org.spongepowered.asm.mixin.Final
import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.Mutable
import org.spongepowered.asm.mixin.Shadow
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo
import work.nekow.axiombreaker.rift.RiftProjection

@Mixin(SectionCopy::class)
internal abstract class RiftSection {
    @Shadow @Final @Mutable private var section: PalettedContainer<BlockState>? = null

    @Inject(method = ["<init>"], at = [At("RETURN")])
    private fun axiomBreakerProject(chunk: LevelChunk, index: Int, ci: CallbackInfo) {
        section = RiftProjection.paint(chunk, index, section)
    }
}

/** Previously empty destinations must not fade in like newly loaded chunks. */
@Mixin(SectionRenderDispatcher.RenderSection::class)
internal abstract class RiftArrival {
    @Shadow private var uploadedTime = 0L
    @Shadow abstract fun getSectionNode(): Long

    @Inject(method = ["updateUploadTime"], at = [At("HEAD")])
    private fun axiomBreakerArrival(ci: CallbackInfo) {
        if (uploadedTime == 0L && RiftProjection.projected(getSectionNode())) uploadedTime = 1L
    }
}

/** Only terrain mesh samples see the temporary skyline. */
@Mixin(RenderSectionRegion::class)
internal abstract class RiftSkylight : BlockAndLightGetter {
    @Shadow @Final private lateinit var level: ClientLevel

    override fun getBrightness(layer: LightLayer, pos: BlockPos): Int {
        val actual = lightEngine.getLayerListener(layer).getLightValue(pos)
        if (layer != LightLayer.SKY || actual == 15) return actual
        return RiftProjection.sky(level, pos, actual)
    }
}
