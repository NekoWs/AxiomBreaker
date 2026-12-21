package work.nekow.axiombreaker.grasp

import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.state.level.LevelRenderState
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.resources.Identifier
import net.minecraft.util.context.ContextKey
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent
import java.util.BitSet
import kotlin.math.roundToInt

/** Heat belongs to newly exposed rock, not a radius around the crosshair.
 * The server may still be digging long after the initial flash has faded. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object GraspAfterheat {
    private val key = ContextKey<List<Draw>>(Identifier.fromNamespaceAndPath("axiombreaker", "grasp_heat"))
    private class Pending(val start: Long, val packet: GraspHeat, var delay: Int = 3)
    private val clearing = linkedMapOf<Long, GraspHeat>()
    private var firstCut = 0L
    private var lastCut = 0L
    private val pending = ArrayDeque<Pending>()
    private val hot = ArrayDeque<Patch>()
    private var world: ClientLevel? = null
    private class Patch(val start: Long, val box: AABB, val faces: List<Face>)
    private class Draw(val patch: Patch, val color: Int)
    private class Face(val dir: Direction, val plane: Int, val u: Int, val v: Int, val w: Int, val h: Int) {
        fun write(out: VertexConsumer, eye: Vec3, color: Int) {
            val axis = dir.axis
            if ((plane - eye.get(axis)) * dir.axisDirection.step <= 0.0) return
            fun vertex(i: Int, j: Int) {
                val x = if (axis == Direction.Axis.X) plane else u + i
                val y = if (axis == Direction.Axis.Y) plane else v + j
                val z = when (axis) {
                    Direction.Axis.X -> u + i
                    Direction.Axis.Y -> v + j
                    Direction.Axis.Z -> plane
                }
                out.addVertex((x - eye.x).toFloat(), (y - eye.y).toFloat(), (z - eye.z).toFloat())
                    .setUv(((u and 4095) + i).toFloat(), ((v and 4095) + j).toFloat()).setColor(color)
            }
            vertex(0, 0); vertex(w, 0); vertex(w, h)
            vertex(0, 0); vertex(w, h); vertex(0, h)
        }
    }

    fun receive(packet: GraspHeat) {
        val level = Minecraft.getInstance().level ?: return
        if (world !== level) reset(level)
        // Adjacent excavation slices temporarily expose one another. Merge
        // their exact removal masks before building the glowing wall.
        if (clearing.isEmpty()) firstCut = level.gameTime
        lastCut = level.gameTime
        val section = clearing.getOrPut(packet.section) { GraspHeat(packet.section, BitSet(4096)) }
        section.removed.or(packet.removed)
    }

    private fun reset(level: ClientLevel?) {
        clearing.clear()
        pending.clear()
        hot.clear()
        world = level
    }

    private fun bake(level: ClientLevel, work: Pending) {
        val packet = work.packet
        val base = SectionPos.of(packet.section).origin()
        if (!level.isLoaded(base)) return
        val planes = BitSet(6 * 4096)
        val late = BitSet()
        val p = BlockPos.MutableBlockPos()
        var bit = packet.removed.nextSetBit(0)
        while (bit >= 0) {
            val x = bit and 15
            val z = (bit shr 4) and 15
            val y = bit shr 8
            val index = bit
            bit = packet.removed.nextSetBit(index + 1)
            p.set(base.x + x, base.y + y, base.z + z)
            if (!level.getBlockState(p).isAir) {
                late.set(index)
                continue
            }
            for (dir in Direction.entries) {
                val nx = x + dir.stepX
                val ny = y + dir.stepY
                val nz = z + dir.stepZ
                val internal = (nx or ny or nz) in 0..15
                if (internal && packet.removed[(ny shl 8) or (nz shl 4) or nx]) continue
                p.set(base.x + nx, base.y + ny, base.z + nz)
                if ((!internal && !level.isLoaded(p)) || !level.getBlockState(p).isSolidRender) continue
                val local = when (dir.axis) {
                    Direction.Axis.X -> x * 256 + y * 16 + z
                    Direction.Axis.Y -> y * 256 + z * 16 + x
                    Direction.Axis.Z -> z * 256 + y * 16 + x
                }
                planes.set(dir.ordinal * 4096 + local)
            }
        }
        // Merge adjoining faces into rectangles once per excavation batch.
        val faces = ArrayList<Face>()
        var n = planes.nextSetBit(0)
        while (n >= 0) {
            val dir = Direction.entries[n shr 12]
            val axis = dir.axis
            val plane = base.get(axis) + ((n shr 8) and 15) + if (dir.axisDirection.step > 0) 1 else 0
            val u = n and 15
            val v = (n shr 4) and 15
            val w = minOf(16 - u, planes.nextClearBit(n) - n)
            var h = 0
            while (v + h < 16 && planes.nextClearBit(n + h * 16) >= n + h * 16 + w) {
                planes.clear(n + h * 16, n + h * 16 + w)
                h++
            }
            faces += Face(dir, plane, u + if (axis == Direction.Axis.X) base.z else base.x,
                v + if (axis == Direction.Axis.Y) base.z else base.y, w, h)
            n = planes.nextSetBit(n + w)
        }
        if (faces.isNotEmpty()) hot.addLast(Patch(work.start, AABB.encapsulatingFullBlocks(base, base.offset(15,15,15)), faces))
        // A slow server may still be preparing its vanilla block deltas.
        // Retry only unresolved cells, never duplicate a face already drawn.
        if (!late.isEmpty && work.delay < 20)
            pending.addLast(Pending(work.start, GraspHeat(packet.section, late), minOf(20, work.delay * 2)))
    }

    @JvmStatic @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        val level = Minecraft.getInstance().level
        if (world !== level) reset(level)
        if (level == null) return
        val now = level.gameTime
        while (hot.isNotEmpty() && now - hot.first().start >= 186) hot.removeFirst()
        // Allow the last vanilla section deltas to arrive. Bound the wait
        // even if a slow excavation keeps producing new slices.
        if (clearing.isNotEmpty() && (now - lastCut >= 3 || now - firstCut >= 10)) {
            for (packet in clearing.values) pending.addLast(Pending(firstCut, packet))
            clearing.clear()
        }
        if (pending.isEmpty()) return
        // Keep the first large crater's mesh build out of a single frame.
        // Each slice is already a complete 16³ section, so there are no
        // partial rectangles to carry between client ticks.
        val deadline = System.nanoTime() + 5_000_000L
        repeat(pending.size) {
            val work = pending.removeFirst()
            if (now - work.start < work.delay) pending.addLast(work) else bake(level, work)
            if (System.nanoTime() >= deadline) return
        }
    }

    @JvmStatic @SubscribeEvent
    fun extract(event: ExtractLevelRenderStateEvent) {
        event.renderState.setRenderData(key, null)
        if (hot.isEmpty() || event.level !== world) return
        val strength = Minecraft.getInstance().options.screenEffectScale().get()
        if (strength < .005) return
        val visible = ArrayList<Draw>()
        for (patch in hot) {
            if (!event.frustum.isVisible(patch.box)) continue
            val age = (event.level.gameTime - patch.start).toInt().coerceIn(0, 186)
            val color = ((255 * strength).roundToInt() shl 24) or (24 shl 16) or age
            visible += Draw(patch, color)
        }
        if (visible.isNotEmpty()) event.renderState.setRenderData(key, visible)
    }

    fun active(state: LevelRenderState) = !state.getRenderData(key).isNullOrEmpty()
    fun write(state: LevelRenderState, out: VertexConsumer) {
        val eye = state.cameraRenderState.pos
        for (draw in state.getRenderData(key) ?: return)
            for (face in draw.patch.faces) face.write(out, eye, draw.color)
    }
}
