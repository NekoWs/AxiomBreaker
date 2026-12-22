package work.nekow.axiombreaker.grasp

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.core.UUIDUtil
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.FallingBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import java.util.Optional
import java.util.UUID
import java.util.WeakHashMap
import java.util.function.Supplier

/** The spatial index references only real terrain. A paused charge carries
 * its own energy and appearance, never a copy to restore into the world. */
internal class GraspMark(
    val anchor: BlockPos, val lift: Int, val total: Int, val cells: MutableMap<BlockPos, BlockState>,
    val radius: Int = 4, val edge: Int = radius * 2 + 1
) {
    var charge: GraspCharge? = null
    val empty get() = cells.isEmpty() && (charge?.spent ?: 0) == 0
    val clearance = (anchor.y + 1 - (cells.keys.minOfOrNull { it.y } ?: anchor.y)).coerceAtLeast(1)
    fun prune(level: ServerLevel, removed: (BlockPos) -> Unit = {}): Boolean {
        var updated = false
        val pruned = cells.entries.removeIf { entry ->
            val pos = entry.key
            val chunk = level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) ?: return@removeIf false
            val state = chunk.getBlockState(pos)
            if (state === entry.value) return@removeIf false
            // Neighbour updates can change a wet stair or a kelp tip during
            // publication, before this mark is attached to the dimension.
            if (Grasp.sameMatter(entry.value, state)) {
                entry.setValue(state)
                updated = true
                false
            } else {
                removed(pos)
                true
            }
        }
        return pruned || updated
    }

    companion object {
        private data class Cell(val pos: BlockPos, val state: BlockState)
        private val cell = RecordCodecBuilder.create<Cell> { b ->
            b.group(BlockPos.CODEC.fieldOf("pos").forGetter(Cell::pos),
                BlockState.CODEC.fieldOf("state").forGetter(Cell::state)).apply(b, ::Cell)
        }
        private val legacy: Codec<GraspMark> = RecordCodecBuilder.create { b ->
            b.group(BlockPos.CODEC.fieldOf("anchor").forGetter(GraspMark::anchor),
                Codec.intRange(1, Grasp.RISE).fieldOf("lift").forGetter(GraspMark::lift),
                Codec.intRange(1, Grasp.CAPACITY).fieldOf("total").forGetter(GraspMark::total),
                cell.listOf(1, Grasp.CAPACITY).fieldOf("blocks").forGetter { mark ->
                    mark.cells.map { Cell(it.key, it.value) }
                }).apply(b) { anchor, lift, total, blocks ->
                    val cells = LinkedHashMap<BlockPos, BlockState>()
                    for (block in blocks) if (Grasp.inside(anchor, block.pos) && !block.state.isAir &&
                        !block.state.hasBlockEntity()) cells[block.pos] = block.state
                    GraspMark(anchor, lift, total, cells)
                }
        }

        // Encode block states once per palette, not hundreds of thousands
        // of times in the data file. Indices are relative to the placed anchor.
        private class Volume(val palette: List<BlockState>, val offsets: IntArray)
        private val volume = RecordCodecBuilder.create<Volume> { b ->
            b.group(BlockState.CODEC.listOf(0, Grasp.CAPACITY).fieldOf("palette").forGetter(Volume::palette),
                Codec.INT_STREAM.fieldOf("offsets").forGetter { v -> java.util.Arrays.stream(v.offsets) }
            ).apply(b) { palette, stream -> Volume(palette, stream.limit(2L * Grasp.CAPACITY + 1).toArray()) }
        }

        private fun pack(mark: GraspMark): Volume {
            val ids = linkedMapOf<BlockState, Int>()
            val offsets = IntArray(mark.cells.size * 2)
            var i = 0
            for ((pos, state) in mark.cells) {
                offsets[i++] = Grasp.index(mark.anchor, pos)
                offsets[i++] = ids.getOrPut(state) { ids.size }
            }
            return Volume(ids.keys.toList(), offsets)
        }

        private val compact = RecordCodecBuilder.create<GraspMark> { b ->
            b.group(BlockPos.CODEC.fieldOf("anchor").forGetter(GraspMark::anchor),
                Codec.intRange(1, Grasp.RISE).fieldOf("lift").forGetter(GraspMark::lift),
                Codec.intRange(1, Grasp.CAPACITY).fieldOf("total").forGetter(GraspMark::total),
                Codec.intRange(1, Grasp.RADIUS).fieldOf("radius").forGetter(GraspMark::radius),
                Codec.intRange(0, Grasp.DEPTH).optionalFieldOf("edge", 0).forGetter(GraspMark::edge),
                volume.fieldOf("volume").forGetter(::pack),
                GraspCharge.codec.optionalFieldOf("charge").forGetter { Optional.ofNullable(it.charge) }
            ).apply(b) { anchor, lift, total, radius, edge, v, saved ->
                val cells = linkedMapOf<BlockPos, BlockState>()
                for (i in 0 until minOf(v.offsets.size - 1, total * 2) step 2) {
                    val index = v.offsets[i]
                    if (index !in 0 until Grasp.CAPACITY) continue
                    val state = v.palette.getOrNull(v.offsets[i + 1]) ?: continue
                    val pos = Grasp.position(anchor, index)
                    if (!state.isAir && !state.hasBlockEntity() && kotlin.math.abs(pos.x - anchor.x) <= radius &&
                        kotlin.math.abs(pos.z - anchor.z) <= radius) cells[pos] = state
                }
                val side = if (edge == radius * 2 && cells.keys.all {
                        it.x < anchor.x + radius && it.z < anchor.z + radius }) edge else radius * 2 + 1
                GraspMark(anchor, lift, total, cells, radius, side).apply {
                    charge = saved.orElse(null)?.takeIf { it.spent <= it.target && it.target <= total &&
                        cells.size + it.spent <= total && it.shards.all { s -> Grasp.inside(anchor, s.pos) } }
                }
            }
        }
        val codec: Codec<GraspMark> = Codec.withAlternative(compact, legacy)
    }
}

