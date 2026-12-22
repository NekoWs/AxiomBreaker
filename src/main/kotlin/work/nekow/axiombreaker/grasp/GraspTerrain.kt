package work.nekow.axiombreaker.grasp

import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.serialization.Codec
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.flag.FeatureFlagSet
import net.minecraft.world.level.GameType
import net.minecraft.world.level.LevelReader
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.RenderShape
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.gamerules.GameRule
import net.minecraft.world.level.gamerules.GameRuleCategory
import net.minecraft.world.level.gamerules.GameRuleType
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.common.CommonHooks
import net.neoforged.neoforge.common.util.BlockSnapshot
import net.neoforged.neoforge.event.EventHooks
import net.neoforged.neoforge.registries.DeferredRegister
import work.nekow.axiombreaker.rift.RiftSight
import java.util.function.Supplier
import kotlin.math.roundToInt

internal object GraspTerrain {
    private val rules = DeferredRegister.create(Registries.GAME_RULE, "axiombreaker")
    val enabled = rules.register("grasp_break_blocks", Supplier {
        GameRule(GameRuleCategory.PLAYER, GameRuleType.BOOL, BoolArgumentType.bool(),
            { visitor, rule -> visitor.visitBoolean(rule) }, Codec.BOOL, { if (it) 1 else 0 }, false, FeatureFlagSet.of())
    })
    private val air = Blocks.AIR.defaultBlockState()
    private const val QUIET = Block.UPDATE_KNOWN_SHAPE or Block.UPDATE_SUPPRESS_DROPS or
        Block.UPDATE_SKIP_ON_PLACE or Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS
    private const val PUBLISH = Block.UPDATE_ALL or Block.UPDATE_SUPPRESS_DROPS

    fun register(bus: IEventBus) = rules.register(bus)

    fun permitted(player: ServerPlayer, level: ServerLevel) = player.level() === level && !level.isDebug &&
        player.isAlive && !player.isRemoved && !player.isSpectator && player.mayBuild() &&
        player.gameMode.gameModeForPlayer != GameType.ADVENTURE && level.gameRules.get(enabled.get())

    private fun allowed(level: ServerLevel, player: ServerPlayer, sight: RiftSight, pos: BlockPos): Boolean {
        if (!level.isInWorldBounds(pos) || !level.worldBorder.isWithinBounds(pos) || !sight.valid(pos) ||
            !level.mayInteract(player, pos) || player.blockActionRestricted(level, pos, player.gameMode.gameModeForPlayer))
            return false
        // The column itself was checked above. Only chunk seams can touch
        // another unloaded column, including while an excavation is running.
        if ((pos.x and 15) == 0 && !level.isLoaded(pos.west()) ||
            (pos.x and 15) == 15 && !level.isLoaded(pos.east()) ||
            (pos.z and 15) == 0 && !level.isLoaded(pos.north()) ||
            (pos.z and 15) == 15 && !level.isLoaded(pos.south())) return false
        return true
    }

    /** Both falling sand and flowing liquids can edit neighbouring terrain.
     * Recheck the entire set after callbacks, before waking any. */
    fun canWake(player: ServerPlayer, sight: RiftSight, suspended: Map<BlockPos, BlockState>): Boolean {
        if (suspended.isEmpty()) return true
        val level = player.level()
        fun valid() = permitted(player, level) && player.isShiftKeyDown &&
            !level.captureBlockSnapshots && !level.restoringBlockSnapshots
        fun unchanged(pos: BlockPos, expected: BlockState) = allowed(level, player, sight, pos) &&
            level.getBlockState(pos) === expected && movable(player, pos, expected)
        for ((pos, state) in suspended) {
            if (!valid() || !unchanged(pos, state) ||
                CommonHooks.fireBlockBreak(level, player.gameMode.gameModeForPlayer, player, pos, state).isCanceled)
                return false
        }
        return valid() && suspended.all { (pos, state) -> unchanged(pos, state) }
    }

    // Only the selected volume carries liquids. Blasts retain the original
    // dry-terrain filter so a coastal impact cannot drain an entire lake.
    fun excavatable(player: ServerPlayer, pos: BlockPos, state: BlockState) =
        state.fluidState.isEmpty && movable(player, pos, state)

