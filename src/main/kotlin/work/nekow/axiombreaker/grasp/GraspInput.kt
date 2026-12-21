package work.nekow.axiombreaker.grasp

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.Minecraft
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
    private var sequence = 0
    private var pending = 0
    private var focused = false
    private var waitForKeyUp = false

    private fun remember(mc: Minecraft) {
        val player = mc.player ?: return
        if (player.isUsingItem || player.isSpectator || waitForKeyUp || mc.gui.screen() != null) return
        if (player.mainHandItem.item is GraspStaff || player.offhandItem.item is GraspStaff) press = Press(player)
    }

    @JvmStatic @SubscribeEvent
    fun mouse(event: InputEvent.MouseButton.Post) {
        val mc = Minecraft.getInstance()
        if (event.action == InputConstants.PRESS && mc.options.keyUse.matches(InputConstants.Type.MOUSE.getOrCreate(event.button)))
            remember(mc)
    }

    @JvmStatic @SubscribeEvent
    fun key(event: InputEvent.Key) {
        val mc = Minecraft.getInstance()
        if (event.action == InputConstants.PRESS && mc.options.keyUse.matches(event.keyEvent)) remember(mc)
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
            // Vanilla would otherwise send RELEASE_USE_ITEM before the final rotation.
            player.connection.send(ServerboundMovePlayerPacket.Rot(
                player.yRot, player.xRot, player.onGround(), player.horizontalCollision))
        }
    }

    @JvmStatic @SubscribeEvent
    fun afterInput(event: ClientTickEvent.Post) {
        press = null
        if (Minecraft.getInstance().player?.useItem?.item !is GraspStaff) {
            pending = 0
            focused = false
        }
    }
}
