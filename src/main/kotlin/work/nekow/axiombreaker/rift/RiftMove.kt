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
import net.minecraft.world.level.block.SnowyBlock
import net.minecraft.world.level.block.SpongeBlock
import net.minecraft.world.level.block.TntBlock
import net.minecraft.world.level.block.piston.PistonBaseBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BedPart
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.level.material.PushReaction
import net.minecraft.world.phys.AABB
import net.neoforged.neoforge.common.CommonHooks
import net.neoforged.neoforge.common.Tags
import net.neoforged.neoforge.common.util.BlockSnapshot
import net.neoforged.neoforge.event.EventHooks
import work.nekow.axiombreaker.rift.RiftTerrain.Part
import work.nekow.axiombreaker.rift.RiftTerrain.Slice

/** Commit a whole row and its attached layers in one transaction. */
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
        if (state.`is`(BlockTags.LEAVES) || state.`is`(Blocks.POWDER_SNOW)) return true
        if (state.pistonPushReaction == PushReaction.POPPED) return false
        return state.isCollisionShapeFullBlock(level, pos) || state.`is`(BlockTags.SLABS) || state.`is`(BlockTags.STAIRS) ||
            state.`is`(BlockTags.FENCES) || state.`is`(BlockTags.WALLS) ||
            state.`is`(Tags.BlockItems.GLASS_PANES.block()) || state.`is`(BlockTags.BARS) ||
            state.`is`(BlockTags.CHAINS)
    }

    fun loose(state: BlockState) = state.`is`(Blocks.SAND) || state.`is`(Blocks.RED_SAND) ||
        state.`is`(Blocks.GRAVEL)

    fun snowPack(state: BlockState) = state.`is`(Blocks.SNOW_BLOCK) || state.`is`(Blocks.POWDER_SNOW)

    // Only natural, non-interactive attachments. A door, torch or other
    // fixture must still be able to veto a change to its support.
    fun cover(state: BlockState) = !state.isAir && !state.hasBlockEntity() && state.fluidState.isEmpty &&
        (state.`is`(Blocks.SNOW) || state.`is`(Blocks.SHORT_GRASS) || state.`is`(Blocks.TALL_GRASS) ||
            state.`is`(Blocks.FERN) || state.`is`(Blocks.LARGE_FERN) || state.`is`(Blocks.DEAD_BUSH) ||
            state.`is`(Blocks.SHORT_DRY_GRASS) || state.`is`(Blocks.TALL_DRY_GRASS) ||
            state.`is`(Blocks.LEAF_LITTER) || state.`is`(Blocks.PINK_PETALS) ||
            state.`is`(Blocks.WILDFLOWERS) || state.`is`(BlockTags.SMALL_FLOWERS))

    // Translation is deliberately conservative. Destruction follows the
    // block's actual hardness, independent of its material or fluid state.
    fun breakable(level: ServerLevel, pos: BlockPos, state: BlockState) =
        !state.isAir && state.getDestroySpeed(level, pos) >= 0f

    private fun allowed(level: ServerLevel, job: Slice, pos: BlockPos, staged: Boolean = false, clearing: Boolean = false): Boolean {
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
            if (clearing || state.isAir) continue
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

    fun arrival(part: Part): BlockState =
        if (!part.carry && part.state.block is SnowyBlock && part.cover.firstOrNull()?.state?.`is`(BlockTags.SNOW) == true)
            part.state.setValue(SnowyBlock.SNOWY, false) else part.state

    private fun removable(level: ServerLevel, job: Slice, part: Part) =
        ready(level, part.pos) === part.state && allowed(level, job, part.pos) &&
            part.state.canEntityDestroy(level, part.pos, job.caster)

    private fun approve(level: ServerLevel, job: Slice, part: Part) = job.valid(level) &&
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

    /** Clear a slice only after all its break events have accepted it.
     * A single block goes through normal removal, including container
     * cleanup. Never put a block entity in the rollback or move buffers. */
    fun fracture(level: ServerLevel, job: Slice, part: Part, charge: (Int) -> Unit): Boolean {
        if (level.captureBlockSnapshots || level.restoringBlockSnapshots || !job.valid(level)) return false
        fun valid(p: Part) = ready(level, p.pos) === p.state &&
            (!p.state.hasBlockEntity() || level.getBlockEntity(p.pos) === p.entity) &&
            breakable(level, p.pos, p.state) &&
            allowed(level, job, p.pos, clearing = true) && p.state.canEntityDestroy(level, p.pos, job.caster)
        if (part.cover.isEmpty()) {
            // Adjacent breaks can split a double chest or change a flow
            // level. Recheck the live state against the original object.
            val state = ready(level, part.pos) ?: return false
            // A door or plant may already have lost both halves. An
            // open cell must not leave a column of rock below a cliff.
            if (job.cliff && state.isAir) return true
            if (state.block !== part.state.block) return false
            val live = if (state === part.state) part else Part(part.pos, state, part.entity)
            val other = partner(level, live)
            if (!valid(live) || other != null && !valid(other)) return false
            if (!approve(level, job, live) || other != null && !approve(level, job, other)) return false
            if (!job.valid(level) || !valid(live) || other != null && !valid(other)) return false
            charge(1)
            return level.setBlock(part.pos, air, FLAGS)
        }
        part.each { if (!valid(it)) return false }
        part.each { if (!approve(level, job, it)) return false }
        if (!job.valid(level)) return false
        part.each { if (!valid(it)) return false }
        // Moving snow separately would change the recorded SNOWY property.
        val changes = ArrayList<Change>(part.cost)
        part.each {
            if (it.state.hasBlockEntity()) return false
            changes.add(Change(it.pos, it.state, air))
        }
        return apply(level, job, changes, Direction.DOWN, charge) != 0
    }

    fun commit(level: ServerLevel, job: Slice, row: List<Part>, charge: (Int) -> Unit): Int {
        if (level.captureBlockSnapshots || level.restoringBlockSnapshots || !job.valid(level)) return 0
        val step = job.plane.stepAt(row.first().pos)
        val target = row.first().pos.offset(step)
        val empty = ready(level, target) ?: return 0
        if (!allowed(level, job, target) || occupied(level, target)) return 0
        if (row.first().waterAtTarget != null) {
            if (empty !== row.first().waterAtTarget || !empty.`is`(Blocks.WATER) ||
                !empty.canEntityDestroy(level, target, job.caster)) return 0
        } else if (!empty.isAir) return 0
        val changes = ArrayList<Change>()
        var pos = target
        var before = empty
        for (part in row) {
            if (!removable(level, job, part)) return 0
            val after = arrival(part)
            if (before !== after) {
                if (pos != target && occupied(level, pos)) return 0
                changes.add(Change(pos, before, after))
            }
            for (cap in part.cover) {
                if (!removable(level, job, cap) || occupied(level, cap.pos, placing = false)) return 0
                changes.add(Change(cap.pos, cap.state, air))
                if (part.carry) {
                    val to = cap.pos.offset(step)
                    val vacant = ready(level, to) ?: return 0
                    if (!vacant.isAir || !allowed(level, job, to) || occupied(level, to)) return 0
                    changes.add(Change(to, vacant, cap.state))
                }
            }
            pos = part.pos
            before = part.state
        }
        if (occupied(level, pos, placing = false)) return 0
        changes.add(Change(pos, before, air))
        if (!empty.isAir && !approve(level, job, Part(target, empty))) return 0
        for (part in row) part.each { if (!approve(level, job, it)) return 0 }
        if (!job.valid(level) || occupied(level, target) || row.any { ready(level, it.pos) !== it.state } ||
            changes.any { ready(level, it.pos) !== it.before || !allowed(level, job, it.pos) }) return 0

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
            for (i in changes.indices) {
                if (changes[i].after.isAir) continue
                if (!job.valid(level) || EventHooks.onBlockPlace(player, snapshots[i], against)) return 0
            }
            if (!job.valid(level) || changes.any { ready(level, it.pos) !== it.after ||
                    !allowed(level, job, it.pos, staged = true) || occupied(level, it.pos, !it.after.isAir) ||
                    (!it.after.isAir && !it.after.canSurvive(level, it.pos)) ||
                    (loose(it.after) && FallingBlock.isFree(level.getBlockState(it.pos.below()))) }) return 0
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
