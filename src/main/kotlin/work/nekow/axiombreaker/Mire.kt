package work.nekow.axiombreaker

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.util.Mth
import java.util.UUID
import kotlin.math.*
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import work.nekow.particledrawing.math.Vec3 as Point

/** The coil and the rendered body share this descent. Keep the server anchor
 * on safe ground, including when the cast is interrupted over a shallow floor. */
internal data class Captive(
    val id: Int, val uuid: UUID, val bed: Point, val gap: Double, val height: Double, val width: Double,
    val joined: Double, val brokenAt: Double? = null, val freed: Boolean = false,
) {
    fun descent(sink: Double) = (gap + height + .23) * sink
    val seed = salt(id * 37) * 2 * PI
    val grip = max(GazeTiming.ROOT + 8 * salt(id), joined)
    fun fight(t: Double) = ease((t - max(9.0, joined)) / 14) *
        (.16 + .24 * ease((t - 65) / 14) + .60 * ease((t - grip) / 28)) * (1 - ease((t - 233) / 14))
    fun sway(t: Double) = (.13 * sin(.49 * t + seed) + .061 * sin(.96 * t - seed)) * fight(t)
}

internal class Mire(private val level: ClientLevel, private val origin: Manifestation) {
    private val area = AABB.ofSize(origin.center, 36.1, 28.1, 36.1)
    private val deaths = mutableMapOf<UUID, Double>()
    private val bound = mutableMapOf<Int, Captive>()
    private var snapshot = emptyList<Captive>()
    private var scanned = Long.MIN_VALUE
    val mark = local(requireNotNull(origin.gazeAt))

    private fun local(point: Vec3): Point {
        val p = point.subtract(origin.center)
        val f = origin.forward
        return Point(p.x * f.z - p.z * f.x, p.y, p.dot(f))
    }

    fun confirm(packet: GazeDeaths, age: Double) {
        if (packet.owner != origin.casterId || packet.startedAt != origin.startedAt) return
        for (uuid in packet.victims) deaths.putIfAbsent(uuid, max(GazeTiming.VERDICT.toDouble(), age))
        scanned = Long.MIN_VALUE
    }

    private fun capture(entity: LivingEntity, launch: Long): Captive {
        val feet = entity.position()
        val hit = level.clip(ClipContext(feet.add(.0, .05, .0), feet.add(.0, -15.0, .0),
            ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, entity))
        val floor = if (hit.type == HitResult.Type.MISS) origin.center.y else hit.location.y
        val gap = (feet.y - floor).coerceAtLeast(.0)
        return Captive(entity.id, entity.uuid, local(feet.add(.0, -gap, .0)), gap, entity.bbHeight.toDouble(),
            entity.bbWidth.toDouble(), (launch - (origin.startedAt ?: launch)).toDouble().coerceIn(.0, GazeTiming.GRIP.toDouble()))
    }

    // Snapshot once per tick, including off-screen victims. The final death
    // animation may outlive the attachment by 20 ticks, but never the scene.
    fun bodies(age: Double): List<Captive> {
        if (scanned == level.gameTime) return snapshot
        scanned = level.gameTime
        if (age <= GazeTiming.VERDICT) {
            for (entity in level.getEntitiesOfClass(LivingEntity::class.java, area)) {
                val path = Stasis.path(entity) ?: continue
                if (path.gazeOwner == origin.casterId) bound.getOrPut(entity.id) { capture(entity, path.launch) }
            }
        }
        if (age < GazeTiming.VERDICT - 2) {
            bound.keys.removeIf { id ->
                val entity = level.getEntity(id)
                entity == null || !entity.isAlive || Stasis.path(entity)?.gazeOwner != origin.casterId
            }
        }
        if (age >= GazeTiming.VERDICT) {
            bound.replaceAll { id, captive ->
                val entity = level.getEntity(id)
                val death = deaths[captive.uuid]
                val freed = death == null && entity != null && entity.isAlive &&
                    Stasis.path(entity)?.gazeOwner != origin.casterId
                if (freed == captive.freed && death == captive.brokenAt) captive
                else captive.copy(brokenAt = death, freed = freed)
            }
        }
        snapshot = bound.values.sortedBy { it.bed.lengthSqr() }
        return snapshot
    }

