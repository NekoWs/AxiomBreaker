package work.nekow.axiombreaker.mixin

import net.minecraft.client.renderer.chunk.SectionCopy
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.PalettedContainer
import org.spongepowered.asm.mixin.Final
import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.Shadow
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo
import work.nekow.axiombreaker.rift.RiftMotion

/** SectionCopy owns a private palette for meshing. Mask the stationary copy
 * while the same stone is being drawn as a moving model. No live level edits. */
@Mixin(SectionCopy::class)
internal abstract class RiftSection {
    @Shadow @Final private var section: PalettedContainer<BlockState>? = null

    @Inject(method = ["<init>"], at = [At("RETURN")])
    private fun axiomBreakerSlide(chunk: LevelChunk, index: Int, ci: CallbackInfo) {
        RiftMotion.mask(chunk, index, section ?: return)
    }
}
