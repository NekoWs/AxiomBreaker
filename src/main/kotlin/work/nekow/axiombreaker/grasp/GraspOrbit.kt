package work.nekow.axiombreaker.grasp

import com.mojang.math.Axis
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.chunk.ChunkSectionLayer
import net.minecraft.core.BlockPos
import net.minecraft.resources.Identifier
import net.minecraft.util.Util
import net.minecraft.util.context.ContextKey
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import work.nekow.axiombreaker.ease
import kotlin.math.*
import kotlin.random.Random

/** The moving block meshes and PD ribbons sample the same paths. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object GraspOrbit {
    private val key = ContextKey<List<Frame>>(Identifier.fromNamespaceAndPath("axiombreaker", "grasp_orbit"))

    private class Piece(val pos: BlockPos, val state: BlockState, val begin: Int,
                        val offset: Vec3, val radial: Vec3, val tangent: Vec3, val normal: Vec3,
                        val phase: Double, val spin: Float, val route: Double) {
        var mesh: List<LiftRenderer.Mesh>? = null
    }
    private class Orbit(val level: ClientLevel, val focus: Vec3, val radius: Double,
                        val pieces: List<Piece>, val motion: GraspMotion, val elapsed: () -> Double)
    private class Sample(val center: Vec3, val size: Double, val turn: Float, val light: Double)
    private class Frame(val pose: Sample, val phase: Double, val mesh: List<LiftRenderer.Mesh>)
    private val orbits = linkedMapOf<Long, Orbit>()

    // Main plane and outer radius also define the refractive stream in graspOrbit.
    private val plane = Vec3(.33, .89, -.32).normalize()
    private val polar = Vec3(-.53, .34, .78).normalize()
    private val taper = DoubleArray(10) { ((9 - it) / 9.0).pow(1.6) }
    fun radius(power: Double) = 2.0 + 38.0 * power.pow(1.7)

    fun show(id: Long, level: ClientLevel, shards: List<GraspShard>, focus: Vec3,
             target: Int, motion: GraspMotion, elapsed: () -> Double) {
        if (shards.isEmpty()) return
        // The orbital planes and spin must survive pauses, item changes
        // and world reloads. The scene handle changes on every transition.
        val random = Random(focus.x.toBits() xor focus.y.toBits().rotateLeft(19) xor focus.z.toBits().rotateLeft(41))
        val pieces = ArrayList<Piece>(shards.size)
        for ((i, shard) in shards.withIndex()) {
            val index = GraspShard.index(i, shards.size, target)
            val (pos, state) = shard
            if (state.isAir) continue
            val offset = Vec3.atCenterOf(pos).subtract(focus)
            val normal = if (i % 9 == 7) polar else plane
            val projected = offset.subtract(normal.scale(normal.dot(offset)))
            val radial = if (projected.lengthSqr() > .001) projected.normalize()
                else normal.cross(Vec3(1.0, .0, .0)).normalize()
            val tangent = normal.cross(radial)
            var begin = 0
            while (begin < Grasp.DRAW && Grasp.converted(begin, target, target) <= index) begin++
            pieces += Piece(pos, state, begin, offset, radial, tangent, normal, random.nextDouble(),
                random.nextDouble(4.0, 13.0).toFloat(), random.nextDouble(.78, 1.23))
        }
        orbits.entries.removeIf { it.value.level !== level }
        orbits[id] = Orbit(level, focus, radius(Grasp.power(target)), pieces, motion, elapsed)
    }

    fun hide(id: Long) { orbits.remove(id) }
    fun clear() { orbits.clear() }

    private fun sample(orbit: Orbit, p: Piece, tick: Double, drift: Double): Sample? {
        if (tick < p.begin || tick >= 60.0) return null
        val dt = tick - p.begin
        val join = ease(dt / (7.0 + 4.0 * p.phase))
        val sink = ease((tick - 40 - 6 * p.phase) / (20 - 6 * p.phase))
        val coast = orbit.motion.relativeDrift(p.begin, drift)
        val turn = coast * GraspMotion.RADIANS * p.route
        val angle = (dt * (.13 + dt * .0025) + 1.94 * sink) * p.route + turn
        val r = orbit.radius * (.62 + .39 * p.phase) * (1 - sink)
        val height = r * (.048 * sin(angle * 2 + p.phase * 8) + (p.route - 1) * .29)
        val path = p.radial.scale(cos(angle) * r).add(p.tangent.scale(sin(angle) * r))
            .add(p.normal.scale(height))
        // Throw the block outward along its original offset before capturing it
        // into the plane. Joining on the same side prevents cuts through the core.
        // Rotate both ends of the join around the same axis. A fragment
        // released halfway out of the island keeps its distance from the core.
        val offset = if (join == 1.0 || turn == .0) p.offset else {
            val h = p.offset.dot(p.normal)
            val length = p.offset.dot(p.radial)
            p.normal.scale(h).add(p.radial.scale(cos(turn) * length)).add(p.tangent.scale(sin(turn) * length))
        }
        val initial = offset.scale(1 + .24 * sin(PI * join))
        val center = orbit.focus.add(initial.lerp(path, join))
        val size = (1 + .12 * sin(PI * join) - .22 * join) * (1 - sink * sink)
        return Sample(center, size, ((dt * (1 + sink) + .55 * coast) * p.spin).toFloat(),
            ease(dt / 3) * (1 - sink.pow(5)))
    }

    fun trails(id: Long, sparse: Boolean, glint: (Vec3, Double, Double) -> Unit,
               visit: (Vec3, Vec3, Double, Double) -> Unit) {
        val orbit = orbits[id] ?: return
        val tick = orbit.elapsed()
        if (tick >= 60) return
        val now = Util.getMillis()
        val drift = orbit.motion.drift(now)
        val active = orbit.motion.weight(now)
        val speed = orbit.motion.speed(now)
        val stride = (orbit.pieces.size + 95) / 96 * if (sparse) 2 else 1
        for (i in orbit.pieces.indices step stride.coerceAtLeast(1)) {
            val piece = orbit.pieces[i]
            var head = sample(orbit, piece, tick, drift) ?: continue
            val brightness = head.light
            // Scatter light off the star-facing edge only while a shard
            // crosses the dense midplane. Inclined orbits cross it twice.
            val inward = orbit.focus.subtract(head.center)
            val crossing = 1 - ease(abs(inward.dot(plane)) / (.34 + .022 * orbit.radius))
            val flare = brightness * crossing * ease((piece.phase - .43) / .37)
            if (flare > .03) {
                val edge = head.center.add(inward.normalize().scale(head.size * .65))
                glint(edge, head.size, flare)
            }
            for (j in 1..taper.lastIndex) {
                val tail = sample(orbit, piece, tick - .39 * j * active, drift - .39 * j * speed) ?: break
                visit(head.center, tail.center, brightness * taper[j - 1], brightness * taper[j])
                head = tail
            }
        }
    }

    @JvmStatic @SubscribeEvent
    fun extract(event: ExtractLevelRenderStateEvent) {
        val frames = ArrayList<Frame>()
        for (orbit in orbits.values) {
            if (orbit.level !== event.level) continue
            val tick = orbit.elapsed()
            val drift = orbit.motion.drift(Util.getMillis())
            for (piece in orbit.pieces) {
                val s = sample(orbit, piece, tick, drift) ?: continue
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
                poses.rotateDegrees(Axis.XP, (s.turn * (.53 + frame.phase * .4)).toFloat())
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
