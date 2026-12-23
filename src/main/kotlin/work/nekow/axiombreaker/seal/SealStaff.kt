package work.nekow.axiombreaker.seal

import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.PacketDistributor
import work.nekow.axiombreaker.Stasis
import work.nekow.axiombreaker.Targeting
import work.nekow.axiombreaker.rift.RiftSight
import work.nekow.axiombreaker.seal.SealSignal.Phase
import kotlin.math.PI
import kotlin.math.hypot

internal class SealStaff(properties: Properties, private val busy: (ServerPlayer) -> Boolean) : Item(properties) {
    /** Locks target center and orientation the instant right-click is pressed so
     * the ground seal remains anchored while the caster rotates freely. */
    private class Grip(
        player: ServerPlayer,
        val stack: ItemStack,
        val hand: InteractionHand,
        val center: Vec3,
        val yawPhase: Float,
    ) {
        val level: ServerLevel = player.level()
        private val slot = player.inventory.selectedSlot

        fun valid(player: ServerPlayer) = player.level() === level && !player.isRemoved && player.isAlive &&
            !player.isSpectator && !Stasis.held(player) && player.isUsingItem && player.usedItemHand == hand &&
            player.inventory.selectedSlot == slot && player.getItemInHand(hand) === stack &&
            !player.cooldowns.isOnCooldown(stack)

        fun broadcast(player: ServerPlayer, phase: Phase, radius: Double = SealShape.R_MIN,
                      impactTick: Long = 0L, terrain: Boolean = false) {
            val signal = SealSignal(player.id, phase, center, radius, yawPhase, impactTick, terrain)
            if (phase == Phase.STRIKE) {
                PacketDistributor.sendToPlayer(player, signal)
                for (viewer in level.players()) {
                    if (viewer === player) continue
                    if (viewer.eyePosition.distanceToSqr(center) <= VIEW_RANGE_SQR ||
                        viewer.eyePosition.distanceToSqr(player.eyePosition) <= VIEW_RANGE_SQR) {
                        PacketDistributor.sendToPlayer(viewer, signal)
                    }
                }
                return
            }
            val exclude = if (phase == Phase.AIM) player else null
            PacketDistributor.sendToPlayersNear(level, exclude, center.x, center.y, center.z, VIEW_RANGE, signal)
        }
    }

    private class Strike(
        val level: ServerLevel,
        val caster: ServerPlayer,
        val hand: InteractionHand,
        val staff: ItemStack,
        val center: Vec3,
        val radius: Double,
        val yawPhase: Float,
        val impactTick: Long,
        val terrain: Boolean,
        val sight: RiftSight,
        private val slot: Int,
        private val main: ItemStack,
    ) {
        val eruptTick: Long = impactTick + SealShape.QUAKE_TICKS
        val waveEndTick: Long = eruptTick + kotlin.math.ceil(SealShape.waveDuration(radius)).toLong() + 6L
        var impacted = false
        var erupted = false
        val hitByWave = mutableSetOf<Int>()

        fun casterAlive() = caster.level() === level && !caster.isRemoved && caster.isAlive && !caster.isSpectator

        fun terrainValid() = casterAlive() && caster.inventory.selectedSlot == slot &&
            caster.mainHandItem === main && caster.getItemInHand(hand) === staff
    }

