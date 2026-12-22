package work.nekow.axiombreaker.mixin

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.RandomSource
import net.minecraft.core.Direction
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.FallingBlock
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.material.Fluid
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.level.material.LavaFluid
import net.minecraft.world.level.redstone.Orientation
import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable
import work.nekow.axiombreaker.grasp.GraspData
import work.nekow.axiombreaker.grasp.Grasp

/** This is called at publication, after NeoForge has accepted a placement.
 * Cancelled snapshots never detach an otherwise untouched material block. */
@Mixin(ServerLevel::class)
internal abstract class GraspChanges {
    @Suppress("CAST_NEVER_SUCCEEDS") // This method is merged into ServerLevel by Mixin.
    @Inject(method = ["updatePOIOnBlockStateChange"], at = [At("HEAD")])
    private fun graspChanged(pos: BlockPos, old: BlockState, state: BlockState, ci: CallbackInfo) {
        GraspData.onChange(this as ServerLevel, pos, old, state)
    }

    // Stop both spreading and decay, including ticks queued by waterlogged
    // neighbours before the field was published. Dismissal queues fresh ticks.
    @Suppress("CAST_NEVER_SUCCEEDS")
    @Inject(method = ["tickFluid"], at = [At("HEAD")], cancellable = true)
    private fun graspFluid(pos: BlockPos, fluid: Fluid, ci: CallbackInfo) {
        if (Grasp.hasLiftableFluid(fluid) && GraspData.bound(this as ServerLevel, pos)) ci.cancel()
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

/** Lava can solidify during neighbour publication, before any fluid tick. */
@Mixin(LiquidBlock::class)
internal abstract class GraspLiquid {
    @Inject(method = ["onPlace"], at = [At("HEAD")], cancellable = true)
    private fun graspLavaPlaced(state: BlockState, level: Level, pos: BlockPos, old: BlockState,
                               moved: Boolean, ci: CallbackInfo) {
        if (level is ServerLevel && state.block === Blocks.LAVA && GraspData.suspendedLava(level, pos)) ci.cancel()
    }

    @Inject(method = ["neighborChanged"], at = [At("HEAD")], cancellable = true)
    private fun graspLavaContact(state: BlockState, level: Level, pos: BlockPos, block: Block,
                                orientation: Orientation?, moved: Boolean, ci: CallbackInfo) {
        if (level is ServerLevel && state.block === Blocks.LAVA && GraspData.suspendedLava(level, pos)) ci.cancel()
    }
}

/** A bound lava cell can neither ignite terrain nor be displaced by inflowing water. */
@Mixin(LavaFluid::class)
internal abstract class GraspLava {
    @Inject(method = ["randomTick"], at = [At("HEAD")], cancellable = true)
    private fun graspLavaFire(level: ServerLevel, pos: BlockPos, state: FluidState, random: RandomSource,
                             ci: CallbackInfo) {
        if (GraspData.suspendedLava(level, pos)) ci.cancel()
    }

    @Inject(method = ["canBeReplacedWith"], at = [At("HEAD")], cancellable = true)
    private fun graspLavaDisplacement(state: FluidState, level: BlockGetter, pos: BlockPos, other: Fluid,
                                     direction: Direction, cir: CallbackInfoReturnable<Boolean>) {
        if (level is ServerLevel && GraspData.suspendedLava(level, pos)) cir.returnValue = false
    }
}
