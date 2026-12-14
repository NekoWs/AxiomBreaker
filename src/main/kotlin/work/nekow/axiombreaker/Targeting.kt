package work.nekow.axiombreaker

import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.TamableAnimal
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal object Targeting {
    const val RANGE = 56.0
    private const val RANGE_SQUARED = RANGE * RANGE
    private const val ANGLE_TOLERANCE = 1.0e-12
    private val halfAngle = Math.toRadians(5.0)
    private val minCosine = cos(halfAngle)
    private val searchPadding = RANGE * sin(halfAngle)

    fun eligible(player: Player, target: LivingEntity) =
        target !== player && target.isAlive && !target.isSpectator && !target.isInvulnerable &&
            target !is ArmorStand && target.isAttackable && !target.isInvisibleTo(player) &&
            (if (target is EnderDragon) !dying(target) else target.isPickable) &&
            !target.isAlliedTo(player) && (target !is TamableAnimal || !target.isOwnedBy(player)) &&
            (target !is Player || !target.isCreative && player.canHarmPlayer(target))

    fun dying(dragon: EnderDragon) = dragon.phaseManager.currentPhase.phase == EnderDragonPhase.DYING

    fun owner(hit: Entity): LivingEntity? = when (hit) {
        is EnderDragonPart -> hit.parentMob
        is LivingEntity -> hit
        else -> null
    }

    fun find(player: Player): LivingEntity? {
        val eye = player.getEyePosition()
        val view = player.getViewVector(1.0F)
        val end = eye.add(view.scale(RANGE))
        val level = player.level()
        // NeoForge's untyped query includes the dragon's separately pickable parts.
        // Test the actual hit boxes and keep only the owner as the spell target.
        val targets = level.getEntities(player, AABB(eye, end).inflate(searchPadding)) { hit ->
            val target = owner(hit) ?: return@getEntities false
            hit.isPickable && eligible(player, target) && hit.boundingBox.distanceToSqr(eye) <= RANGE_SQUARED
        }
        if (targets.isEmpty()) return null

        fun isClear(point: Vec3): Boolean =
            level.clip(ClipContext(eye, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                .getType() == HitResult.Type.MISS

        var nearestDirect: LivingEntity? = null
        var nearestHit: Vec3? = null
        var directDistanceSquared = Double.POSITIVE_INFINITY
        for (part in targets) {
            val target = owner(part) ?: continue
            val box = part.boundingBox
            if (box.contains(eye)) return target
            val hit = box.clip(eye, end).orElse(null) ?: continue
            val distanceSquared = eye.distanceToSqr(hit)
            if (distanceSquared < directDistanceSquared) {
                nearestDirect = target
                nearestHit = hit
                directDistanceSquared = distanceSquared
            }
        }
        if (nearestHit != null && isClear(nearestHit)) return nearestDirect

        val direction = doubleArrayOf(view.x, view.y, view.z)
        val low = DoubleArray(3)
        val high = DoubleArray(3)
        val point = DoubleArray(3)
        var bestTarget: LivingEntity? = null
        var bestCosine = minCosine
        var bestDistanceSquared = Double.POSITIVE_INFINITY

        fun consider(target: LivingEntity) {
            val offsetX = point[0]
            val offsetY = point[1]
            val offsetZ = point[2]
            val distanceSquared = offsetX * offsetX + offsetY * offsetY + offsetZ * offsetZ
            if (distanceSquared == 0.0) return
            val projection = view.x * offsetX + view.y * offsetY + view.z * offsetZ
            val cosine = projection / sqrt(distanceSquared)
            if (cosine < minCosine || cosine < bestCosine - ANGLE_TOLERANCE ||
                (cosine <= bestCosine + ANGLE_TOLERANCE && distanceSquared >= bestDistanceSquared)
            ) return
            if (!isClear(eye.add(offsetX, offsetY, offsetZ))) return

            bestTarget = target
            bestCosine = cosine
            bestDistanceSquared = distanceSquared
        }

        for (part in targets) {
            val target = owner(part) ?: continue
            val box = part.boundingBox
            low[0] = box.minX - eye.x
            low[1] = box.minY - eye.y
            low[2] = box.minZ - eye.z
            high[0] = box.maxX - eye.x
            high[1] = box.maxY - eye.y
            high[2] = box.maxZ - eye.z

            for (axis in 0..2) {
                val first = (axis + 1) % 3
                val second = (axis + 2) % 3
                val planarDirection = hypot(direction[first], direction[second])
                if (planarDirection > 0.0) {
                    for (side in 0..1) {
                        point[axis] = if (side == 0) low[axis] else high[axis]
                        val radiusSquared = RANGE_SQUARED - point[axis] * point[axis]
                        if (radiusSquared < 0.0) continue
                        val scale = sqrt(radiusSquared) / planarDirection
                        point[first] = scale * direction[first]
                        point[second] = scale * direction[second]
                        if (point[first] in low[first]..high[first] && point[second] in low[second]..high[second]) {
                            consider(target)
                        }
                    }
                }

                for (sides in 0..3) {
                    val fixedFirst = if (sides and 1 == 0) low[first] else high[first]
                    val fixedSecond = if (sides and 2 == 0) low[second] else high[second]
                    val fixedLengthSquared = fixedFirst * fixedFirst + fixedSecond * fixedSecond
                    if (fixedLengthSquared > RANGE_SQUARED) continue
                    val extent = sqrt(RANGE_SQUARED - fixedLengthSquared)
                    val start = maxOf(low[axis], -extent)
                    val finish = minOf(high[axis], extent)
                    if (start > finish) continue

                    point[first] = fixedFirst
                    point[second] = fixedSecond
                    val fixedProjection = direction[first] * fixedFirst + direction[second] * fixedSecond
                    if (fixedProjection > 0.0) {
                        val optimum = direction[axis] * fixedLengthSquared / fixedProjection
                        if (optimum > start && optimum < finish) {
                            point[axis] = optimum
                            consider(target)
                        }
                    }
                    point[axis] = start
                    consider(target)
                    if (finish > start) {
                        point[axis] = finish
                        consider(target)
                    }
                }
            }
        }
        return bestTarget
    }
}