    private fun movable(player: ServerPlayer, pos: BlockPos, state: BlockState): Boolean {
        val level = player.level()
        val liquid = Grasp.hasLiftableFluid(state)
        return !state.isAir && !state.hasBlockEntity() && (state.fluidState.isEmpty || liquid) &&
            (state.renderShape == RenderShape.MODEL || liquid) && state.getDestroySpeed(level, pos) >= 0f &&
            state.canEntityDestroy(level, pos, player)
    }

    fun select(player: ServerPlayer, sight: RiftSight, data: GraspData, radius: Int): Pair<GraspMark, Double>? {
        val hit = Grasp.ray(player, Grasp.RANGE, fluid = true)
        if (hit.type != HitResult.Type.BLOCK) return null
        val anchor = hit.blockPos.immutable()
        val level = player.level()
        val cells = linkedMapOf<BlockPos, BlockState>()
        val edge = Grasp.edge(radius)
        val span = -radius until edge - radius
        // Fit trees and hills by raising the entire cut plane. They do not
        // get extra layers appended to the bottom of an already full cube.
        var cap = 0
        for (x in span) for (z in span) {
            val column = anchor.offset(x, 0, z)
            if (!sight.valid(column)) return null
            val chunk = sight.chunk(column.x, column.z) ?: return null
            for (y in minOf(Grasp.ABOVE, edge - 1) downTo cap + 1) {
                val pos = column.above(y)
                if (level.isInsideBuildHeight(pos) && !chunk.getBlockState(pos).isAir) {
                    cap = y
                    break
                }
            }
        }
        var limit = Grasp.RISE
        for (x in span) for (z in span) {
            val column = anchor.offset(x, 0, z)
            if (!sight.valid(column)) return null
            val chunk = sight.chunk(column.x, column.z) ?: return null
            var top: BlockPos? = null
            for (y in cap + 1 - edge..cap) {
                val pos = column.above(y)
                if (!level.isInsideBuildHeight(pos)) continue
                val state = chunk.getBlockState(pos)
                // Bedrock at the bottom of a flat world is never part of the cut.
                if (state.isAir || state.getDestroySpeed(level, pos) < 0f ||
                    state.block is LiquidBlock && !Grasp.hasLiftableFluid(state)) continue
                if (!movable(player, pos, state) || data.marked(pos) || !level.worldBorder.isWithinBounds(pos)) return null
                cells[pos] = state
                top = pos
            }
            if (top == null) continue
            val above = BlockPos.MutableBlockPos()
            for (i in 1..limit) {
                above.set(top.x, top.y + i, top.z)
                if (!level.isInsideBuildHeight(above) || !chunk.getBlockState(above).isAir) {
                    limit = i - 1
                    break
                }
            }
        }
        if (anchor !in cells || limit < 1 || !whole(cells)) return null
        return GraspMark(anchor, limit, cells.size, cells, radius, edge) to Grasp.lever(player, hit.location)
    }

    private fun occupied(level: ServerLevel, anchor: BlockPos, placed: Map<BlockPos, BlockState>): Boolean {
        val box = AABB.encapsulatingFullBlocks(anchor.offset(-Grasp.RADIUS, 1 - Grasp.DEPTH, -Grasp.RADIUS),
            anchor.offset(Grasp.RADIUS, Grasp.ABOVE, Grasp.RADIUS))
        return level.getEntities(null, box) { it is LivingEntity && it.isAlive && !it.isSpectator }.any { entity ->
            val body = entity.boundingBox.deflate(.001)
            BlockPos.betweenClosed(body).any { pos ->
                val state = placed[pos] ?: return@any false
                !state.getCollisionShape(level, pos).isEmpty
            }
        }
    }

    /** Resolve overlapping positions once, from the immutable pre-lift image.
     * No move ever takes its input from a previously written destination. */
    fun lift(grip: GraspGrip): GraspMark? {
        val src = grip.mark
        val dy = grip.height().roundToInt()
        if (dy < 1) return null
        val anchor = src.anchor.above(dy)
        for ((pos, expected) in src.cells) {
            val actual = grip.level.getBlockState(pos)
            // A tree can recompute leaf distances throughout a long hold.
            // Translate the latest state and recheck its permissions below.
            if (!Grasp.sameMatter(actual, expected)) return null
            if (actual !== expected) src.cells[pos] = actual
        }
        val live = src.cells
        val dst = live.mapKeysTo(linkedMapOf()) { it.key.above(dy) }
        if (occupied(grip.level, anchor, dst)) return null
        val data = GraspData.get(grip.level)
        if (src.cells.keys.any(data::marked) || dst.keys.any(data::marked)) return null
        if (!commit(grip, live, dst)) return null
        return GraspMark(anchor, dy, src.total, dst, src.radius, src.edge).apply { prune(grip.level) }
    }