    fun holds(id: Int) = bound[id]?.freed == false

    /** Translate the animated pupil back into the world for the captives.
     * Their heads turn to follow the search and tilt back at the second cut. */
    fun pupil(age: Double): Vec3 {
        val p = GazeMotion(age, mark).pupil
        val f = origin.forward
        return origin.center.add(p.x * f.z + p.z * f.x, p.y, p.z * f.z - p.x * f.x)
    }

    /** Only touch the extracted world model. Unrelated entities and inventory
     * previews must not sink. Survivors of a cancelled lethal hit surface again. */
    fun hide(id: Int, state: EntityRenderState, age: Double, pupil: Vec3): Boolean {
        val captive = bound[id] ?: return false
        val entity = level.getEntity(id) ?: return false
        if (entity.uuid != captive.uuid) return false
        val sink = GazeTiming.immersion(age)
        val release = if (captive.freed) ease((age - GazeTiming.VERDICT - 3) / 11) else .0
        if (release >= 1) return false
        val offset = captive.descent(sink * (1 - release))
        val spirit = if (age >= GazeTiming.DRAIN && state is LivingEntityRenderState &&
            !state.isInvisibleToPlayer) Spirit(captive, age) else null
        val f = origin.forward
        val fight = captive.fight(age)
        val shift = if (spirit != null && spirit.alpha > .001) spirit.sway else captive.sway(age)
        state.x += f.z * shift
        state.z -= f.x * shift
        val head = pupil.subtract(state.x, origin.center.y + captive.bed.y +
            (spirit?.lift ?: (captive.gap - offset)) + captive.height * .84, state.z)
        val elevation = Math.toDegrees(atan2(head.y, head.horizontalDistance())).coerceIn(12.0, 78.0)
        if (state is LivingEntityRenderState) {
            val speed = age * .56 + captive.seed
            val look = ease((age - max(captive.joined, 62.0)) / 20) * (1 - release)
            val aim = origin.center.add(f.scale(29.0)).subtract(entity.position())
            val yaw = Math.toDegrees(atan2(-aim.x, aim.z)).toFloat()
            // Keep the same turning side when the pupil crosses behind a victim.
            val turn = Mth.wrapDegrees(yaw - state.bodyRot) +
                Mth.wrapDegrees(Math.toDegrees(atan2(-head.x, head.z)).toFloat() - yaw)
            state.bodyRot += (turn * look * .66 + fight * 17 * sin(speed)).toFloat()
            state.yRot = (state.yRot * (1 - look) + turn * .34 * look + 8 * sin(1.7 * speed) * fight).toFloat()
            state.xRot = (state.xRot * (1 - look) - elevation * look + fight * 12 * cos(speed)).toFloat()
            state.ageInTicks += age.toFloat()
            state.walkAnimationSpeed = (fight * (.72 + .23 * sin(speed))).toFloat()
            state.walkAnimationPos = speed.toFloat()
        }
        if (offset <= .0) return false
        state.shadowPieces.clear()
        state.nameTag = null
        state.leashStates = null
        state.displayFireAnimation = false
        if (spirit != null && spirit.alpha > .001 && state is LivingEntityRenderState) {
            state.y = origin.center.y + captive.bed.y + spirit.lift
            state.deathTime = 0f
            state.hasRedOverlay = false
            state.walkAnimationSpeed = (.51 + .31 * sin(age * .51 + captive.seed)).toFloat()
            state.xRot = (-elevation + 13 * sin(age * .43 + captive.seed)).toFloat()
            state.bodyRot += (14 * sin(age * .30 + captive.seed)).toFloat()
            state.setRenderData(Spirit.key, spirit)
            return false
        }
        if (offset >= captive.gap + captive.height + .12) return true
        state.y -= offset
        return false
    }
}
