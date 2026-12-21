package work.nekow.axiombreaker.mixin

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.RandomSource
import net.minecraft.world.level.block.FallingBlock
import net.minecraft.world.level.block.state.BlockState
import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo
import work.nekow.axiombreaker.grasp.GraspData

/** This is called at publication, after NeoForge has accepted a placement.
 * Cancelled snapshots never detach an otherwise untouched material block. */
@Mixin(ServerLevel::class)
internal abstract class GraspChanges {
    @Suppress("CAST_NEVER_SUCCEEDS") // This method is merged into ServerLevel by Mixin.
    @Inject(method = ["updatePOIOnBlockStateChange"], at = [At("HEAD")])
    private fun graspChanged(pos: BlockPos, old: BlockState, state: BlockState, ci: CallbackInfo) {
        GraspData.onChange(this as ServerLevel, pos, old, state)
    }
}

/** Sand and gravel remain real, mineable blocks while the field holds them.
 * Unbinding wakes their ordinary vanilla scheduled tick. */
@Mixin(FallingBlock::class)
internal abstract class GraspGravity {
    @Inject(method = ["tick"], at = [At("HEAD")], cancellable = true)
    private fun graspGravity(state: BlockState, level: ServerLevel, pos: BlockPos, random: RandomSource, ci: CallbackInfo) {
        if (GraspData.bound(level, pos)) ci.cancel()
    }
}