    fun consume(grip: GraspGrip, count: Int): Int {
        if (count <= 0 || count > grip.order.size) return 0
        val cells = linkedMapOf<BlockPos, BlockState>()
        for (i in 0 until count) {
            val pos = grip.order[i]
            val expected = grip.mark.cells[pos] ?: continue
            if (!grip.sight.valid(pos)) return 0
            val state = grip.level.getBlockState(pos)
            if (Grasp.sameMatter(state, expected)) cells[pos] = state
        }
        if (cells.isEmpty() || !commit(grip, cells, emptyMap(), beforeWrite = {
                GraspData.existing(grip.level)?.get(grip.player.uuid) === grip.mark &&
                    cells.keys.all(grip.mark.cells::containsKey)
            })) return 0
        // The publication hook normally detached these already. Prune any
        // remaining stale references without scanning other players' marks.
        GraspData.get(grip.level).prune(grip.level, grip.player.uuid)
        return cells.size
    }

    fun crater(grip: GraspGrip, center: Vec3, r: Double, original: (BlockPos) -> Boolean, valid: () -> Boolean) {
        val level = grip.level
        val data = GraspData.get(level)
        val cells = linkedMapOf<BlockPos, BlockState>()
        for (p in BlockPos.betweenClosed(AABB(center, center).inflate(r))) {
            if (!GraspExcavation.contains(p.x + .5 - center.x, p.y + .5 - center.y, p.z + .5 - center.z, r) ||
                !original(p) || !level.isInWorldBounds(p) || !grip.sight.valid(p)) continue
            val state = level.getBlockState(p)
            if (excavatable(grip.player, p, state) && !data.marked(p)) cells[p.immutable()] = state
        }
        excavate(grip, center, r, cells, original, valid)
    }

    fun excavate(grip: GraspGrip, center: Vec3, r: Double, cells: LinkedHashMap<BlockPos, BlockState>,
                 original: (BlockPos) -> Boolean = { true },
                 valid: () -> Boolean): Boolean {
        if (cells.isEmpty() || !valid()) return false
        val level = grip.level
        val data = GraspData.get(level)
        // A sphere can cut through one half of a plant or end immediately
        // below a flower. Include dependants in the same permission pass.
        // Never use neighbour updates as a shortcut around break events.
        val excavated = object : LevelReader by level {
            override fun getBlockState(pos: BlockPos) = if (pos in cells) air else level.getBlockState(pos)
            override fun getFluidState(pos: BlockPos) = getBlockState(pos).fluidState
            override fun isEmptyBlock(pos: BlockPos) = pos in cells || level.isEmptyBlock(pos)
        }
        val pending = ArrayDeque(cells.keys)
        while (pending.isNotEmpty()) {
            val pos = pending.removeFirst()
            val mate = Grasp.mate(pos, cells.getValue(pos))
            for (face in Direction.entries) {
                val near = pos.relative(face)
                if (near in cells || !level.isInsideBuildHeight(near) || !level.isLoaded(near)) continue
                val state = level.getBlockState(near)
                // Ordinary full cubes have no neighbour-dependent survival
                // predicate. Skip their repeated virtual-world shape probes.
                if (near != mate && state.block.javaClass == Block::class.java) continue
                if (state.isAir || near != mate && (!state.canSurvive(level, near) ||
                        state.canSurvive(excavated, near))) continue
                if (near.distToCenterSqr(center) > (r + 2) * (r + 2) || !grip.sight.valid(near) ||
                    !original(near) || data.marked(near) || !excavatable(grip.player, near, state)) return false
                cells[near] = state
                pending.addLast(near)
            }
        }
        val committed = commit(grip, cells, emptyMap(), valid) {
            // A break hook may have just rebuilt a block with exactly the
            // same state. Recheck provenance after the last hook ran.
            cells.keys.all { original(it) && !data.marked(it) }
        }
        if (committed) GraspHeat.publish(level, cells.keys)
        return committed
    }

    private fun whole(cells: Map<BlockPos, BlockState>) = cells.all { (pos, state) ->
        val mate = Grasp.mate(pos, state)
        mate == null || cells[mate]?.block === state.block && Grasp.mate(mate, cells.getValue(mate)) == pos
    }

