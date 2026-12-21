package work.nekow.axiombreaker.rift

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.resources.Identifier
import net.minecraft.util.context.ContextKey
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.PalettedContainer
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.rift.RiftSlide.Part
import kotlin.math.*

/** Server updates settle immediately. Only the render mesh is displaced, so
 * breaking a moving block, reconnecting and saving always see the real world. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object RiftMotion {
    private const val SETTLE = 15
    private const val HANDOFF = 5
    private val key = ContextKey<List<Draw>>(Identifier.fromNamespaceAndPath("axiombreaker", "sliding_rock"))
    private val slides = mutableMapOf<Long, Slide>()
    private val finished = LinkedHashSet<Long>()
    private class Draw(val offset: Vec3, val shell: RiftShell)
    private class Mask(val level: ClientLevel, val sections: Long2ObjectOpenHashMap<MutableList<Part>>)

    @Volatile private var mask: Mask? = null

    private class Slide(val level: ClientLevel, packet: RiftSlide) {
        val origin = packet.origin
        val start = level.gameTime
        val normal = packet.normal
        val shift = packet.step
        val step = Vec3.atLowerCornerOf(packet.step)
        val blocks = Long2ObjectOpenHashMap<Part>()
        private var shell: RiftShell? = null
        private var dirty = true
        private var relight = Long.MAX_VALUE
        var last = start
        var masking = true

        fun offset(age: Double): Vec3 {
            val p = ((age - 1.8) / (SETTLE - 1.8)).coerceIn(.0, 1.0)
            val lift = 1.16 * sin(PI * p).coerceAtLeast(.0).pow(.78)
            return step.scale(ease(p) - 1).add(normal.scale(lift))
        }

        fun invalidate() {
            dirty = true
            relight = level.gameTime + 3
        }

        fun mesh(): RiftShell {
            if (level.gameTime >= relight) {
                shell = null
                relight = Long.MAX_VALUE
            }
            if (dirty || shell == null) {
                shell = RiftShell(level, origin, blocks, shell)
                dirty = false
            }
            return checkNotNull(shell)
        }
    }

    fun receive(packet: RiftSlide) {
        val level = Minecraft.getInstance().level ?: return
        if (slides.isNotEmpty() && slides.values.first().level !== level) reset()
        if (packet.id in finished) return
        val slide = slides.getOrPut(packet.id) {
            RiftClient.rumble(packet)
            Slide(level, packet)
        }
        if (!slide.masking) return
        // A second cut can move stone that the previous cut has not yet
        // finished displaying. Hand those blocks to the new motion once.
        var rebuild = false
        for (old in slides.values) {
            if (old === slide) continue
            var changed = false
            for (part in packet.parts) {
                if (old.blocks.remove(part.pos.asLong()) != null) changed = true
            }
            if (changed) {
                old.invalidate()
                rebuild = true
            }
        }
        val added = ArrayList<Part>()
        for (part in packet.parts) {
            val pos = part.pos.offset(packet.step)
            if (!level.isLoaded(pos)) continue
            val target = Part(pos, part.state)
            slide.blocks.put(pos.asLong(), target)
            added.add(target)
            // Chunk deltas can trail the animation packet. Cover both
            // versions until the client has the new state.
            added.add(part)
        }
        slide.last = level.gameTime
        slide.invalidate()
        refresh(level, if (rebuild) null else added)
    }

    // Publish an immutable snapshot to the section-copy hook. Mesh compilation
    // runs on workers and must never refer back to live animation state.
    private fun refresh(level: ClientLevel, added: List<Part>? = null) {
        val previous = mask?.sections
        val sections = if (added != null && previous != null) previous.clone()
            else Long2ObjectOpenHashMap<MutableList<Part>>()
        val dirty = LongOpenHashSet()
        val copied = LongOpenHashSet()
        fun hide(part: Part) {
            val key = SectionPos.asLong(part.pos)
            if (added != null && copied.add(key))
                sections.put(key, ArrayList(previous?.get(key) ?: emptyList()))
            sections.getOrPut(key) { ArrayList() }.add(part)
            SectionPos.aroundAndAtBlockPos(part.pos) { dirty.add(it) }
        }
        if (added != null) {
            // Copy only the affected section lists. Older snapshots may
            // still be in use by chunk-building workers.
            for (part in added) hide(part)
        } else {
            if (previous != null) for (parts in previous.values) for (part in parts)
                SectionPos.aroundAndAtBlockPos(part.pos) { dirty.add(it) }
            for (slide in slides.values) {
                if (!slide.masking) continue
                for (part in slide.blocks.values) {
                    hide(part)
                    hide(Part(part.pos.subtract(slide.shift), part.state))
                }
            }
        }
        mask = if (sections.isEmpty()) null else Mask(level, sections)
        val extractor = Minecraft.getInstance().levelExtractor
        val iterator = dirty.iterator()
        while (iterator.hasNext()) {
            val key = iterator.nextLong()
            extractor.setSectionDirty(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key))
        }
    }

    fun mask(chunk: LevelChunk, index: Int, palette: PalettedContainer<BlockState>) {
        val current = mask ?: return
        if (current.level !== chunk.level) return
        val section = SectionPos.asLong(chunk.pos.x, chunk.getSectionYFromSectionIndex(index), chunk.pos.z)
        val cells = current.sections.get(section) ?: return
        for (part in cells) {
            val x = part.pos.x and 15
            val y = part.pos.y and 15
            val z = part.pos.z and 15
            if (palette.get(x, y, z) === part.state)
                palette.getAndSetUnchecked(x, y, z, Blocks.AIR.defaultBlockState())
        }
    }

    private fun reset() {
        slides.clear()
        finished.clear()
        mask = null
    }

    @JvmStatic @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        val level = Minecraft.getInstance().level
        if (level == null) return reset()
        if (slides.isEmpty()) return
        if (slides.values.first().level !== level) return reset()
        var changed = false
        slides.entries.removeIf { (id, slide) ->
            val age = level.gameTime - slide.start
            if (level.gameTime - slide.last >= 3 &&
                slide.blocks.values.removeIf { level.getBlockState(it.pos) !== it.state }) {
                slide.invalidate()
                changed = true
            }
            if (slide.masking && age >= SETTLE) {
                slide.masking = false
                changed = true
            }
            val done = age >= SETTLE + HANDOFF
            if (done) {
                finished.add(id)
                if (finished.size > 64) finished.remove(finished.first())
            }
            done
        }
        if (changed) refresh(level)
    }

    @JvmStatic @SubscribeEvent
    fun extract(event: ExtractLevelRenderStateEvent) {
        val state = event.renderState
        state.setRenderData(key, null)
        if (slides.isEmpty()) return
        val draws = ArrayList<Draw>()
        val partial = event.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (slide in slides.values) {
            if (slide.level !== event.level) continue
            val age = (event.level.gameTime - slide.start).toDouble() + partial
            val delta = slide.offset(age)
            val center = Vec3.atLowerCornerOf(slide.origin).add(delta)
            if (slide.blocks.isEmpty() || !event.frustum.isVisible(AABB.ofSize(center, 156.0, 156.0, 156.0))) continue
            draws.add(Draw(center.subtract(state.cameraRenderState.pos), slide.mesh()))
        }
        state.setRenderData(key, draws)
    }

    @JvmStatic @SubscribeEvent
    fun submit(event: SubmitCustomGeometryEvent) {
        val draws = event.levelRenderState.getRenderData(key) ?: return
        for (draw in draws) draw.shell.submit(event, draw.offset)
    }
}
