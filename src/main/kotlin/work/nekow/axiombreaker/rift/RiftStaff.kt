package work.nekow.axiombreaker.rift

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
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.PacketDistributor
import work.nekow.axiombreaker.Stasis
import work.nekow.axiombreaker.Targeting
import work.nekow.axiombreaker.rift.RiftSignal.Phase

internal class RiftStaff(properties: Properties, private val busy: (ServerPlayer) -> Boolean) : Item(properties) {
    private class Grip(player: ServerPlayer, val stack: ItemStack, val hand: InteractionHand) {
        val level: ServerLevel = player.level()
        val start: Vec3 = player.lookAngle
        var stroke = 0
        private val slot = player.inventory.selectedSlot
        fun valid(player: ServerPlayer) = player.level() === level && !player.isRemoved && player.isAlive && !player.isSpectator &&
            !Stasis.held(player) && player.isUsingItem && player.usedItemHand == hand &&
            player.inventory.selectedSlot == slot && player.getItemInHand(hand) === stack &&
            !player.cooldowns.isOnCooldown(stack)

        fun broadcast(player: ServerPlayer, phase: Phase, cut: RiftPlane? = null, terrain: Boolean = false,
                      job: RiftTerrain.Slice? = null) {
            val eye = player.eyePosition
            val signal = RiftSignal(player.id, phase, eye, start, player.lookAngle, stroke,
                cut?.reach?.toInt() ?: RiftSight.reach(player), terrain)
            if (cut != null) {
                fun send(viewer: ServerPlayer) {
                    val preview = job?.let { RiftPreview.forViewer(it, viewer) }
                    PacketDistributor.sendToPlayer(viewer, signal.copy(preview = preview))
                }
                send(player)
                for (viewer in level.players()) {
                    if (viewer === player) continue
                    if (eye.distanceToSqr(viewer.position()) < 128.0 * 128.0 ||
                        (RiftSight.tracked(viewer, player.blockPosition()) && cut.hits(viewer.boundingBox.inflate(32.0))))
                        send(viewer)
                }
                return
            }
            val exclude = if (phase == Phase.DRAW) player else null
            PacketDistributor.sendToPlayersNear(level, exclude, eye.x, eye.y, eye.z, 128.0, signal)
        }
    }

    companion object {
        const val HOLD = 72000
        private val grips = mutableMapOf<ServerPlayer, Grip>()

        fun control(player: ServerPlayer, request: RiftControl) {
            if (request.stroke <= 0) return
            val grip = grips[player]
            if (request.cancel) {
                if (grip?.stroke == request.stroke && player.useItem.item is RiftStaff) player.stopUsingItem()
            } else if (grip != null && grip.stroke == 0 && grip.valid(player)) {
                grip.stroke = request.stroke
            } else {
                // The vanilla use may have been vetoed even before Item.use.
                PacketDistributor.sendToPlayer(player, RiftSignal(player.id, Phase.CANCEL,
                    player.eyePosition, player.lookAngle, player.lookAngle, request.stroke))
            }
        }

        fun cancel(player: ServerPlayer) {
            grips.remove(player)?.broadcast(player, Phase.CANCEL)
        }

        fun tick(player: ServerPlayer) {
            val grip = grips[player] ?: return
            if (!grip.valid(player)) {
                cancel(player)
                if (player.useItem.item is RiftStaff) player.stopUsingItem()
            }
        }

        fun clear() {
            grips.clear()
            RiftTerrain.clear()
        }
    }

    override fun getUseDuration(stack: ItemStack, user: LivingEntity) = HOLD
    override fun useOnRelease(stack: ItemStack) = true

    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        val stack = player.getItemInHand(hand)
        if (!player.isAlive || player.isSpectator || player.isUsingItem || player.cooldowns.isOnCooldown(stack) ||
            Stasis.held(player) || (player is ServerPlayer && busy(player))) return InteractionResult.FAIL
        player.startUsingItem(hand)
        if (player.useItem !== stack) {
            player.stopUsingItem()
            return InteractionResult.FAIL
        }
        if (player is ServerPlayer) {
            val grip = Grip(player, stack, hand)
            grips[player] = grip
            grip.broadcast(player, Phase.DRAW)
        } else if (level.isClientSide) RiftClient.draw(player, player.lookAngle)
        return InteractionResult.CONSUME
    }

    override fun onStopUsing(stack: ItemStack, entity: LivingEntity, count: Int) {
        if (entity is ServerPlayer) cancel(entity)
        else if (entity.level().isClientSide) RiftClient.cancel(entity.id)
    }

    override fun releaseUsing(stack: ItemStack, level: Level, entity: LivingEntity, remainingTime: Int): Boolean {
        if (entity !is Player) return false
        if (level.isClientSide) {
            RiftClient.release(entity)
            return false // Only the server can commit the stroke and its cooldown.
        }
        if (entity !is ServerPlayer) return false
        val grip = grips.remove(entity) ?: return false
        val cut = RiftPlane.between(entity.eyePosition, grip.start, entity.lookAngle, RiftSight.reach(entity).toDouble())
        if (cut == null || !grip.valid(entity) || busy(entity)) {
            grip.broadcast(entity, Phase.CANCEL)
            return false
        }
        val terrain = RiftTerrain.available(entity, grip.level)
        val job = if (terrain) RiftTerrain.plan(entity, cut, stack) else null
        grip.broadcast(entity, Phase.CUT, cut, terrain, job)
        strike(entity, cut, grip)
        // Damage hooks may move the caster to another dimension or change hands.
        if (job != null) RiftTerrain.submit(grip.level, job, grip.valid(entity))
        return true // Apply the shared item cooldown only for a committed stroke.
    }

    private fun strike(caster: ServerPlayer, cut: RiftPlane, grip: Grip) {
        val level = caster.level()
        val source = level.damageSources().indirectMagic(caster, caster)
        val hit = mutableSetOf<Int>()
        val area = AABB(cut.eye, cut.eye).inflate(cut.reach)
        for (part in level.getEntities(caster, area) { it.isPickable }) {
            if (!grip.valid(caster)) break
            val target = Targeting.owner(part) ?: continue
            if (!cut.hits(part.boundingBox) || !RiftSight.tracked(caster, part.blockPosition()) ||
                !hit.add(target.id) || Stasis.held(target) ||
                !Targeting.eligible(caster, target) || target.isInvulnerableTo(level, source)) continue
            val damage = maxOf(24f, target.maxHealth * .55f)
            if (target is EnderDragon) {
                target.head.hurtServer(level, source, damage)
                continue
            }
            if (!target.hurtServer(level, source, damage) || target.level() !== level) continue
            Stasis.refreshBoss(target)
            if (!target.isAlive || target.isPassenger) continue
            val side = if (target.boundingBox.center.subtract(cut.eye).dot(cut.normal) < 0) -1 else 1
            val push = cut.offset(.92, side * .44, .24)
            val dy = if (target is Player) .0 else (push.y + .26).coerceIn(-.65, .85)
            target.push(push.x, dy, push.z)
            target.needsSync = true
            if (target is ServerPlayer) target.connection.send(ClientboundSetEntityMotionPacket(target))
        }
    }
}