    companion object {
        const val HOLD = 72000
        private const val VIEW_RANGE = 256.0
        private const val VIEW_RANGE_SQR = VIEW_RANGE * VIEW_RANGE
        private val grips = mutableMapOf<ServerPlayer, Grip>()
        private val strikes = mutableMapOf<ServerLevel, MutableList<Strike>>()

        fun phaseFromYaw(yRot: Float): Float = (yRot * PI / 180.0 - PI / 2.0).toFloat()

        fun cancel(player: ServerPlayer) {
            grips.remove(player)?.broadcast(player, Phase.CANCEL)
        }

        fun tick(player: ServerPlayer) {
            val grip = grips[player] ?: return
            if (!grip.valid(player)) {
                cancel(player)
                if (player.useItem.item is SealStaff) player.stopUsingItem()
            }
        }

        fun clear() {
            grips.clear()
            strikes.clear()
            SealTerrain.clear()
        }

        fun advance(level: ServerLevel) {
            val list = strikes[level] ?: return
            val iterator = list.iterator()
            while (iterator.hasNext()) {
                val strike = iterator.next()
                if (!strike.casterAlive()) {
                    iterator.remove()
                    continue
                }
                val now = level.gameTime
                if (!strike.impacted) {
                    if (now < strike.impactTick) {
                        suppress(strike)
                        continue
                    }
                    // Act 3 onset (tick 22): Monolith slams into earth — small initial puncture crater + piercing hit.
                    strike.impacted = true
                    punctureDamage(strike)
                    if (strike.terrain && strike.terrainValid()) {
                        val small = SealTerrain.planInitial(strike.caster, strike.hand, strike.staff,
                            strike.center, strike.radius, strike.yawPhase.toDouble(), strike.sight)
                        if (small != null) SealTerrain.submit(level, small)
                    }
                    continue
                }
                if (now < strike.eruptTick) {
                    // Inner-injury swelling tremor: keep creatures trapped in the destabilizing quake zone.
                    quakeTremor(strike)
                    continue
                }
                // Act 4 (tick 38+): Inside-out seismic peeling detonation wave sweeps across 2R -> 2.8R!
                if (!strike.erupted) {
                    strike.erupted = true
                    if (strike.terrain && strike.terrainValid()) {
                        val mega = SealTerrain.planEruption(strike.caster, strike.hand, strike.staff,
                            strike.center, strike.radius, strike.yawPhase.toDouble(), strike.sight)
                        if (mega != null) SealTerrain.submit(level, mega)
                    }
                }
                val after = (now - strike.eruptTick).toDouble()
                waveDamage(strike, after)
                if (now >= strike.waveEndTick) iterator.remove()
            }
            if (list.isEmpty()) strikes.remove(level)
        }

        /** Heavy downward gravitational pinning while the monolith shatters the sky seals. */
        private fun suppress(strike: Strike) {
            val level = strike.level
            val caster = strike.caster
            val center = strike.center
            val r = strike.radius
            val skyY = center.y + SealShape.sky(r)
            val area = AABB(
                center.x - r - 1.0, center.y - 16.0, center.z - r - 1.0,
                center.x + r + 1.0, skyY + 4.0, center.z + r + 1.0,
            )
            val seen = mutableSetOf<Int>()
            for (part in level.getEntities(caster, area) { it.isPickable }) {
                val target = Targeting.owner(part) ?: continue
                if (target is EnderDragon || target.isPassenger || !seen.add(target.id)) continue
                val box = part.boundingBox
                if (hypot(box.center.x - center.x, box.center.z - center.z) > r) continue
                if (!RiftSight.tracked(caster, part.blockPosition()) || Stasis.held(target) ||
                    !Targeting.eligible(caster, target)) continue
                val v = target.deltaMovement
                val nextY = if (target is Player) minOf(v.y, -0.15) else minOf(v.y - 0.34, -0.70)
                target.setDeltaMovement(v.x * 0.2, nextY, v.z * 0.2)
                target.needsSync = true
                if (target is ServerPlayer) target.connection.send(ClientboundSetEntityMotionPacket(target))
            }
        }

        /** Destabilizing seismic rumble while the ground swells before erupting. */
        private fun quakeTremor(strike: Strike) {
            val level = strike.level
            val caster = strike.caster
            val center = strike.center
            val r = SealShape.blastRadius(strike.radius)
            val area = AABB(
                center.x - r, center.y - 16.0, center.z - r,
                center.x + r, center.y + 16.0, center.z + r,
            )
            val seen = mutableSetOf<Int>()
            for (part in level.getEntities(caster, area) { it.isPickable }) {
                val target = Targeting.owner(part) ?: continue
                if (target is EnderDragon || target.isPassenger || target is Player || !seen.add(target.id)) continue
                if (hypot(part.boundingBox.center.x - center.x, part.boundingBox.center.z - center.z) > r) continue
                if (!RiftSight.tracked(caster, part.blockPosition()) || Stasis.held(target) ||
                    !Targeting.eligible(caster, target)) continue
                val v = target.deltaMovement
                target.setDeltaMovement(v.x * 0.35, maxOf(v.y, 0.04), v.z * 0.35)
                target.needsSync = true
            }
        }

        /** Act 3 initial puncture slam in the compact inner core. */
        private fun punctureDamage(strike: Strike) {
            val level = strike.level
            val caster = strike.caster
            val center = strike.center
            val smallR = SealShape.initialRadius(strike.radius) * 1.25
            val skyY = center.y + SealShape.sky(strike.radius)
            val source = level.damageSources().indirectMagic(caster, caster)
            val area = AABB(
                center.x - smallR - 1.0, center.y - 18.0, center.z - smallR - 1.0,
                center.x + smallR + 1.0, skyY + 4.0, center.z + smallR + 1.0,
            )
            val seen = mutableSetOf<Int>()
            for (part in level.getEntities(caster, area) { it.isPickable }) {
                val target = Targeting.owner(part) ?: continue
                if (!seen.add(target.id)) continue
                if (hypot(part.boundingBox.center.x - center.x, part.boundingBox.center.z - center.z) > smallR) continue
                if (!RiftSight.tracked(caster, part.blockPosition()) || Stasis.held(target) ||
                    !Targeting.eligible(caster, target) || target.isInvulnerableTo(level, source)) continue
                val dmg = maxOf(48f, target.maxHealth * 0.85f)
                if (target is EnderDragon) {
                    target.head.hurtServer(level, source, dmg)
                    continue
                }
                if (!target.hurtServer(level, source, dmg) || target.level() !== level) continue
                Stasis.refreshBoss(target)
                if (target.isAlive && !target.isPassenger && target !is Player) {
                    target.push(0.0, -2.0, 0.0)
                    target.needsSync = true
                }
            }
        }

        /** Act 4 inside-out seismic vibration wave: hits each entity at the exact tick
         * the ground-peeling shockwave reaches them (0..2R inner annihilation, 2R..2.8R outer blast). */
        private fun waveDamage(strike: Strike, after: Double) {
            val level = strike.level
            val caster = strike.caster
            val center = strike.center
            val r = strike.radius
            val innerR = SealShape.blastRadius(r)
            val outerR = 2.8 * r
            val waveDur = SealShape.waveDuration(r)
            val currentR = if (after <= waveDur) {
                SealShape.waveFront(after + 1.6, r).coerceAtLeast(SealShape.initialRadius(r) + 3.0)
            } else {
                val extraU = ((after - waveDur) / 6.0).coerceIn(0.0, 1.0)
                innerR + (outerR - innerR) * extraU
            }
            val maxDepth = SealShape.maxDepth(r)
            val skyY = center.y + SealShape.sky(r)
            val source = level.damageSources().indirectMagic(caster, caster)
            val area = AABB(
                center.x - currentR - 1.0, center.y - maxDepth - 6.0, center.z - currentR - 1.0,
                center.x + currentR + 1.0, skyY + 8.0, center.z + currentR + 1.0,
            )

            val matched = linkedMapOf<Int, Pair<LivingEntity, Boolean>>()
            for (part in level.getEntities(caster, area) { it.isPickable }) {
                val target = Targeting.owner(part) ?: continue
                if (target.id in strike.hitByWave) continue
                val box = part.boundingBox
                val dist = hypot(box.center.x - center.x, box.center.z - center.z)
                if (dist > currentR) continue
                val inner = dist <= innerR && box.maxY >= center.y - maxDepth - 4.0 && box.minY <= skyY
                val outer = !inner && dist <= outerR && box.maxY >= center.y - 18.0 && box.minY <= center.y + 24.0
                if (!inner && !outer) continue
                if (!RiftSight.tracked(caster, part.blockPosition()) || Stasis.held(target) ||
                    !Targeting.eligible(caster, target) || target.isInvulnerableTo(level, source)) continue
                val prev = matched[target.id]
                if (prev == null || (inner && !prev.second)) matched[target.id] = target to inner
            }

            for ((target, inner) in matched.values) {
                if (!strike.casterAlive()) break
                if (target.isRemoved || !target.isAlive || target.level() !== level) continue
                strike.hitByWave.add(target.id)
                val damage = if (inner) maxOf(240f, target.maxHealth * 4.0f) else maxOf(48f, target.maxHealth * 0.75f)
                if (target is EnderDragon) {
                    target.head.hurtServer(level, source, damage)
                    continue
                }
                if (!target.hurtServer(level, source, damage) || target.level() !== level) continue
                Stasis.refreshBoss(target)
                if (!target.isAlive || target.isPassenger) continue
                val dx = target.boundingBox.center.x - center.x
                val dz = target.boundingBox.center.z - center.z
                val dist = hypot(dx, dz)
                val ux = if (dist > 1e-4) dx / dist else 1.0
                val uz = if (dist > 1e-4) dz / dist else 0.0
                if (inner) {
                    val dy = if (target is Player) 0.0 else 1.65
                    target.push(ux * 2.4, dy, uz * 2.4)
                } else {
                    val dy = if (target is Player) 0.0 else 0.85
                    target.push(ux * 2.8, dy, uz * 2.8)
                }
                target.needsSync = true
                if (target is ServerPlayer) target.connection.send(ClientboundSetEntityMotionPacket(target))
            }
        }
    }

