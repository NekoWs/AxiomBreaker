package work.nekow.axiombreaker.rift

import com.mojang.logging.LogUtils
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Util
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.InputEvent
import net.neoforged.neoforge.client.network.ClientPacketDistributor
import work.nekow.axiombreaker.Voices
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.effectVec
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.particledrawing.api.procedural.*
import work.nekow.particledrawing.math.ResourceId

@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object RiftClient {
    private val effect = ResourceId("axiombreaker", "rift")
    private val limits = ProceduralLimits(layers = 5, points = 6000, vertices = 76000, triangles = 22000)
    private val grips = mutableMapOf<Int, Drawing>()
    private var contact: ProceduralPlayback? = null
    private var contactStroke = 0
    private var sequence = 0
    private var waitForKeyUp = false
    private var lastImpact = -1000L
    private var serial = 0L

    private class Drawing(val player: Player, val start: Vec3) {
        val stack = player.getItemInHand(player.usedItemHand)
        val slot = player.inventory.selectedSlot
        val origin = player.eyePosition
        val since = player.level().gameTime
        val focused = Minecraft.getInstance().isWindowActive
        val tone = Filament(player)
        var stroke = 0
        var playback: ProceduralPlayback? = null
        var lastSnap = since
        var lastRay = start

        fun render(frame: ProceduralFrame) {
            val mc = Minecraft.getInstance()
            val local = player === mc.player
            val partial = (frame.age % 1).toFloat()
            val eye = if (local && mc.options.cameraType.isFirstPerson)
                Vec3(frame.cameraWorld.x, frame.cameraWorld.y, frame.cameraWorld.z)
            else player.getEyePosition(partial)
            val tip = if (local) player.lookAngle else player.getViewVector(partial)
            val cut = RiftPlane.between(eye, start, tip)
            frame.local(eye.subtract(origin).effectVec()) { stage ->
                if (cut == null) RiftArt.pin(stage, eye, tip)
                else RiftArt(cut, stage, null).draw()
            }
        }

        fun update() {
            val now = player.level().gameTime
            val dir = player.lookAngle
            val amount = RiftPlane.between(player.eyePosition, start, dir)?.tension ?: .0
            tone.strain = amount.toFloat()
            if (now - lastSnap >= 5 && amount > .12 && lastRay.distanceToSqr(dir) >= .008) {
                lastSnap = now
                lastRay = dir
                sound(Voices.snap.get(), player.eyePosition.add(dir.scale(3.5)), .7f, .84f + .35f * tone.strain)
            }
        }
    }

    /** A held note follows the hand. Tickable audio stops even if the world
     * is unloaded between extracting the last preview and releasing the key. */
    private class Filament(private val player: Player) : AbstractTickableSoundInstance(
        Voices.tension.get(), SoundSource.PLAYERS, SoundInstance.createUnseededRandom()
    ) {
        var strain = 0f
        init {
            looping = true
            volume = .18f
            follow()
        }
        private fun follow() {
            val p = player.eyePosition.add(player.lookAngle.scale(1.5))
            x = p.x
            y = p.y
            z = p.z
        }
        override fun tick() {
            if (player.isRemoved || grips[player.id]?.tone !== this) {
                stop()
                return
            }
            follow()
            pitch = .84f + .45f * strain
            volume = .18f + .45f * strain
        }
    }

    private fun sound(event: SoundEvent, at: Vec3, volume: Float, pitch: Float = 1f, delay: Int = 0) {
        val s = SimpleSoundInstance(event, SoundSource.PLAYERS, volume, pitch,
            SoundInstance.createUnseededRandom(), at.x, at.y, at.z)
        val manager = Minecraft.getInstance().soundManager
        if (delay > 0) manager.playDelayed(s, delay) else manager.play(s)
    }

    private fun play(eye: Vec3, duration: Int, draw: ProceduralFrameDraw): ProceduralPlayback? {
        val level = Minecraft.getInstance().level ?: return null
        val clip = ProceduralClip(effect, (++serial).toString(), eye.effectVec(), serial, duration, level.gameTime)
        val result = ClientProceduralScenes.play(clip, limits, draw = draw)
        if (result.playback == null) LogUtils.getLogger().warn("PD declined Rift scene: {}", result.rejection)
        return result.playback
    }

    fun draw(player: Player, start: Vec3) {
        cancel(player.id)
        val grip = Drawing(player, start)
        grips[player.id] = grip
        grip.playback = play(grip.origin, RiftStaff.HOLD, grip::render)
        sound(Voices.pin.get(), grip.origin.add(start.scale(1.5)), .94f)
        Minecraft.getInstance().soundManager.play(grip.tone)
    }

    fun cancel(id: Int) {
        val grip = grips.remove(id) ?: return
        grip.playback?.stop()
        Minecraft.getInstance().soundManager.stop(grip.tone)
    }

    private fun withdraw(player: Player) {
        waitForKeyUp = true
        cancel(player.id)
        if (player.useItem.item is RiftStaff) player.stopUsingItem()
    }

    fun release(player: Player) {
        val grip = grips[player.id] ?: return
        cancel(player.id)
        if (player !== grip.player || player.getItemInHand(player.usedItemHand) !== grip.stack ||
            player.inventory.selectedSlot != grip.slot) return
        val cut = RiftPlane.between(player.eyePosition, grip.start, player.lookAngle) ?: return
        // Light the edge at input time. A rejected use can't leave behind a
        // full phantom slash, a second hit sound or a client-only cooldown.
        contact?.stop()
        contactStroke = grip.stroke
        contact = play(cut.eye, 5) { frame -> RiftArt.contact(frame, cut) }
    }

    private fun strike(cut: RiftPlane, local: Boolean) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val debris = RiftDebris(level, cut)
        // One ink beat per burst. Time it in real milliseconds from the first
        // rendered frame, so a stalled tick never holds a high-contrast image.
        var impact = local && !mc.options.hideLightningFlash().get() && mc.options.screenEffectScale().get() > 0
        var onset = -1L
        play(cut.eye, 32) { frame ->
            RiftArt(cut, frame, debris).draw()
            if (!impact) return@play
            val now = Util.getMillis()
            if (onset < 0) {
                // Several server replies can arrive in one client frame.
                if (now - lastImpact < 650 || mc.cameraEntity !== mc.player) {
                    impact = false
                    return@play
                }
                onset = now
                lastImpact = now
            }
            val phase = (now - onset) / 86.0
            if (phase >= 1.0) impact = false
            else {
                val amount = (1 - ease((phase - .47) / .53)) * mc.options.screenEffectScale().get()
                val anchor = cut.eye.add(cut.offset(cut.slope * RiftArt.FRONT, .0, RiftArt.FRONT))
                GlassOptics.impact(anchor, cut.along, phase, amount)
            }
        }
        sound(Voices.cleave.get(), cut.eye.add(cut.forward.scale(4.0)), 1f)
        sound(Voices.aftershock.get(), cut.eye.add(cut.offset(6.0, .0, 30.0)), .78f, delay = 12)
    }

    fun receive(signal: RiftSignal) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val player = mc.player ?: return
        if (signal.caster == player.id) {
            if (signal.phase == RiftSignal.Phase.DRAW) return
            // Two successive cuts can have identical starting directions.
            if (signal.phase == RiftSignal.Phase.CANCEL && grips[player.id]?.stroke == signal.stroke) withdraw(player)
            if (signal.stroke == contactStroke) {
                contact?.stop()
                contact = null
            }
        } else cancel(signal.caster)
        when (signal.phase) {
            RiftSignal.Phase.DRAW -> draw(level.getEntity(signal.caster) as? Player ?: return, signal.start)
            RiftSignal.Phase.CANCEL -> Unit
            RiftSignal.Phase.CUT -> RiftPlane.between(signal.eye, signal.start, signal.end)?.let { strike(it, player.id == signal.caster) }
        }
    }

    // Always use the packet that carries both angles. A nearby interactable
    // entity or door must not steal the initial stroke.
    @JvmStatic @SubscribeEvent
    fun input(event: InputEvent.InteractionKeyMappingTriggered) {
        if (!event.isUseItem) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (player.getItemInHand(event.hand).item !is RiftStaff || player.isSpectator) return
        event.setSwingHand(false)
        event.isCanceled = true
        if (waitForKeyUp || player.isUsingItem) return
        mc.gameMode?.useItem(player, event.hand)
        // useItem sends the vanilla packet after local prediction. Bind the
        // preview only after that packet, never before the server sees it.
        val grip = grips[player.id] ?: return
        if (grip.stroke != 0) return
        sequence = if (sequence == Int.MAX_VALUE) 1 else sequence + 1
        grip.stroke = sequence
        ClientPacketDistributor.sendToServer(RiftControl(sequence, false))
    }

    @JvmStatic @SubscribeEvent
    fun beforeInput(event: ClientTickEvent.Pre) {
        val mc = Minecraft.getInstance()
        if (!mc.options.keyUse.isDown) waitForKeyUp = false
        val player = mc.player ?: return
        if (player.useItem.item !is RiftStaff) return
        if (mc.gui.screen() != null || mc.options.keySwapOffhand.isDown ||
            (grips[player.id]?.focused == true && !mc.isWindowActive)) {
            grips[player.id]?.let { ClientPacketDistributor.sendToServer(RiftControl(it.stroke, true)) }
            withdraw(player)
        } else if (!mc.options.keyUse.isDown) {
            // Vanilla sends RELEASE_USE_ITEM before its movement packet. Flush
            // the last fraction of a flick so even a one-tick gesture lands.
            player.connection.send(ServerboundMovePlayerPacket.Rot(
                player.yRot, player.xRot, player.onGround(), player.horizontalCollision))
        }
    }

    @JvmStatic @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        if (grips.isEmpty()) return
        val mc = Minecraft.getInstance()
        for ((id, grip) in grips.toMap()) {
            val player = grip.player
            val elapsed = player.level().gameTime - grip.since
            if (player.level() !== mc.level || player.isRemoved || !player.isAlive ||
                (player.useItem.item !is RiftStaff && elapsed > 4)) cancel(id)
            else grip.update()
        }
    }
}
