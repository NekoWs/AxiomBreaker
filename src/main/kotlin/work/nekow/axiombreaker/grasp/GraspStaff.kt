package work.nekow.axiombreaker.grasp

import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.FallingBlock
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.PacketDistributor
import work.nekow.axiombreaker.Stasis
import work.nekow.axiombreaker.grasp.GraspSignal.Phase
import work.nekow.axiombreaker.rift.RiftSight
import java.util.UUID

internal class GraspGrip(
    val player: ServerPlayer, private val hand: InteractionHand, private val stack: ItemStack,
    val sight: RiftSight, val mark: GraspMark, val lever: Double
) {
    val level: ServerLevel = player.level()
    val charging = lever == .0
    val pitch = player.xRot
    val focus = if (charging) Grasp.focus(mark, player.eyePosition) else Vec3.ZERO
    val order = if (charging) Grasp.order(mark.anchor, mark.cells, level) else mark.cells.keys.toList()
    var use = 0
    private val slot = player.inventory.selectedSlot
    private val main = player.mainHandItem

    fun valid() = GraspTerrain.permitted(player, level) && !Stasis.held(player) &&
        player.isUsingItem && player.usedItemHand == hand && player.getItemInHand(hand) === stack &&
        player.inventory.selectedSlot == slot && player.mainHandItem === main && !player.cooldowns.isOnCooldown(stack) &&
        inRange(player, mark, charging) &&
        sight.valid(mark.anchor)
}

private fun inRange(player: ServerPlayer, mark: GraspMark, placed: Boolean): Boolean {
    val center = Grasp.center(mark.anchor)
    val eye = player.eyePosition
    return eye.distanceToSqr(center) <= Grasp.REACH * Grasp.REACH ||
        placed && eye.distanceToSqr(center.add(.0, -mark.lift.toDouble(), .0)) <= Grasp.REACH * Grasp.REACH
}

internal class GraspStaff(properties: Properties, private val busy: (ServerPlayer) -> Boolean) : Item(properties) {
    companion object {
        private val grips = mutableMapOf<ServerPlayer, GraspGrip>()
        private val sizes = java.util.WeakHashMap<ServerPlayer, Int>()

        fun scale(player: ServerPlayer, radius: Int) {
            if (radius in Grasp.radii && player !in grips) sizes[player] = radius
        }
        private val audiences = mutableMapOf<ServerLevel, MutableMap<UUID, Set<ServerPlayer>>>()

        private fun hint(player: ServerPlayer, key: String) =
            player.sendOverlayMessage(Component.translatable("item.axiombreaker.grasp.$key"))

        private fun watching(player: ServerPlayer, mark: GraspMark): Boolean {
            if (!inRange(player, mark, true)) return false
            val r = mark.radius
            for (x in ((mark.anchor.x - r) shr 4)..((mark.anchor.x + r) shr 4)) {
                for (z in ((mark.anchor.z - r) shr 4)..((mark.anchor.z + r) shr 4)) {
                    if (!RiftSight.tracked(player, x, z)) return false
                }
            }
            return true
        }

        /** Keep marks visible to late arrivals, including after the caster
         * leaves. Never transmit a volume outside the viewer's sent chunks. */
        private fun sync(level: ServerLevel, owner: UUID, update: Boolean, landed: Boolean = false) {
            val grip = level.getPlayerByUUID(owner)?.let { grips[it] }
            val mark = grip?.mark ?: GraspData.existing(level)?.get(owner)
            val viewers = audiences.getOrPut(level) { mutableMapOf() }
            val old = viewers[owner].orEmpty()
            val now = if (mark != null) level.players().filterTo(mutableSetOf()) { watching(it, mark) } else emptySet()
            if (now.isEmpty()) viewers.remove(owner) else viewers[owner] = now
            for (viewer in old) if (viewer !in now && !viewer.isRemoved && viewer.level() === level)
                PacketDistributor.sendToPlayer(viewer, GraspSignal(owner, Phase.CLEAR))
            if (mark == null || now.isEmpty() || !update && old.containsAll(now)) return
            val phase = when {
                grip != null -> if (grip.charging) Phase.CHARGE else Phase.LIFT
                landed -> Phase.LAND
                else -> Phase.MARK
            }
            val order = grip?.order ?: mark.cells.keys.toList()
            val packet = GraspSignal(owner, phase, mark.anchor, mark.lift, mark.total,
                LongArray(order.size) { order[it].asLong() }, grip?.pitch ?: 0f, grip?.lever ?: .0,
                grip?.player?.ticksUsingItem ?: 0, grip?.focus ?: Vec3.ZERO)
            for (viewer in now) if (update || viewer !in old) PacketDistributor.sendToPlayer(viewer, packet)
        }

        fun refresh(level: ServerLevel) {
            GraspExcavation.advance(level)
            if (level.gameTime % 10L != 0L) return
            val data = GraspData.existing(level) ?: return
            val active = grips.values.filter { it.level === level }.mapTo(mutableSetOf()) { it.player.uuid }
            val edits = data.takeChanges()
            for (owner in edits) if (owner !in active && data[owner] == null) sync(level, owner, true)
            for (owner in data.owners) {
                if (owner in active) continue
                sync(level, owner, owner in edits)
            }
            for (owner in active) sync(level, owner, false)
        }

        fun control(player: ServerPlayer, packet: GraspControl) {
            if (packet.use <= 0) return
            val grip = grips[player]
            if (packet.cancel) {
                if (grip?.use == packet.use && player.useItem.item is GraspStaff) player.stopUsingItem()
            } else if (grip != null && grip.use == 0 && grip.valid()) grip.use = packet.use
            else PacketDistributor.sendToPlayer(player, GraspDenied(packet.use))
        }

        fun cancel(player: ServerPlayer) {
            val grip = grips.remove(player) ?: return
            if (grip.use > 0 && !player.isRemoved && player.level() === grip.level)
                PacketDistributor.sendToPlayer(player, GraspDenied(grip.use))
            sync(grip.level, player.uuid, true)
        }

        fun tick(player: ServerPlayer) {
            val grip = grips[player] ?: return
            if (grip.valid()) return
            cancel(player)
            if (player.useItem.item is GraspStaff) player.stopUsingItem()
        }

        fun clear() {
            grips.clear()
            sizes.clear()
            GraspExcavation.clear()
            audiences.clear()
            GraspData.clear()
        }
    }