    override fun getUseDuration(stack: ItemStack, user: LivingEntity) = HOLD
    override fun useOnRelease(stack: ItemStack) = true

    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        val stack = player.getItemInHand(hand)
        if (!player.isAlive || player.isSpectator || player.isUsingItem || player.cooldowns.isOnCooldown(stack) ||
            Stasis.held(player) || (player is ServerPlayer && busy(player))) return InteractionResult.FAIL
        // Lock the target ground point immediately on press; aiming at empty sky does not start charging.
        val hit = player.pick(SealShape.REACH, 1f, true)
        if (hit.type != HitResult.Type.BLOCK || hit !is BlockHitResult) return InteractionResult.PASS
        val center = Vec3(hit.location.x, (hit.blockPos.y + 1).toDouble(), hit.location.z)
        val yawPhase = phaseFromYaw(player.yRot)
        player.startUsingItem(hand)
        if (player.useItem !== stack) {
            player.stopUsingItem()
            return InteractionResult.FAIL
        }
        if (player is ServerPlayer) {
            val grip = Grip(player, stack, hand, center, yawPhase)
            grips[player] = grip
            grip.broadcast(player, Phase.AIM)
        } else if (level.isClientSide) {
            SealClient.aim(player, center, yawPhase)
        }
        return InteractionResult.CONSUME
    }

    override fun onStopUsing(stack: ItemStack, entity: LivingEntity, count: Int) {
        if (entity is ServerPlayer) cancel(entity)
        else if (entity.level().isClientSide) SealClient.cancel(entity.id)
    }

    override fun releaseUsing(stack: ItemStack, level: Level, entity: LivingEntity, remainingTime: Int): Boolean {
        if (entity !is Player) return false
        if (level.isClientSide) {
            SealClient.release(entity)
            return false
        }
        if (entity !is ServerPlayer) return false
        val grip = grips.remove(entity) ?: return false
        if (!grip.valid(entity) || busy(entity)) {
            grip.broadcast(entity, Phase.CANCEL)
            return false
        }
        val ticks = (HOLD - remainingTime).coerceIn(0, SealShape.CHARGE_TICKS)
        val radius = SealShape.radius(ticks)
        val terrain = SealTerrain.available(entity, grip.level)
        val impactTick = grip.level.gameTime + SealShape.IMPACT_TICKS
        val strike = Strike(
            grip.level, entity, grip.hand, grip.stack, grip.center, radius, grip.yawPhase, impactTick,
            terrain, RiftSight(entity), entity.inventory.selectedSlot, entity.mainHandItem,
        )
        strikes.getOrPut(grip.level) { mutableListOf() }.add(strike)
        grip.broadcast(entity, Phase.STRIKE, radius, impactTick, terrain)
        return true
    }
}