    private class Edit(val pos: BlockPos, val before: BlockState, val after: BlockState) {
        var notify = false
        // Interior liquid is held by the field. Its onPlace tick still runs
        // through the normal scheduler, and unbinding wakes it explicitly.
        val simple = after.isAir || after.block is LiquidBlock ||
            after.isSolidRender && after.block.javaClass == Block::class.java
        var slot = 0
    }

    /** Small dense volumes get a sentinel on every face. Keep the sparse
     * fallback for unusually separated edits and small excavation slices. */
    private class EditIndex(private val edits: List<Edit>) {
        private val x0 = edits.minOf { it.pos.x } - 1
        private val y0 = edits.minOf { it.pos.y } - 1
        private val z0 = edits.minOf { it.pos.z } - 1
        private val sx = edits.maxOf { it.pos.x } - x0 + 2
        private val sy = edits.maxOf { it.pos.y } - y0 + 2
        private val sz = edits.maxOf { it.pos.z } - z0 + 2
        private val volume = sx.toLong() * sy * sz
        private val dense = if (volume <= 2_000_000 && volume <= edits.size.toLong() * 5)
            arrayOfNulls<Edit>(volume.toInt()) else null
        private val sparse = if (dense == null) Long2ObjectOpenHashMap<Edit>(edits.size) else null
        private val stride = sx * sz
        private val offsets = Direction.entries.map { it.stepX + it.stepY * stride + it.stepZ * sx }.toIntArray()

        init {
            for (edit in edits) {
                if (dense != null) {
                    edit.slot = slot(edit.pos)
                    dense[edit.slot] = edit
                } else sparse!!.put(edit.pos.asLong(), edit)
            }
        }

        private fun slot(pos: BlockPos) = (pos.x - x0) + (pos.z - z0) * sx + (pos.y - y0) * stride
        fun neighbor(edit: Edit, direction: Direction): Edit? =
            if (dense != null) dense[edit.slot + offsets[direction.ordinal]]
            else sparse!!.get(BlockPos.offset(edit.pos.asLong(), direction))
        fun get(pos: BlockPos): Edit? =
            if (dense != null) {
                if (pos.x - x0 in 0 until sx && pos.y - y0 in 0 until sy && pos.z - z0 in 0 until sz)
                    dense[slot(pos)] else null
            } else sparse!!.get(pos.asLong())
    }

    /** Used for an uninterrupted validation pass only. Event callbacks
     * are outside this cache and are followed by a fresh complete pass. */
    private class Validation(val level: ServerLevel, val player: ServerPlayer, val sight: RiftSight) {
        private val chunks = Long2ObjectOpenHashMap<LevelChunk>()
        private val seams = it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap()
        private fun loaded(x: Int, y: Int, z: Int): Boolean {
            val pos = BlockPos(x, y, z)
            if (!level.isInValidBounds(pos)) return false
            val key = ChunkPos.pack(x shr 4, z shr 4)
            if (!seams.containsKey(key)) seams.put(key, level.isLoaded(pos))
            return seams.get(key)
        }
        fun chunk(pos: BlockPos): LevelChunk? {
            if (!level.isInWorldBounds(pos) || !level.worldBorder.isWithinBounds(pos) ||
                !level.mayInteract(player, pos) || player.blockActionRestricted(level, pos, player.gameMode.gameModeForPlayer))
                return null
            val key = ChunkPos.pack(pos.x shr 4, pos.z shr 4)
            val chunk = chunks.get(key) ?: run {
                if (!sight.valid(pos)) return null
                sight.chunk(pos.x, pos.z)?.also { chunks.put(key, it) } ?: return null
            }
            val x = pos.x
            val z = pos.z
            if ((x and 15) == 0 && !loaded(x - 1, pos.y, z) ||
                (x and 15) == 15 && !loaded(x + 1, pos.y, z) ||
                (z and 15) == 0 && !loaded(x, pos.y, z - 1) ||
                (z and 15) == 15 && !loaded(x, pos.y, z + 1)) return null
            return chunk
        }
    }