    override fun getUseDuration(stack: ItemStack, user: LivingEntity) = Grasp.HOLD
    override fun useOnRelease(stack: ItemStack) = true

    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        val stack = player.getItemInHand(hand)
        if (player.isUsingItem || !player.isAlive || player.isSpectator || Stasis.held(player) ||
            player.cooldowns.isOnCooldown(stack)) return InteractionResult.FAIL
        if (player !is ServerPlayer) {
            player.startUsingItem(hand)
            return InteractionResult.CONSUME
        }
        val world = player.level()
        if (!world.gameRules.get(GraspTerrain.enabled.get())) {
            hint(player, "disabled")
            return InteractionResult.FAIL
        }
        if (busy(player) || !GraspTerrain.permitted(player, world)) return InteractionResult.FAIL
        val sight = RiftSight(player)
        val data = GraspData.get(world)
        if (data.prune(world, player.uuid)) sync(world, player.uuid, true)
        val mark = data[player.uuid]
        if (mark != null && player.isShiftKeyDown) {
            // Resuming gravity and water flow can edit the world. Only wake blocks the
            // caster can still reach, see and interact with in this dimension.
            val suspended = mark.cells.filterValues { it.block is FallingBlock || Grasp.hasWater(it) }
            if (suspended.isNotEmpty() && (!inRange(player, mark, true) || suspended.keys.any { !sight.valid(it) })) {
                hint(player, "gravity")
                return InteractionResult.FAIL
            }
            if (!GraspTerrain.canWake(player, sight, suspended) || data[player.uuid] !== mark ||
                player.getItemInHand(hand) !== stack || Stasis.held(player) || busy(player)) {
                hint(player, "blocked")
                return InteractionResult.FAIL
            }
            data.dismiss(world, player.uuid)
            sync(world, player.uuid, true)
            hint(player, "dismiss")
            return InteractionResult.CONSUME
        }
        val grip = if (mark == null) {
            val selection = GraspTerrain.select(player, sight, data, sizes[player] ?: Grasp.RADIUS)
            if (selection == null) {
                hint(player, "selection")
                return InteractionResult.FAIL
            }
            GraspGrip(player, hand, stack, sight, selection.first, selection.second)
        } else {
            if (!watching(player, mark) || mark.cells.keys.any { !sight.valid(it) }) {
                hint(player, "distant")
                return InteractionResult.FAIL
            }
            GraspGrip(player, hand, stack, sight, mark, .0)
        }
        player.startUsingItem(hand)
        if (!grip.valid()) {
            player.stopUsingItem()
            return InteractionResult.FAIL
        }
        grips[player] = grip
        sync(world, player.uuid, true)
        return InteractionResult.CONSUME
    }

    override fun onStopUsing(stack: ItemStack, entity: LivingEntity, count: Int) {
        if (entity is ServerPlayer) cancel(entity)
    }

    override fun releaseUsing(stack: ItemStack, level: Level, entity: LivingEntity, remainingTime: Int): Boolean {
        if (entity !is ServerPlayer) return false
        val grip = grips.remove(entity) ?: return false
        val world = grip.level
        var landed = false
        try {
            if (!grip.valid() || busy(entity) || grip.mark.cells.keys.any { !grip.sight.valid(it) }) return false
            val data = GraspData.get(world)
            if (!grip.charging) {
                val placed = GraspTerrain.lift(grip)
                if (placed != null) {
                    data[entity.uuid] = placed
                    landed = true
                } else {
                    val cancelled = Grasp.height(grip.pitch, entity.xRot, grip.lever, grip.mark.lift) < .5
                    hint(entity, if (cancelled) "cancelled" else "blocked")
                }
                return false // A second press can begin immediately after placement.
            }
            val mark = grip.mark
            val amount = Grasp.portion(Grasp.HOLD - remainingTime, mark.total, grip.order, mark.cells)
            if (amount == 0 || data[entity.uuid] !== mark) return false
            if (amount > 1 && !GraspExcavation.available(world)) {
                hint(entity, "busy")
                return false
            }
            val converted = GraspTerrain.consume(grip, amount)
            if (converted == 0) {
                hint(entity, "blocked")
                return false
            }
            data[entity.uuid] = mark
            GraspStrike.fire(grip, converted)
            return true
        } finally {
            sync(world, entity.uuid, true, landed)
        }
    }
}
