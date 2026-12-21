package work.nekow.axiombreaker.rift

import com.mojang.blaze3d.platform.InputConstants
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
import net.neoforged.neoforge.client.event.ViewportEvent
import net.neoforged.neoforge.client.network.ClientPacketDistributor
import work.nekow.axiombreaker.Voices
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.effectVec
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.particledrawing.api.procedural.*
import work.nekow.particledrawing.math.ResourceId
import kotlin.math.exp
import kotlin.math.sin

@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object RiftClient {
    const val IMPACT_MS = 146L
    private val effect = ResourceId("axiombreaker", "rift")
    private val limits = ProceduralLimits(layers = 6, points = 6000, vertices = 76000, triangles = 22000)
    private val grips = mutableMapOf<Int, Drawing>()
    private var contact: ProceduralPlayback? = null
    private var contactStroke = 0
    private var sequence = 0
    private var waitForKeyUp = false
    private var press: Press? = null
    private var lastImpact = -1000L
    private var serial = 0L
    private var recoil: Recoil? = null

    /** Render-only motion. A successive stroke takes over instead of summing
     * impulses or rotating the server's aim. Only the cut imparts a kick. */
    private class Recoil(cut: RiftPlane) {
        val time = Util.getMillis()
        val side = cut.along.dot(cut.forward.cross(Vec3(0.0, 1.0, 0.0)).normalize())
        val up = cut.along.y
        val power = .78 + .22 * cut.tension
        val age get() = (Util.getMillis() - time).coerceAtLeast(0L) * .001
    }

    @JvmStatic @SubscribeEvent
    fun angles(event: ViewportEvent.ComputeCameraAngles) {
        val kick = recoil ?: return
        val mc = Minecraft.getInstance()
        if (mc.player == null || mc.cameraEntity !== mc.player) return
        val t = kick.age
        val power = kick.power * mc.options.screenEffectScale().get() * mc.options.damageTiltStrength().get()
        val snap = sin(22 * t) * exp(-6.3 * t)
        val tremor = sin(41 * t) * exp(-5.4 * t)
        event.yaw += (power * kick.side * (1.27 * snap + .18 * tremor)).toFloat()
        event.pitch += (power * ((-.84 - kick.up) * snap - .52 * tremor)).toFloat()
        event.roll += (power * kick.side * (1.4 * snap + .34 * tremor)).toFloat()
    }

    @JvmStatic @SubscribeEvent
    fun field(event: ViewportEvent.ComputeFov) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (mc.cameraEntity !== player) return
        val grip = grips[player.id]
        val kick = recoil
        val zoom = if (grip != null) -.037 * grip.tone.strain else if (kick != null) {
            val t = kick.age
            kick.power * (-.046 + .128 * ease(t / .15)) * (1 - ease((t - .15) / .56))
        } else return
        val gain = mc.options.fovEffectScale().get() * mc.options.screenEffectScale().get()
        event.setFOV((event.getFOV() * (1 + zoom * gain)).toFloat())
    }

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

    private fun sound(event: SoundEvent, at: Vec3, volume: Float, pitch: Float = 1f) {
        val s = SimpleSoundInstance(event, SoundSource.PLAYERS, volume, pitch,
            SoundInstance.createUnseededRandom(), at.x, at.y, at.z)
        Minecraft.getInstance().soundManager.play(s)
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
        if (player === Minecraft.getInstance().player) recoil = null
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
        contact = play(cut.eye, 10) { frame -> RiftArt.contact(frame, cut) }
    }

    private fun strike(cut: RiftPlane, local: Boolean, terrain: Boolean) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        if (local && mc.cameraEntity === mc.player) recoil = Recoil(cut)
        val debris = RiftDebris(level, cut, terrain)
        // One ink beat per burst. Time it in real milliseconds from the first
        // rendered frame, so a stalled tick never holds a high-contrast image.
        var impact = local && !mc.options.hideLightningFlash().get() && mc.options.screenEffectScale().get() > 0
        var onset = -1L
        play(cut.eye, 40) { frame ->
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
            val phase = (now - onset).toDouble() / IMPACT_MS
            if (phase >= 1.0) impact = false
            else {
                val amount = (1 - ease((phase - .31) / .69)) * mc.options.screenEffectScale().get()
                val anchor = cut.eye.add(cut.offset(cut.slope * RiftArt.FRONT, .0, RiftArt.FRONT))
                GlassOptics.impact(anchor, cut.along, phase, amount)
            }
        }
        sound(Voices.cleave.get(), cut.eye.add(cut.forward.scale(4.0)), 1f)
        if (terrain) sound(Voices.aftershock.get(), cut.eye.add(cut.forward.scale(22.0)), .58f)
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
            RiftSignal.Phase.CUT -> RiftPlane.between(signal.eye, signal.start, signal.end, signal.reach.toDouble())
                ?.let { cut ->
                    if (signal.terrain && signal.preview != null)
                        RiftProjection.show(level, SlipPlane(cut), signal.preview)
                    strike(cut, player.id == signal.caster, signal.terrain)
                }
        }
    }

    // A whole flick can fit between two polls of the use mapping. Keep
    // the press direction only until vanilla consumes this tick's clicks.
    private class Press(val player: Player) {
        val staff = if (player.mainHandItem.item is RiftStaff) player.mainHandItem else player.offhandItem
        val slot = player.inventory.selectedSlot
        val yaw = player.yRot
        val pitch = player.xRot
    }

    private fun rememberPress(mc: Minecraft) {
        val player = mc.player ?: return
        if (!mc.options.keyUse.isDown || mc.gui.screen() != null || mc.gui.overlay() != null ||
            player.isUsingItem || player.isSpectator || waitForKeyUp) return
        if (player.mainHandItem.item is RiftStaff || player.offhandItem.item is RiftStaff)
            press = Press(player)
    }

    @JvmStatic @SubscribeEvent
    fun mouse(event: InputEvent.MouseButton.Post) {
        if (event.action != InputConstants.PRESS) return
        val mc = Minecraft.getInstance()
        if (mc.options.keyUse.matches(InputConstants.Type.MOUSE.getOrCreate(event.button))) rememberPress(mc)
    }

    @JvmStatic @SubscribeEvent
    fun key(event: InputEvent.Key) {
        if (event.action != InputConstants.PRESS) return
        val mc = Minecraft.getInstance()
        if (mc.options.keyUse.matches(event.keyEvent)) rememberPress(mc)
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
        val start = press
        press = null
        if (start != null && start.player === player && start.slot == player.inventory.selectedSlot &&
            start.staff === player.getItemInHand(event.hand)) {
            // Both prediction and ServerboundUseItemPacket sample the same
            // yaw/pitch synchronously. Restore the real aim before rendering.
            val yaw = player.yRot
            val pitch = player.xRot
            try {
                player.yRot = start.yaw
                player.xRot = start.pitch
                mc.gameMode?.useItem(player, event.hand)
            } finally {
                player.yRot = yaw
                player.xRot = pitch
            }
        } else mc.gameMode?.useItem(player, event.hand)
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
        press = null
        val mc = Minecraft.getInstance()
        if (mc.level == null || (recoil?.age ?: .0) > .9) recoil = null
        if (grips.isEmpty()) return
        for ((id, grip) in grips.toMap()) {
            val player = grip.player
            val elapsed = player.level().gameTime - grip.since
            if (player.level() !== mc.level || player.isRemoved || !player.isAlive ||
                (player.useItem.item !is RiftStaff && elapsed > 4)) cancel(id)
            else grip.update()
        }
    }
}
