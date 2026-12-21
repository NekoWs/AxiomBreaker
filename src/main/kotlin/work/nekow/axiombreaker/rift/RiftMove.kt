package work.nekow.axiombreaker.rift

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.HangingEntity
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CarvedPumpkinBlock
import net.minecraft.world.level.block.FallingBlock
import net.minecraft.world.level.block.GameMasterBlock
import net.minecraft.world.level.block.SpongeBlock
import net.minecraft.world.level.block.TntBlock
import net.minecraft.world.level.block.piston.PistonBaseBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.material.PushReaction
import net.minecraft.world.phys.AABB
import net.neoforged.neoforge.common.CommonHooks
import net.neoforged.neoforge.common.Tags
import net.neoforged.neoforge.common.util.BlockSnapshot
import net.neoforged.neoforge.event.EventHooks
import work.nekow.axiombreaker.rift.RiftTerrain.Part
import work.nekow.axiombreaker.rift.RiftTerrain.Slice

/** A whole row is a permutation of block states and one empty space.
 * Never delete a source while waiting on a later tick or a client animation. */
internal object RiftMove {
    private val air = Blocks.AIR.defaultBlockState()
    private val faces = Direction.entries
    private const val FLAGS = Block.UPDATE_ALL or Block.UPDATE_SUPPRESS_DROPS