    private fun commit(grip: GraspGrip, source: Map<BlockPos, BlockState>, dest: Map<BlockPos, BlockState>,
                       valid: () -> Boolean = grip::valid, beforeWrite: () -> Boolean = { true }): Boolean {
        val level = grip.level
        val player = grip.player
        if (!valid() || !whole(source) || level.captureBlockSnapshots || level.restoringBlockSnapshots ||
            level.capturedBlockSnapshots.isNotEmpty()) return false
        val capacity = source.size + dest.size
        val edits = ArrayList<Edit>(capacity)
        fun plan(pos: BlockPos, old: BlockState, state: BlockState) {
            edits.add(Edit(pos, old, state))
        }
        val initial = Validation(level, player, grip.sight)
        for ((pos, state) in source) plan(pos, state, dest[pos] ?: air)
        for ((pos, state) in dest) {
            if (pos !in source) {
                val old = initial.chunk(pos)?.getBlockState(pos) ?: return false
                if (!old.isAir) return false
                plan(pos, old, state)
            }
        }
        fun matches(placed: Boolean): Boolean {
            if (!valid()) return false
            val validation = Validation(level, player, grip.sight)
            return edits.all { edit ->
                validation.chunk(edit.pos)?.getBlockState(edit.pos) === (if (placed) edit.after else edit.before)
            }
        }
        if (!matches(false)) return false
        for ((pos, state) in source) {
            if (!valid() || !grip.sight.valid(pos) || level.getBlockState(pos) !== state ||
                !movable(player, pos, state) ||
                CommonHooks.fireBlockBreak(level, player.gameMode.gameModeForPlayer, player, pos, state).isCanceled)
                return false
        }
        if (!matches(false) || !beforeWrite() || level.captureBlockSnapshots || level.restoringBlockSnapshots ||
            level.capturedBlockSnapshots.isNotEmpty()) return false

        // A flower, torch or half-door across the boundary must not be broken
        // indirectly by the first neighbour update, bypassing its protection.
        val index = EditIndex(edits)
        val neighbors = mutableMapOf<BlockPos, BlockState>()
        for (edit in edits) for (face in Direction.entries) {
            val other = index.neighbor(edit, face)
            if (other != null) {
                if (!other.simple) edit.notify = true
                continue
            }
            edit.notify = true
            val near = edit.pos.relative(face)
            if (near in neighbors || !level.isInsideBuildHeight(near)) continue
            val old = level.getBlockState(near)
            if (!old.isAir && old.canSurvive(level, near)) neighbors[near] = old
        }
        val placements = dest.keys.map { BlockSnapshot.create(level.dimension(), level, it, PUBLISH) }
        val changes = ArrayList<BlockSnapshot>(edits.size)
        var accepted = false
        try {
            // Capture only our own writes. Both kinds of placement event must
            // see the complete translated terrain, even inside the overlap.
            level.captureBlockSnapshots = true
            try {
                for (edit in edits) {
                    if (edit.before !== edit.after && !level.setBlock(edit.pos, edit.after, QUIET)) return false
                }
            } finally {
                level.captureBlockSnapshots = false
                changes.addAll(level.capturedBlockSnapshots)
                level.capturedBlockSnapshots.clear()
            }
            if (neighbors.any { (pos, state) -> !state.canSurvive(level, pos) } ||
                dest.any { (pos, state) -> !state.canSurvive(level, pos) }) return false
            if (placements.size > 1 && EventHooks.onMultiBlockPlace(player, placements, Direction.UP)) return false
            for (snapshot in placements) {
                if (!valid() || EventHooks.onBlockPlace(player, snapshot, Direction.UP)) return false
            }
            if (!matches(true)) return false
            accepted = true
        } finally {
            if (!accepted) {
                level.restoringBlockSnapshots = true
                try {
                    for (snap in changes.asReversed()) {
                        // A callback may have installed a different block. Do
                        // not overwrite that external change during rollback.
                        if (level.getBlockState(snap.pos) === index.get(snap.pos)?.after)
                            snap.restore(QUIET or Block.UPDATE_CLIENTS)
                    }
                } finally {
                    level.restoringBlockSnapshots = false
                }
            }
        }
        GraspData.publishLift(level, dest) {
            for (snap in changes) {
                val pos = snap.pos
                val edit = index.get(pos) ?: continue
                val state = edit.after
                if (level.getBlockState(pos) !== state) continue
                state.onPlace(level, pos, snap.state, false)
                val flags = if (edit.notify) PUBLISH else Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE or Block.UPDATE_SUPPRESS_DROPS
                level.markAndNotifyBlock(pos, level.getChunkAt(pos), snap.state, state, flags, Block.UPDATE_LIMIT)
            }
        }
        return true
    }
}
