package work.nekow.axiombreaker.grasp

import com.mojang.math.Axis
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.chunk.ChunkSectionLayer
import net.minecraft.core.BlockPos
import net.minecraft.resources.Identifier
import net.minecraft.util.context.ContextKey
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import kotlin.math.*
import kotlin.random.Random

/** Visible pieces of the material follow independently tilted spiral paths
 * into the white core. Geometry comes from the actual selected block states. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object GraspOrbit {
    private val key = ContextKey<List<Frame>>(Identifier.fromNamespaceAndPath("axiombreaker", "grasp_orbit"))

    private class Piece(val pos: BlockPos, val state: BlockState, val begin: Int,
                        val radial: Vec3, val tangent: Vec3, val distance: Double,
                        val phase: Double, val spin: Float, val route: Double) {
        var mesh: List<LiftRenderer.Mesh>? = null
    }
    private class Orbit(val level: ClientLevel, val focus: Vec3, val target: Int,
                        val pieces: List<Piece>, val elapsed: () -> Double)
    private class Sample(val center: Vec3, val size: Double, val turn: Float, val age: Double)
    private class Frame(val pose: Sample, val phase: Double, val mesh: List<LiftRenderer.Mesh>)
    private val orbits = linkedMapOf<Long, Orbit>()

    fun show(id: Long, level: ClientLevel, order: List<BlockPos>, states: Array<BlockState>,
             focus: Vec3, target: Int, elapsed: () -> Double) {
        val count = minOf(target, order.size, states.size)
        if (count <= 0) return
        val random = Random(id xor focus.x.toBits())
        val samples = minOf(512, count)
        // Find the first tick on which each sampled block belongs to the
        // actual consumed prefix. Stratification covers every converted layer.
        val pieces = ArrayList<Piece>(samples)
        for (i in 0 until samples) {
            val first = i.toLong() * count / samples
            val last = (i + 1L) * count / samples
            val index = (first + random.nextLong((last - first).coerceAtLeast(1))).toInt()
            val pos = order[index]
            val state = states[index]
            if (state.isAir) continue
            val offset = Vec3.atCenterOf(pos).subtract(focus)
            val radial = if (offset.lengthSqr() > .01) offset.normalize() else Vec3(0.0, 1.0, 0.0)
            val axis = Vec3(random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0))
            val cross = radial.cross(axis)
            val tangent = if (cross.lengthSqr() > .001) cross.normalize()
                else radial.cross(if (abs(radial.y) > .9) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)).normalize()
            var begin = 0
            while (begin < 55 && Grasp.converted(begin, count, count) <= index) begin++
            pieces += Piece(pos, state, begin, radial, tangent, offset.length(), random.nextDouble(),
                random.nextDouble(2.0, 8.0).toFloat(), random.nextDouble(.85, 1.65))
        }
        orbits.entries.removeIf { it.value.level !== level }
        orbits[id] = Orbit(level, focus, count, pieces, elapsed)
    }

    fun hide(id: Long) { orbits.remove(id) }
    fun clear() { orbits.clear() }

    private fun sample(orbit: Orbit, p: Piece, tick: Double): Sample? {
        if (tick < p.begin || tick >= 60.0) return null
        // Later pieces still travel for several ticks after the last cells
        // detach. Early fragments circulate a few times while others join.
        val span = 60.0 - p.begin
        val age = ((tick - p.begin) / span).coerceIn(0.0, 1.0)
        val core = Grasp.coreRadius(orbit.target, (tick / Grasp.DRAW).coerceIn(0.0, 1.0))
        val approach = 1.0 - (1.0 - (age * 2.5).coerceAtMost(1.0)).pow(3)
        val shell = core + (1.2 + p.phase * 2.0) * p.route
        val radius = (p.distance * (1.0 - approach) + shell * approach) *
            (1.0 - ((age - .56) / .44).coerceIn(0.0, 1.0).pow(2))
        val angle = (age * 3.9 + age.pow(2.5) * 5.8) * p.route
        val center = orbit.focus.add(p.radial.scale(cos(angle) * radius)).add(p.tangent.scale(sin(angle) * radius))
        val size = (1.0 - age.pow(1.7)).coerceAtLeast(.0) * (1.0 - .24 * sin(age * PI))
        return Sample(center, size, ((tick - p.begin) * p.spin + p.phase * 360).toFloat(), age)
    }

    /** Sparse trajectory samples for the PD trails, separate from the
     * textured mesh submissions. The callback receives remaining visibility. */
    fun trails(id: Long, visit: (Vec3, Double) -> Unit) {
        val orbit = orbits[id] ?: return
        val tick = orbit.elapsed()
        val stride = (orbit.pieces.size / 64).coerceAtLeast(1)
        for (i in orbit.pieces.indices step stride) {
            val s = sample(orbit, orbit.pieces[i], tick) ?: continue
            visit(s.center, 1.0 - s.age)
        }
    }

    @JvmStatic @SubscribeEvent
    fun extract(event: ExtractLevelRenderStateEvent) {
        val frames = ArrayList<Frame>()
        for (orbit in orbits.values) {
            if (orbit.level !== event.level) continue
            val tick = orbit.elapsed()
            for (piece in orbit.pieces) {
                val s = sample(orbit, piece, tick) ?: continue
                if (s.size < .015 || !event.frustum.isVisible(AABB(s.center, s.center).inflate(s.size))) continue
                val mesh = piece.mesh ?: LiftRenderer.fragment(orbit.level, piece.pos, piece.state).also { piece.mesh = it }
                if (mesh.isNotEmpty()) frames += Frame(s, piece.phase, mesh)
            }
        }
        event.renderState.setRenderData(key, frames)
    }

    @JvmStatic @SubscribeEvent
    fun submit(event: SubmitCustomGeometryEvent) {
        val frames = event.levelRenderState.getRenderData(key) ?: return
        val camera = event.levelRenderState.cameraRenderState.pos
        val poses = event.poseStack
        for (frame in frames) {
            val s = frame.pose
            poses.pushPose()
            try {
                poses.translate(s.center.x - camera.x, s.center.y - camera.y, s.center.z - camera.z)
                poses.rotateDegrees(Axis.YP, s.turn)
                poses.rotateDegrees(Axis.XP, (s.turn * .73 + frame.phase * 100).toFloat())
                poses.rotateDegrees(Axis.ZP, (s.turn * .41).toFloat())
                val scale = s.size.toFloat()
                poses.scale(scale, scale, scale)
                for (mesh in frame.mesh) {
                    val type = when (mesh.layer) {
                        ChunkSectionLayer.SOLID -> RenderTypes.solidMovingBlock()
                        ChunkSectionLayer.CUTOUT -> RenderTypes.cutoutMovingBlock()
                        ChunkSectionLayer.TRANSLUCENT -> RenderTypes.translucentMovingBlock()
                    }
                    event.submitNodeCollector.submitCustomGeometry(poses, type) { pose, buffer -> mesh.submit(pose, buffer, true) }
                }
            } finally {
                poses.popPose()
            }
        }
    }
}
