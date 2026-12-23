package work.nekow.axiombreaker.rift

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BedPart
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.neoforged.neoforge.common.CommonHooks
import work.nekow.axiombreaker.rift.RiftTerrain.Part

/** Common contract for terrain jobs that revalidate and edit individual blocks. */
internal interface BreakJob {
    val caster: ServerPlayer
    val sight: RiftSight
    fun valid(level: ServerLevel): Boolean
}

/** Revalidate the exact block immediately before clearing it. No destination
 * is needed and a veto does not mask the rest of the blade. */
internal object RiftBreak {
    private val air = Blocks.AIR.defaultBlockState()
    private val faces = Direction.entries
    private const val FLAGS = Block.UPDATE_ALL or Block.UPDATE_SUPPRESS_DROPS

    private fun ready(level: ServerLevel, pos: BlockPos): BlockState? {
        if (!level.isInWorldBounds(pos)) return null
        return level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4)?.getBlockState(pos)
    }

    fun breakable(level: ServerLevel, pos: BlockPos, state: BlockState) =
        !state.isAir && state.getDestroySpeed(level, pos) >= 0f

    private fun valid(level: ServerLevel, job: BreakJob, part: Part): Boolean {
        val player = job.caster
        val pos = part.pos
        if (!job.sight.valid(pos) || ready(level, pos) !== part.state ||
            part.state.hasBlockEntity() && level.getBlockEntity(pos) !== part.entity ||
            !breakable(level, pos, part.state) || !level.mayInteract(player, pos) ||
            player.blockActionRestricted(level, pos, player.gameMode.gameModeForPlayer) ||
            !part.state.canEntityDestroy(level, pos, player)) return false
        // Do not trigger a chunk load through the ensuing neighbour updates.
        for (face in faces) {
            val near = pos.relative(face)
            if (level.isInsideBuildHeight(near) && ready(level, near) == null) return false
        }
        return true
    }

    private fun approve(level: ServerLevel, job: BreakJob, part: Part) = job.valid(level) &&
        ready(level, part.pos) === part.state &&
        !CommonHooks.fireBlockBreak(level, job.caster.gameMode.gameModeForPlayer, job.caster, part.pos, part.state).isCanceled

    // Vanilla removes the other half during the first neighbour update.
    // Give that position an opportunity to veto the break beforehand.
    private fun partner(level: ServerLevel, part: Part): Part? {
        val state = part.state
        val pos = when {
            state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) ->
                if (state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER)
                    part.pos.above() else part.pos.below()
            state.hasProperty(BlockStateProperties.BED_PART) && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING) -> {
                val facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                part.pos.relative(if (state.getValue(BlockStateProperties.BED_PART) == BedPart.FOOT) facing else facing.opposite)
            }
            else -> return null
        }
        val other = ready(level, pos) ?: return null
        return if (other.block === state.block)
            Part(pos, other, if (other.hasBlockEntity()) level.getBlockEntity(pos) else null) else null
    }

    // Removing a support also breaks a snow layer or the two halves of
    // a standing door/plant. Check their permissions even on plain stone.
    private fun supported(level: ServerLevel, pos: BlockPos): Part? {
        val above = pos.above()
        val state = ready(level, above) ?: return null
        if (!state.`is`(Blocks.SNOW) && !(state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) &&
                state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER)) return null
        return Part(above, state, if (state.hasBlockEntity()) level.getBlockEntity(above) else null)
    }

    fun remove(level: ServerLevel, job: BreakJob, part: Part, after: BlockState = air): Boolean {
        if (level.captureBlockSnapshots || level.restoringBlockSnapshots || !job.valid(level)) return false
        val state = ready(level, part.pos) ?: return false
        // A neighbouring edit can split a chest, uncover grass, change the
        // level of a fluid, or remove the other half of a door altogether.
        if (state.isAir) return true
        if (state.block !== part.state.block) return false
        val live = if (state === part.state) part else Part(part.pos, state, part.entity)
        val other = partner(level, live)
        val attached = supported(level, live.pos)
        val upper = attached?.let { partner(level, it) }
        fun intact() = job.valid(level) && valid(level, job, live) && (other == null || valid(level, job, other)) &&
            (attached == null || valid(level, job, attached)) && (upper == null || valid(level, job, upper))
        if (!intact() || !approve(level, job, live) || other != null && !approve(level, job, other) ||
            attached != null && !approve(level, job, attached) || upper != null && !approve(level, job, upper)) return false
        if (!intact() || attached == null && supported(level, live.pos) != null) return false
        return level.setBlock(part.pos, after, FLAGS)
    }
}