    // hasChunk only checks the ticket. Never wait on an unfinished chunk.
    fun ready(level: ServerLevel, pos: BlockPos): BlockState? {
        if (!level.isInWorldBounds(pos)) return null
        return level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4)?.getBlockState(pos)
    }

    private fun material(level: ServerLevel, pos: BlockPos, state: BlockState): Boolean {
        if (state.isAir || state.hasBlockEntity() || !state.fluidState.isEmpty || state.isSignalSource ||
            state.block is GameMasterBlock || state.block is PistonBaseBlock ||
            state.block is TntBlock || state.block is CarvedPumpkinBlock || state.block is SpongeBlock ||
            state.`is`(BlockTags.PORTALS) || state.`is`(BlockTags.WITHER_IMMUNE) ||
            state.pistonPushReaction == PushReaction.IMMOVEABLE ||
            state.getDestroySpeed(level, pos) < 0) return false
        return true
    }

    fun movable(level: ServerLevel, pos: BlockPos, state: BlockState): Boolean {
        if (!material(level, pos, state) || state.block is FallingBlock) return false
        if (state.`is`(BlockTags.LEAVES)) return true
        if (state.pistonPushReaction == PushReaction.POPPED) return false
        return state.isCollisionShapeFullBlock(level, pos) || state.`is`(BlockTags.SLABS) || state.`is`(BlockTags.STAIRS) ||
            state.`is`(BlockTags.FENCES) || state.`is`(BlockTags.WALLS) ||
            state.`is`(Tags.BlockItems.GLASS_PANES.block()) || state.`is`(BlockTags.BARS) ||
            state.`is`(BlockTags.CHAINS)
    }

    // Faults may remove terrain, never arbitrary movable masonry, storage
    // blocks or ores. Structures are eligible for translation instead.
    fun friable(level: ServerLevel, pos: BlockPos, state: BlockState) =
        material(level, pos, state) && (state.`is`(BlockTags.BASE_STONE_OVERWORLD) ||
            state.`is`(BlockTags.BASE_STONE_NETHER) || state.`is`(BlockTags.DIRT) ||
            state.`is`(BlockTags.SAND) || state.`is`(Blocks.GRAVEL) || state.`is`(Blocks.CLAY) ||
            state.`is`(Blocks.END_STONE) || state.`is`(BlockTags.TERRACOTTA) ||
            state.`is`(BlockTags.SNOW) || state.`is`(BlockTags.NYLIUM) || state.`is`(BlockTags.SOUL_SPEED_BLOCKS) ||
            state.`is`(Blocks.SANDSTONE) || state.`is`(Blocks.RED_SANDSTONE) || state.`is`(Blocks.CALCITE) ||
            state.`is`(Blocks.DRIPSTONE_BLOCK) || state.`is`(Blocks.DIRT_PATH) || state.`is`(Blocks.GRASS_BLOCK) ||
            (state.canBeReplaced() && state.getDestroySpeed(level, pos) == 0f))

    private fun allowed(level: ServerLevel, job: Slice, pos: BlockPos, staged: Boolean = false): Boolean {
        val player = job.caster
        if (!job.sight.valid(pos) || !level.mayInteract(player, pos) ||
            player.blockActionRestricted(level, pos, player.gameMode.gameModeForPlayer))
            return false
        // Keep sensitive supports in place and require the neighbour ring to
        // be loaded for both the source and the destination.
        for (face in faces) {
            val near = pos.relative(face)
            if (!level.isInsideBuildHeight(near)) continue
            val state = ready(level, near) ?: return false
            if (state.isAir) continue
            if (state.hasBlockEntity() || state.`is`(BlockTags.PORTALS) || state.block is TntBlock ||
                state.block is SpongeBlock ||
                (face == Direction.UP && (state.`is`(BlockTags.DOORS) || state.`is`(BlockTags.BEDS)))) return false
            // The proposed states must not break a protected attachment or
            // release a falling column when neighbour updates are enabled.
            if (staged && (!state.canSurvive(level, near) ||
                (face == Direction.UP && state.block is FallingBlock && FallingBlock.isFree(level.getBlockState(pos)))))
                return false
        }
        return true
    }

    private fun occupied(level: ServerLevel, pos: BlockPos, placing: Boolean = true): Boolean {
        val cell = AABB(pos)
        // Paintings may span several backing blocks. Their boxes sit just
        // outside the wall, including when this is the vacated end of a row.
        return level.getEntities(null, cell.inflate(.5)) {
            it is HangingEntity || (placing && !it.isSpectator && (it is LivingEntity || it.blocksBuilding) &&
                cell.intersects(it.boundingBox))
        }.isNotEmpty()
    }

    private class Change(val pos: BlockPos, val before: BlockState, val after: BlockState)

    /** Only a pre-planned fault can consume rock. A rejected move never
     * turns into a removal. Stop at the first changed or protected layer. */
    fun fracture(level: ServerLevel, job: Slice, part: Part, charge: (Int) -> Unit): Boolean {
        if (level.captureBlockSnapshots || level.restoringBlockSnapshots || !job.valid(level)) return false
        val player = job.caster
        val pos = part.pos
        val state = part.state
        if (ready(level, pos) !== state || !friable(level, pos, state) ||
            !allowed(level, job, pos) || occupied(level, pos, placing = false) ||
            !state.canEntityDestroy(level, pos, player) ||
            CommonHooks.fireBlockBreak(level, player.gameMode.gameModeForPlayer, player, pos, state).isCanceled ||
            !job.valid(level) || ready(level, pos) !== state || !allowed(level, job, pos)) return false
        return apply(level, job, listOf(Change(pos, state, air)), Direction.DOWN, charge) != 0
    }

    fun commit(level: ServerLevel, job: Slice, row: List<Part>, charge: (Int) -> Unit): Int {
        if (level.captureBlockSnapshots || level.restoringBlockSnapshots || !job.valid(level)) return 0
        val player = job.caster
        val step = job.plane.stepAt(row.first().pos)
        val target = row.first().pos.offset(step)
        val empty = ready(level, target) ?: return 0
        if (!empty.isAir || !allowed(level, job, target) || occupied(level, target)) return 0
        val changes = ArrayList<Change>()
        var pos = target
        var before = empty
        for (part in row) {
            if (ready(level, part.pos) !== part.state || !allowed(level, job, part.pos) ||
                !part.state.canEntityDestroy(level, part.pos, player)) return 0
            if (before !== part.state) {
                if (pos != target && occupied(level, pos)) return 0
                changes.add(Change(pos, before, part.state))
            }
            pos = part.pos
            before = part.state
        }
        if (occupied(level, pos, placing = false)) return 0
        changes.add(Change(pos, before, air))
        for (part in row) {
            if (!job.valid(level) || ready(level, part.pos) !== part.state ||
                CommonHooks.fireBlockBreak(level, player.gameMode.gameModeForPlayer, player, part.pos, part.state).isCanceled)
                return 0
        }
        if (!job.valid(level) || ready(level, target) !== empty || occupied(level, target) ||
            row.any { ready(level, it.pos) !== it.state } || changes.any { !allowed(level, job, it.pos) }) return 0

        val against = Direction.getApproximateNearest(step.x.toDouble(), step.y.toDouble(), step.z.toDouble())
        return apply(level, job, changes, against, charge)
    }

    private fun apply(level: ServerLevel, job: Slice, changes: List<Change>, against: Direction, charge: (Int) -> Unit): Int {
        val player = job.caster
        // NeoForge's place event reads the *current* block. Stage only the
        // changed cells without running placement, neighbour or loot callbacks.
        // Keep our snapshots private, independent of any outer item-use capture.
        val snapshots = ArrayList<BlockSnapshot>(changes.size)
        var applied = 0
        var accepted = false
        try {
            for (change in changes) {
                snapshots.add(BlockSnapshot.create(level.dimension(), level, change.pos, FLAGS))
                val chunk = level.chunkSource.getChunkNow(change.pos.x shr 4, change.pos.z shr 4) ?: return 0
                if (chunk.setBlockState(change.pos, change.after, Block.UPDATE_SKIP_ALL_SIDEEFFECTS) == null) return 0
                applied++
            }
            if (changes.any { !allowed(level, job, it.pos, staged = true) }) return 0
            // The last change is the vacated tail, never a placed block.
            for (i in 0 until changes.lastIndex) {
                if (!job.valid(level) || EventHooks.onBlockPlace(player, snapshots[i], against)) return 0
            }
            if (!job.valid(level) || changes.any { ready(level, it.pos) !== it.after ||
                    !allowed(level, job, it.pos, staged = true) || occupied(level, it.pos, !it.after.isAir) ||
                    (!it.after.isAir && !it.after.canSurvive(level, it.pos)) }) return 0
            accepted = true
        } finally {
            charge(if (accepted) applied else applied * 2)
            if (!accepted) {
                for (i in applied - 1 downTo 0) {
                    val change = changes[i]
                    if (ready(level, change.pos) === change.after) {
                        level.chunkSource.getChunkNow(change.pos.x shr 4, change.pos.z shr 4)
                            ?.setBlockState(change.pos, change.before, Block.UPDATE_SKIP_ALL_SIDEEFFECTS)
                    }
                }
            }
        }
        for ((i, change) in changes.withIndex()) {
            if (ready(level, change.pos) !== change.after) continue
            val chunk = level.chunkSource.getChunkNow(change.pos.x shr 4, change.pos.z shr 4) ?: continue
            if (!change.after.isAir) change.after.onPlace(level, change.pos, change.before, false)
            level.markAndNotifyBlock(change.pos, chunk, snapshots[i].state, change.after, FLAGS, Block.UPDATE_LIMIT)
        }
        return changes.size
    }
}
