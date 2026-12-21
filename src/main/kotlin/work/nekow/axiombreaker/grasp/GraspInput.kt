package work.nekow.axiombreaker.grasp

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.world.entity.player.Player
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.InputEvent
import net.neoforged.neoforge.client.network.ClientPacketDistributor

/** Capture the press, including a fast upward flick between two game ticks.
 * Vanilla use-item packets sample these angles synchronously on both sides. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object GraspInput {
    private class Press(val player: Player) {
        val yaw = player.yRot
        val pitch = player.xRot
        val slot = player.inventory.selectedSlot
    }

    private var press: Press? = null
    private var release: Press? = null
    private var sequence = 0
    private var pending = 0
    private var focused = false
    private var waitForKeyUp = false
    var radius = Grasp.EDGE / 2
        private set
    private var share = 100
    fun current(use: Int) = use == pending
    fun resetShare() { share = 100 }

    @JvmStatic @SubscribeEvent
    fun scroll(event: InputEvent.MouseScrollingEvent) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (mc.gui.screen() != null || !mc.options.keyShift.isDown || player.isUsingItem ||
            player.isSpectator || event.scrollDeltaY == .0 ||
            player.mainHandItem.item !is GraspStaff && player.offhandItem.item !is GraspStaff) return
        event.isCanceled = true
        val step = if (event.scrollDeltaY > 0) 1 else -1
        if (GraspClient.bound(player.uuid)) {
            val choices = Grasp.shares
            share = choices[(choices.indexOf(share) + step).coerceIn(choices.indices)]
            val amount = if (share == 0) Component.translatable("item.axiombreaker.grasp.unit")
                else Component.literal("$share%")
            player.sendOverlayMessage(Component.translatable("item.axiombreaker.grasp.share", amount))
            return
        }
        val sizes = Grasp.radii
        radius = sizes[(sizes.indexOf(radius) + step).coerceIn(sizes.indices)]
        player.sendOverlayMessage(Component.translatable("item.axiombreaker.grasp.size", Grasp.edge(radius)))
    }

    private fun remember(mc: Minecraft) {
        val player = mc.player ?: return
        if (player.isUsingItem || player.isSpectator || waitForKeyUp || mc.gui.screen() != null) return
        if (player.mainHandItem.item is GraspStaff || player.offhandItem.item is GraspStaff) {
            press = Press(player)
            release = null
        }
    }

    private fun button(mc: Minecraft, action: Int) {
        if (action == InputConstants.PRESS) return remember(mc)
        val player = mc.player ?: return
        if (action == InputConstants.RELEASE && (player.useItem.item is GraspStaff || press?.player === player)) {
            release = Press(player)
            GraspClient.released(player.uuid)
        }
    }

    @JvmStatic @SubscribeEvent
    fun mouse(event: InputEvent.MouseButton.Post) {
        val mc = Minecraft.getInstance()
        if (mc.options.keyUse.matches(InputConstants.Type.MOUSE.getOrCreate(event.button))) button(mc, event.action)
    }

    @JvmStatic @SubscribeEvent
    fun key(event: InputEvent.Key) {
        val mc = Minecraft.getInstance()
        if (mc.options.keyUse.matches(event.keyEvent)) button(mc, event.action)
    }

    @JvmStatic @SubscribeEvent
    fun input(event: InputEvent.InteractionKeyMappingTriggered) {
        if (!event.isUseItem) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (player.getItemInHand(event.hand).item !is GraspStaff || player.isSpectator) return
        event.setSwingHand(false)
        event.isCanceled = true
        if (waitForKeyUp || player.isUsingItem) return
        val start = press
        press = null
        val yaw = player.yRot
        val pitch = player.xRot
        try {
            if (start?.player === player && player.inventory.selectedSlot == start.slot) {
                player.yRot = start.yaw
                player.xRot = start.pitch
            }
            ClientPacketDistributor.sendToServer(GraspScale(radius, share))
            mc.gameMode?.useItem(player, event.hand)
        } finally {
            player.yRot = yaw
            player.xRot = pitch
        }
        if (player.useItem.item !is GraspStaff) return
        sequence = if (sequence == Int.MAX_VALUE) 1 else sequence + 1
        pending = sequence
        focused = mc.isWindowActive
        ClientPacketDistributor.sendToServer(GraspControl(sequence, false))
        if (!mc.options.keyUse.isDown) sendReleaseAngle(player)
    }

    private fun sendReleaseAngle(player: net.minecraft.client.player.LocalPlayer) {
        val end = release?.takeIf { it.player === player && it.slot == player.inventory.selectedSlot }
        player.connection.send(ServerboundMovePlayerPacket.Rot(end?.yaw ?: player.yRot, end?.pitch ?: player.xRot,
            player.onGround(), player.horizontalCollision))
    }

    fun denied(use: Int) {
        if (use != pending) return
        val player = Minecraft.getInstance().player ?: return
        if (player.useItem.item is GraspStaff) player.stopUsingItem()
        pending = 0
        waitForKeyUp = true
    }

    @JvmStatic @SubscribeEvent
    fun beforeInput(event: ClientTickEvent.Pre) {
        val mc = Minecraft.getInstance()
        val down = mc.options.keyUse.isDown
        if (!down) waitForKeyUp = false
        val player = mc.player ?: return
        if (player.useItem.item !is GraspStaff) return
        if (mc.gui.screen() != null || mc.options.keySwapOffhand.isDown || focused && !mc.isWindowActive) {
            if (pending > 0) ClientPacketDistributor.sendToServer(GraspControl(pending, true))
            denied(pending)
        } else if (!down) {
            if (pending > 0 && GraspClient.waiting(player.uuid)) {
                // A release sent in the last round trip before the ready
                // signal must not turn into a shot on a high-latency link.
                ClientPacketDistributor.sendToServer(GraspControl(pending, true))
                denied(pending)
                player.sendOverlayMessage(Component.translatable("item.axiombreaker.grasp.incomplete"))
                return
            }
            GraspClient.released(player.uuid)
            // Vanilla would otherwise send RELEASE_USE_ITEM before the final rotation.
            sendReleaseAngle(player)
        }
    }

    @JvmStatic @SubscribeEvent
    fun afterInput(event: ClientTickEvent.Post) {
        press = null
        if (Minecraft.getInstance().player?.useItem?.item !is GraspStaff) {
            release = null
            pending = 0
            focused = false
        }
    }
}
