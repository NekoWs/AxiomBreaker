package work.nekow.axiombreaker.mixin

import net.minecraft.client.renderer.extract.LevelExtractor
import net.minecraft.core.BlockPos
import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.Shadow
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo
import work.nekow.axiombreaker.grasp.GraspClient

/** A single server delta dirties a 3³ block neighbourhood in two vanilla
 * callbacks. Mark the identical 1–8 distinct sections just once per callback.
 * Keep the special player-change priority and larger ranges untouched. */
@Mixin(LevelExtractor::class)
internal abstract class GraspSections {
    @Shadow abstract fun setSectionRangeDirty(x0: Int, y0: Int, z0: Int, x1: Int, y1: Int, z1: Int)

    @Inject(method = ["setBlockDirty(Lnet/minecraft/core/BlockPos;Z)V"], at = [At("HEAD")], cancellable = true)
    private fun graspChange(pos: BlockPos, playerChanged: Boolean, ci: CallbackInfo) {
        if (playerChanged || !GraspClient.bulkUpdates) return
        graspSectionRange(pos.x, pos.y, pos.z)
        ci.cancel()
    }

    @Inject(method = ["setBlocksDirty"], at = [At("HEAD")], cancellable = true)
    private fun graspDelta(x0: Int, y0: Int, z0: Int, x1: Int, y1: Int, z1: Int, ci: CallbackInfo) {
        if (!GraspClient.bulkUpdates || x0 != x1 || y0 != y1 || z0 != z1) return
        graspSectionRange(x0, y0, z0)
        ci.cancel()
    }

    private fun graspSectionRange(x: Int, y: Int, z: Int) {
        setSectionRangeDirty((x - 1) shr 4, (y - 1) shr 4, (z - 1) shr 4,
            (x + 1) shr 4, (y + 1) shr 4, (z + 1) shr 4)
    }
}
