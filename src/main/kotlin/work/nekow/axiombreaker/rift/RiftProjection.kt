package work.nekow.axiombreaker.rift

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.ViewArea
import net.minecraft.client.renderer.chunk.ChunkSectionLayer
import net.minecraft.client.renderer.chunk.CompiledSectionMesh
import net.minecraft.client.renderer.chunk.RenderRegionCache
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.util.Util
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.PalettedContainer
import net.minecraft.world.level.levelgen.Heightmap
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.EventPriority
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.ClientHooks
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent
import net.neoforged.neoforge.client.event.RenderFrameEvent

/** One render-only image of the whole cut. ClientLevel, block picking and
 * collision always follow the server. Only vanilla's private mesh inputs
 * see this image while the server is validating the individual blocks. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object RiftProjection {
    private const val OPEN: Byte = 1
    private val air = Blocks.AIR.defaultBlockState()
    private class Cell(val pos: BlockPos, val before: BlockState)
    /** A dense mask is pure local data. It can be built a column at a time
     * during aim, without holding chunks or hiding anything in the world. */
    class LiftMask {
        class Slice {
            val volume = arrayOfNulls<BlockState>(4096)
            val changes = ByteArray(4096)
            var touched = 0
        }
        val sections = Long2ObjectOpenHashMap<Slice>()

        fun add(pos: BlockPos, state: BlockState) {
            if (state.isAir) return
            val node = SectionPos.asLong(pos)
            val section = sections.get(node) ?: Slice().also { sections.put(node, it) }
            val index = SectionPos.sectionRelativePos(pos).toInt()
            section.volume[index] = state
            section.changes[index] = OPEN
            // One bit per neighbouring section, including the centre.
            if (section.touched == 0x7ffffff) return
            val x = pos.x and 15
            val y = pos.y and 15
            val z = pos.z and 15
            if (x in 1..14 && y in 1..14 && z in 1..14) {
                section.touched = section.touched or (1 shl 13)
            } else {
                for (a in (if (x == 0) 0 else 1)..(if (x == 15) 2 else 1))
                    for (b in (if (y == 0) 0 else 1)..(if (y == 15) 2 else 1))
                        for (c in (if (z == 0) 0 else 1)..(if (z == 15) 2 else 1))
                            section.touched = section.touched or (1 shl (a * 9 + b * 3 + c))
            }
        }
    }

    private class Patch(val chunk: LevelChunk, slice: LiftMask.Slice? = null) {
        val cells = ArrayList<Cell>()
        val volume = slice?.volume
        val changes = slice?.changes ?: ByteArray(4096)
        fun add(cell: Cell) {
            cells.add(cell)
            changes[SectionPos.sectionRelativePos(cell.pos).toInt()] = OPEN
        }
    }
    private class Cut(val id: Long, val level: ClientLevel, val until: Long = level.gameTime + RiftTerrain.LIFETIME + 40L) {
        val sections = Long2ObjectOpenHashMap<Patch>()
        val touched = LongOpenHashSet()
        val exposed = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MAX_VALUE) }

        fun change(pos: BlockPos): Byte =
            sections.get(SectionPos.asLong(pos))?.changes?.get(SectionPos.sectionRelativePos(pos).toInt()) ?: 0

        // The light engine still sees the old mountain. Find the skyline of
        // newly exposed columns without writing to the world's heightmaps.
        fun sunlight() {
            if (!level.dimensionType().hasSkyLight()) return
            val cursor = BlockPos.MutableBlockPos()
            if (id < 0) {
                // Query each occupied x/z column once even for a deep cut.
                val checked = LongOpenHashSet()
                for (patch in sections.values) {
                    val chunk = patch.chunk
                    if (!checked.add(chunk.pos.pack())) continue
                    val x0 = chunk.pos.x shl 4
                    val z0 = chunk.pos.z shl 4
                    for (x in x0 until x0 + 16) for (z in z0 until z0 + 16) {
                        var y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z)
                        cursor.set(x, y, z)
                        if (change(cursor) != OPEN) continue
                        val local = SectionPos.sectionRelativePos(cursor).toInt() and 0xff0
                        y--
                        while (y >= level.minY) {
                            val floor = y and -16
                            // High islands expose long columns of empty sky.
                            // Skip each empty section in one read and only
                            // look up the mask once per non-empty section.
                            val section = chunk.getSection(chunk.getSectionIndex(y))
                            if (section.hasOnlyAir()) {
                                y = floor - 1
                                continue
                            }
                            val slice = sections.get(SectionPos.asLong(x shr 4, y shr 4, z shr 4))
                            while (y >= floor && (slice?.changes?.get(local or (y and 15)) == OPEN ||
                                section.getBlockState(x and 15, y and 15, z and 15).isAir)) y--
                            if (y >= floor) break
                        }
                        exposed.put(BlockPos.asLong(x, 0, z), y)
                    }
                }
                return
            }
            for (patch in sections.values) for (cell in patch.cells) {
                val p = cell.pos
                if (patch.chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, p.x, p.z) != p.y) continue
                var y = p.y - 1
                while (y >= level.minY) {
                    cursor.set(p.x, y, p.z)
                    if (change(cursor) != OPEN && !patch.chunk.getBlockState(cursor).isAir) break
                    y--
                }
                exposed.put(column(p), y)
            }
        }
    }

    // All snapshot building takes place on the client thread. Once
    // published the section maps are immutable, including across rebuilds.
    @Volatile private var cuts = emptyList<Cut>()
    private var world: ClientLevel? = null
    private var view: ViewArea? = null
    private val dirty = LongOpenHashSet()
    private val asynchronous = LongOpenHashSet()
    private val waiting = LongOpenHashSet()
    private val appended = ArrayList<RenderSection>()
    private class Rebuild(val section: RenderSection, val started: Long, val synchronous: Boolean) {
        private val old = section.getSectionMesh()
        var refresh = false
        var forced = false
        // A completely empty section uses the same singleton before and
        // after upload. Its timeout must not stall the rest of the island.
        fun occupiesSlot() = !synchronous && !(section.getSectionMesh() === CompiledSectionMesh.EMPTY &&
            (old === CompiledSectionMesh.EMPTY || old === CompiledSectionMesh.UNCOMPILED))
        fun expired(now: Long) = !synchronous && now - started > 750_000_000L
        fun due(now: Long) = synchronous && now - started >= (RiftClient.IMPACT_MS - 30) * 1_000_000L
        fun uploaded(): Boolean {
            val mesh = section.getSectionMesh()
            if (mesh === CompiledSectionMesh.EMPTY)
                return old !== CompiledSectionMesh.EMPTY && old !== CompiledSectionMesh.UNCOMPILED
            return mesh.compileTaskStartTime >= started
        }
    }
    private val pending = Long2ObjectOpenHashMap<Rebuild>()
    @Volatile private var settling = emptyMap<Long, LongOpenHashSet>()

    private fun column(pos: BlockPos) = BlockPos.asLong(pos.x, 0, pos.z)

    fun sky(level: ClientLevel, pos: BlockPos, vanilla: Int): Int {
        val active = cuts
        if (active.isEmpty()) return vanilla
        for (i in active.indices.reversed()) {
            val cut = active[i]
            if (level !== cut.level || cut.exposed.isEmpty() || cut.change(pos) != OPEN) continue
            if (pos.y > cut.exposed.get(column(pos))) return 15
            // Trace through newly opened space only. Take one vanilla
            // light sample where the ray rejoins the unchanged world.
            var light = vanilla
            val probe = BlockPos.MutableBlockPos()
            val sky = level.lightEngine.getLayerListener(LightLayer.SKY)
            for (dir in Direction.Plane.HORIZONTAL) {
                probe.set(pos)
                for (d in 1 until 15 - light) {
                    probe.move(dir)
                    when (cut.change(probe)) {
                        OPEN -> if (probe.y > cut.exposed.get(column(probe))) {
                            light = 15 - d
                            break
                        }
                        else -> {
                            light = maxOf(light, sky.getLightValue(probe) - d)
                            break
                        }
                    }
                }
            }
            return light
        }
        return vanilla
    }

    fun show(level: ClientLevel, plan: RiftPreview, lifetime: Long = RiftTerrain.LIFETIME + 40L) {
        val cut = Cut(plan.id, level, level.gameTime + lifetime)
        var previous = Long.MIN_VALUE
        var patch: Patch? = null
        for (packed in plan.air) {
            val pos = BlockPos.of(packed)
            val node = SectionPos.asLong(pos)
            if (node != previous) {
                previous = node
                patch = cut.sections.get(node)
                if (patch == null && level.isLoaded(pos)) {
                    patch = Patch(level.getChunkAt(pos))
                    cut.sections.put(node, patch)
                }
            }
            val section = patch ?: continue
            val before = section.chunk.getBlockState(pos)
            if (before.isAir) continue
            section.add(Cell(pos, before))
            SectionPos.aroundAndAtBlockPos(pos) { cut.touched.add(it) }
        }
        cut.sections.values.removeIf { it.cells.isEmpty() }
        publish(cut)
    }

    // The moving shell and the hole must come from the same checked image.
    // Reacquire live chunks and skylines only when the player actually casts.
    fun showLift(level: ClientLevel, id: Long, lifetime: Long, positions: List<BlockPos>,
                 states: Array<BlockState>, prepared: LiftMask?) {
        val cut = Cut(id, level, level.gameTime + lifetime)
        val mask = prepared ?: LiftMask().apply {
            for (i in positions.indices) add(positions[i], states[i])
        }
        for (entry in mask.sections.long2ObjectEntrySet()) {
            val node = entry.longKey
            val chunk = level.chunkSource.getChunkNow(SectionPos.x(node), SectionPos.z(node)) ?: continue
            cut.sections.put(node, Patch(chunk, entry.value))
            var bits = entry.value.touched
            while (bits != 0) {
                val i = Integer.numberOfTrailingZeros(bits)
                bits = bits and (bits - 1)
                cut.touched.add(SectionPos.asLong(SectionPos.x(node) + i / 9 - 1,
                    SectionPos.y(node) + i / 3 % 3 - 1, SectionPos.z(node) + i % 3 - 1))
            }
        }
        publish(cut)
    }

    private fun publish(cut: Cut) {
        if (world !== cut.level) reset()
        world = cut.level
        if (!cut.sections.isEmpty()) {
            cut.sunlight()
            dirty.addAll(cut.touched)
            cuts = cuts + cut
        }
    }

    /** SectionCopy creates a detached palette on the extraction thread. */
    fun paint(chunk: LevelChunk, index: Int, original: PalettedContainer<BlockState>?): PalettedContainer<BlockState>? {
        val active = cuts
        if (active.isEmpty() || index !in chunk.sections.indices) return original
        val key = SectionPos.asLong(chunk.pos.x, chunk.getSectionYFromSectionIndex(index), chunk.pos.z)
        var palette = original
        for (cut in active) {
            val patch = cut.sections.get(key) ?: continue
            if (patch.chunk !== chunk) continue
            val originalSection = chunk.getSection(index)
            val copy = palette ?: originalSection.states.copy()
            val volume = patch.volume
            if (volume != null) for (i in volume.indices) {
                val before = volume[i] ?: continue
                val x = i shr 8
                val y = i and 15
                val z = (i shr 4) and 15
                if (originalSection.getBlockState(x, y, z) === before)
                    copy.getAndSetUnchecked(x, y, z, air)
            } else for (cell in patch.cells) {
                val x = cell.pos.x and 15
                val y = cell.pos.y and 15
                val z = cell.pos.z and 15
                if (originalSection.getBlockState(x, y, z) === cell.before)
                    copy.getAndSetUnchecked(x, y, z, air)
            }
            palette = copy
        }
        return palette
    }

    fun projected(node: Long) = cuts.any { it.sections.containsKey(node) } ||
        settling.values.any { it.contains(node) }

    /** Recompile the real destination while the detached models cover it.
     * An empty sky section must not fade in slowly under a moving island. */
    fun settle(id: Long, positions: LongArray) {
        if (positions.isEmpty()) return
        val nodes = LongOpenHashSet()
        for (pos in positions) nodes.add(SectionPos.blockToSection(pos))
        settling = settling + (id to nodes)
        dirty.addAll(nodes)
        if (id < 0) asynchronous.addAll(nodes)
    }

    fun uploaded(id: Long) = settling.get(id)?.none { dirty.contains(it) || pending.containsKey(it) } != false

    fun settled(id: Long) {
        val nodes = settling[id] ?: return
        settling = settling - id
        nodes.forEach { node: Long -> if (!projected(node)) waiting.remove(node) }
    }

    fun reject(id: Long, positions: LongArray) {
        val cut = cuts.firstOrNull { it.id == id } ?: return
        val rejected = LongOpenHashSet(positions)
        val keys = LongOpenHashSet()
        val revised = Cut(id, cut.level, cut.until)
        revised.touched.addAll(cut.touched)
        revised.exposed.putAll(cut.exposed)
        var relight = false
        for (pos in positions) {
            keys.add(SectionPos.blockToSection(pos))
            if (revised.exposed.remove(column(BlockPos.of(pos))) != Int.MAX_VALUE) relight = true
        }
        revised.sections.putAll(cut.sections)
        val iter = keys.iterator()
        while (iter.hasNext()) {
            val key = iter.nextLong()
            val old = cut.sections.get(key) ?: continue
            val patch = Patch(old.chunk)
            for (cell in old.cells) {
                if (rejected.contains(cell.pos.asLong()))
                    SectionPos.aroundAndAtBlockPos(cell.pos) { dirty.add(it) }
                else patch.add(cell)
            }
            if (patch.cells.isEmpty()) revised.sections.remove(key)
            else revised.sections.put(key, patch)
        }
        cuts = cuts.map { if (it === cut) revised else it }
        if (relight) cut.touched.forEach { key: Long -> refresh(key) }
    }

    fun finish(id: Long) {
        val cut = cuts.firstOrNull { it.id == id } ?: return
        cuts = cuts - cut
        if (cut.level !== Minecraft.getInstance().level) return
        if (id < 0) {
            asynchronous.addAll(cut.touched)
            dirty.addAll(cut.touched)
        }
        // Let vanilla relight the finished terrain. Only cancellations or
        // changed blocks require an immediate geometry correction.
        cut.touched.forEach { key: Long ->
            if (!projected(key)) waiting.remove(key)
            refresh(key)
        }
        if (id < 0) return
        for (patch in cut.sections.values) {
            for (cell in patch.cells) {
                if (!cut.level.getBlockState(cell.pos).isAir)
                    SectionPos.aroundAndAtBlockPos(cell.pos) { dirty.add(it) }
            }
        }
    }

    private fun reset() {
        world = null
        view = null
        cuts = emptyList()
        dirty.clear()
        asynchronous.clear()
        waiting.clear()
        appended.clear()
        pending.clear()
        settling = emptyMap()
    }

    private fun refresh(key: Long) {
        Minecraft.getInstance().levelExtractor.setSectionDirty(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key))
    }

    private fun upload(dispatcher: SectionRenderDispatcher, forced: Boolean) {
        dispatcher.lock()
        try {
            // A buffer resize stops a vanilla upload after one layer.
            // Include cutout and translucent geometry on the final pass.
            for (layer in ChunkSectionLayer.entries) {
                dispatcher.uploadTerrainBuffersToGpu()
                if (!forced || pending.values.none { it.forced && !it.uploaded() }) break
            }
        } finally { dispatcher.unlock() }
    }

    @JvmStatic @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        val level = Minecraft.getInstance().level
        if (world != null && world !== level) return reset()
        if (level == null) return
        for (cut in cuts) if (level.gameTime >= cut.until) finish(cut.id)
        if (cuts.isEmpty() && pending.isEmpty() && dirty.isEmpty()) view = null
    }

    @JvmStatic @SubscribeEvent(priority = EventPriority.HIGHEST)
    fun extract(event: ExtractLevelRenderStateEvent) {
        if (cuts.isEmpty() && dirty.isEmpty() && pending.isEmpty()) return
        if (world !== event.level) return reset()
        val renderer = Minecraft.getInstance().levelRenderer
        val area = renderer.viewArea() ?: return
        if (area !== view) {
            // A distance change or resource reload can replace a section
            // without changing its coordinates. Drop the old GPU handles.
            view = area
            pending.keys.forEach { key: Long -> refresh(key) }
            pending.clear()
            waiting.clear()
            for (cut in cuts) dirty.addAll(cut.touched)
        }
        val present = visibleNodes(event, area)
        if (dirty.isEmpty() && pending.isEmpty()) return

        // Don't let normal updates cancel the first mesh. Replay suppressed
        // edits once it reaches the GPU, including edits unrelated to the spell.
        event.renderState.sectionUpdateRenderStates.removeIf {
            val key = it.sectionNode()
            val task = pending.get(key)
            if (task != null) task.refresh = true
            task != null || dirty.contains(key)
        }
        val cache = RenderRegionCache()
        val now = Util.getNanos()
        if (!pending.isEmpty()) complete(event, cache, now)
        // Creating regions and copying their palettes happens here on the
        // extraction thread, even when the subsequent compile is asynchronous.
        // Bound that work and the number of outstanding lift recompiles.
        val started = Util.getNanos()
        var liftBudget = 6
        var liftPending = pending.values.count { it.occupiesSlot() }
        val iter = dirty.iterator()
        while (iter.hasNext()) {
            val key = iter.nextLong()
            val async = asynchronous.contains(key) || cuts.any { it.id < 0 && it.touched.contains(key) } ||
                settling.any { it.key < 0 && it.value.contains(key) }
            if (async && pending.get(key)?.synchronous != true &&
                (liftPending >= 18 || liftBudget <= 0 || liftBudget < 6 && Util.getNanos() - started > 2_000_000L)) continue
            val section = area.getRenderSectionAt(SectionPos.of(key).origin())
            if (section == null || section.sectionNode != key || !present.contains(key)) {
                refresh(key)
                if (projected(key)) waiting.add(key)
                iter.remove()
                asynchronous.remove(key)
                continue
            }
            if (async) {
                liftBudget--
                liftPending++
            }
            val extra = ClientHooks.gatherAdditionalRenderers(section.renderOrigin, event.level)
            val region = cache.createRegion(event.level, key)
            if (section.getSectionMesh() !== CompiledSectionMesh.EMPTY || projected(key)) {
                pending.put(key, Rebuild(section, now, !async))
            }
            section.compileAsync(region, extra)
            iter.remove()
            asynchronous.remove(key)
        }
    }

    private fun visibleNodes(event: ExtractLevelRenderStateEvent, area: ViewArea): LongOpenHashSet {
        val visible = Minecraft.getInstance().levelRenderer.visibleSections()
        val present = LongOpenHashSet(visible.size)
        for (section in visible) present.add(section.sectionNode)
        // Newly opened sections can change occlusion before the server's
        // updates arrive. Include projected sections for this draw.
        for (cut in cuts) {
            for (entry in cut.sections.long2ObjectEntrySet()) {
                val key = entry.longKey
                if (present.contains(key)) continue
                val patch = entry.value
                val origin = patch.cells.firstOrNull()?.pos ?: SectionPos.of(key).origin()
                if (event.level.getChunkAt(origin) !== patch.chunk) continue
                val section = area.getRenderSectionAt(origin) ?: continue
                if (section.sectionNode != key || !event.frustum.isVisible(section.boundingBox)) continue
                present.add(key)
                appended.add(section)
                visible.add(section)
            }
        }
        val unseen = waiting.iterator()
        while (unseen.hasNext()) {
            val key = unseen.nextLong()
            if (present.contains(key)) {
                dirty.add(key)
                unseen.remove()
            } else if (!projected(key)) unseen.remove()
        }
        return present
    }

    private fun complete(event: ExtractLevelRenderStateEvent, cache: RenderRegionCache, now: Long) {
        // Workers may have finished between two frames. Collect their
        // buffers before deciding whether the render thread must step in.
        val dispatcher = Minecraft.getInstance().levelRenderer.sectionRenderDispatcher()
        if (dispatcher != null && pending.values.any { it.due(now) && !it.uploaded() })
            upload(dispatcher, false)
        var flush = false
        val tasks = pending.long2ObjectEntrySet().iterator()
        while (tasks.hasNext()) {
            val entry = tasks.next()
            val key = entry.longKey
            val task = entry.value
            if (task.section.sectionNode != key || dirty.contains(key)) {
                tasks.remove()
                continue
            }
            if (!task.uploaded()) {
                // An empty mesh may stay EMPTY forever. Release the normal
                // terrain update path if a worker was cancelled or coalesced.
                if (task.expired(now)) {
                    refresh(key)
                    tasks.remove()
                    continue
                }
                // Reserve the last part of the 146 ms beat for meshes that
                // couldn't finish on the worker pool.
                if (!task.due(now)) continue
                if (!task.forced) {
                    val extra = ClientHooks.gatherAdditionalRenderers(task.section.renderOrigin, event.level)
                    task.section.compileSync(cache.createRegion(event.level, key), extra)
                    task.forced = true
                }
                flush = true
                continue
            }
            if (task.refresh) refresh(key)
            tasks.remove()
        }
        if (flush && dispatcher != null) {
            upload(dispatcher, true)
            pending.long2ObjectEntrySet().removeIf {
                val task = it.value
                val done = task.forced && (task.uploaded() || task.section.getSectionMesh() === CompiledSectionMesh.EMPTY)
                if (done && task.refresh) refresh(it.longKey)
                done
            }
        }
    }

    @JvmStatic @SubscribeEvent
    fun endFrame(event: RenderFrameEvent.Post) {
        if (appended.isEmpty()) return
        val visible = Minecraft.getInstance().levelRenderer.visibleSections()
        for (i in appended.indices.reversed()) {
            if (visible.lastOrNull() === appended[i]) visible.removeAt(visible.lastIndex)
        }
        appended.clear()
    }
}