internal class GraspData(private val marks: MutableMap<UUID, GraspMark> = linkedMapOf()) : SavedData() {
    private val index = Long2ObjectOpenHashMap<UUID>()
    private val changed = mutableSetOf<UUID>()

    init {
        for ((owner, mark) in marks) for (pos in mark.cells.keys) index.put(pos.asLong(), owner)
    }

    operator fun get(owner: UUID) = marks[owner]
    val owners get() = marks.keys

    operator fun set(owner: UUID, mark: GraspMark?) {
        if (mark != null && marks[owner] === mark && !mark.empty) {
            setDirty()
            return
        }
        marks[owner]?.cells?.keys?.forEach { index.remove(it.asLong()) }
        if (mark == null || mark.empty) marks.remove(owner) else marks[owner] = mark
        mark?.cells?.keys?.forEach { index.put(it.asLong(), owner) }
        changed.remove(owner)
        setDirty()
    }

    fun marked(pos: BlockPos): Boolean {
        val owner = index.get(pos.asLong()) ?: return false
        return marks[owner]?.cells?.containsKey(pos) == true
    }

    private fun markedLava(pos: BlockPos): Boolean {
        val owner = index.get(pos.asLong()) ?: return false
        return marks[owner]?.cells?.get(pos)?.block === Blocks.LAVA
    }

    fun takeChanges(): Set<UUID> = changed.toSet().also { changed.clear() }

    fun prune(level: ServerLevel, owner: UUID): Boolean {
        val mark = marks[owner] ?: return false
        if (!mark.prune(level) { index.remove(it.asLong()) }) return false
        if (mark.empty) marks.remove(owner)
        setDirty()
        return true
    }

    fun dismiss(level: ServerLevel, owner: UUID) {
        val mark = marks[owner] ?: return
        this[owner] = null
        for ((pos, state) in mark.cells) {
            if (state.block !is FallingBlock && !Grasp.hasLiftableFluid(state)) continue
            if (!level.isLoaded(pos) || level.getBlockState(pos) !== state) continue
            if (state.block is FallingBlock) level.scheduleTick(pos, state.block, 2)
            if (Grasp.hasLiftableFluid(state)) {
                // A lava contact reaction may have been deferred by the field.
                if (state.block === Blocks.LAVA) state.onPlace(level, pos, state, false)
                if (level.getBlockState(pos) !== state) continue
                val type = state.fluidState.type
                level.scheduleTick(pos, type, type.getTickDelay(level))
            }
        }
    }

    private fun changed(pos: BlockPos, old: BlockState, state: BlockState) {
        val owner = index.get(pos.asLong()) ?: return
        val mark = marks[owner] ?: return
        val saved = mark.cells[pos] ?: return
        // Updating a leaf's distance or a stair's shape is not a new block.
        // Breaking and placing even an identical block severs the binding.
        val waterLeftBehind = Grasp.hasWater(old) && state === old.fluidState.createLegacyBlock()
        if (Grasp.sameMatter(old, saved) && (Grasp.sameMatter(state, old) || waterLeftBehind)) {
            mark.cells[pos] = state
        } else {
            mark.cells.remove(pos)
            index.remove(pos.asLong())
            if (mark.empty) marks.remove(owner)
            changed.add(owner)
        }
        setDirty()
    }

    companion object {
        private val codec = Codec.unboundedMap(UUIDUtil.STRING_CODEC, GraspMark.codec)
            .xmap({ saved -> GraspData(saved.filterValues { !it.empty }.toMutableMap()) }, { it.marks })
        private val type = SavedDataType(Identifier.fromNamespaceAndPath("axiombreaker", "grasp"),
            Supplier { GraspData() }, codec)
        // The hot block-change hook must never ask storage to load a file.
        private val attached = WeakHashMap<ServerLevel, GraspData>()
        private val publishing = WeakHashMap<ServerLevel, Map<BlockPos, BlockState>>()
        // Reattach before the first falling-block or fluid tick after a restart.
        // Merely visiting a dimension must not create a new saved data file.
        fun attach(level: ServerLevel) {
            level.dataStorage.get(type)?.let { attached[level] = it }
        }
        fun existing(level: ServerLevel) = attached[level]
        fun get(level: ServerLevel): GraspData = attached.getOrPut(level) { level.dataStorage.computeIfAbsent(type) }
        fun onChange(level: ServerLevel, pos: BlockPos, old: BlockState, state: BlockState) {
            if (old === state || level.restoringBlockSnapshots) return
            if (!state.isAir) GraspExcavation.changed(level, pos)
            attached[level]?.changed(pos, old, state)
        }
        fun bound(level: ServerLevel, pos: BlockPos) = attached[level]?.marked(pos) == true

        // Final publication runs vanilla onPlace and neighbour notifications
        // before the lift returns its mark. Protect only the accepted destination
        // during this interval, so snapshots and rollback keep their normal behavior.
        fun publishLift(level: ServerLevel, dest: Map<BlockPos, BlockState>, publish: () -> Unit) {
            if (dest.isEmpty()) {
                publish()
                return
            }
            val previous = publishing.put(level, dest)
            try {
                publish()
            } finally {
                if (previous == null) publishing.remove(level) else publishing[level] = previous
            }
        }

        fun suspendedLava(level: ServerLevel, pos: BlockPos) =
            attached[level]?.markedLava(pos) == true || publishing[level]?.get(pos)?.block === Blocks.LAVA

        fun clear() {
            attached.clear()
            publishing.clear()
        }
    }
}
