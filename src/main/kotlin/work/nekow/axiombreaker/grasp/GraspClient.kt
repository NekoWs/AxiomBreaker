package work.nekow.axiombreaker.grasp

import com.mojang.logging.LogUtils
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Util
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.ViewportEvent
import work.nekow.axiombreaker.Voices
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.effectVec
import work.nekow.axiombreaker.grasp.GraspSignal.Phase
import work.nekow.axiombreaker.rift.RiftPreview
import work.nekow.axiombreaker.rift.RiftProjection
import work.nekow.particledrawing.api.procedural.*
import work.nekow.particledrawing.math.ResourceId
import java.util.UUID
import kotlin.math.*

@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object GraspClient {
    private val mc get() = Minecraft.getInstance()
    private val effect = ResourceId("axiombreaker", "grasp")
    private val limits = ProceduralLimits(layers = 8, points = 6000, vertices = 82000, triangles = 24000)
    private val fields = mutableMapOf<UUID, Field>()
    private val finishing = mutableListOf<Field>()
    private val blasts = mutableListOf<Pair<Long, GraspShot>>()
    private var world: ClientLevel? = null
    private var hover: ProceduralPlayback? = null
    private var serial = 0L
    private var kick: Kick? = null
    private var lastFlash = -1000L

    private fun play(origin: Vec3, duration: Int, draw: ProceduralFrameDraw): ProceduralPlayback? {
        val level = mc.level ?: return null
        val clip = ProceduralClip(effect, (++serial).toString(), origin.effectVec(), serial, duration, level.gameTime)
        val result = ClientProceduralScenes.play(clip, limits, draw = draw)
        if (result.playback == null) LogUtils.getLogger().warn("PD declined Grasp scene: {}", result.rejection)
        return result.playback
    }

    private fun sound(event: SoundEvent, at: Vec3, volume: Float, pitch: Float = 1f) {
        mc.soundManager.play(SimpleSoundInstance(event, SoundSource.PLAYERS, volume, pitch,
            SoundInstance.createUnseededRandom(), at.x, at.y, at.z))
    }

    private class Tone(val field: Field) : AbstractTickableSoundInstance(
        if (field.charging) Voices.graspCharge.get() else Voices.graspLift.get(),
        SoundSource.PLAYERS, SoundInstance.createUnseededRandom()
    ) {
        init {
            looping = true
            update()
        }

        private fun update() {
            val pos = if (field.charging) field.core else field.center.add(.0, field.height, .0)
            x = pos.x
            y = pos.y
            z = pos.z
            val fraction = if (field.charging) field.fraction else min(1.0, field.height / 20.0)
            pitch = (.77 + fraction * .68).toFloat()
            volume = (if (field.charging) .41 + .5 * fraction else .33 + .46 * fraction + .16 * field.speed).toFloat()
        }

        override fun tick() {
            if (fields[field.signal.owner] !== field) stop() else update()
        }
    }

    internal class Field(val level: ClientLevel, val signal: GraspSignal) {
        private val id = -(++serial)
        val center = Grasp.center(signal.anchor)
        val lifting = signal.phase == Phase.LIFT
        val charging = signal.phase == Phase.CHARGE
        val order = signal.positions.map(BlockPos::of)
        private val snapshot = if (!lifting && !charging) emptyMap() else
            order.associateWith { level.getBlockState(it) }.filterValues { !it.isAir }
        private val start = level.gameTime - signal.ticks
        private var released: Double? = null
        private var lastHeight = .0
        private var expire = 0L
        private var restored = false
        private var destination = longArrayOf()
        private var tone: Tone? = null
        private var scene: ProceduralPlayback? = null
        private var previousCount = -1
        private var lastHint = -1
        var bounds: AABB? = null
            private set
        var speed = .0
            private set
        var elapsed = signal.ticks
            private set
        var count = 0
            private set
        val fraction get() = count.toDouble() / order.size.coerceAtLeast(1)
        val core get() = Grasp.core(signal.focus, count, signal.total)
        val height: Double get() {
            if (!lifting) return .0
            released?.let { return it }
            val caster = level.getPlayerByUUID(signal.owner)
            return Grasp.height(signal.pitch, caster?.xRot ?: signal.pitch, signal.lever, signal.lift)
        }

        fun start() {
            if (lifting || charging) {
                RiftProjection.show(level, RiftPreview(id, signal.positions.sortedArray()), Grasp.HOLD + 40L)
                tone = Tone(this).also { mc.soundManager.play(it) }
            }
            when (signal.phase) {
                Phase.LIFT -> sound(Voices.graspLock.get(), center.add(.0, 4.5, .0), 1f)
                Phase.LAND -> sound(Voices.graspLand.get(), center, 1f)
                else -> Unit
            }
            update()
        }

        fun update() {
            val caster = level.getPlayerByUUID(signal.owner)
            val local = caster != null && caster === mc.player
            val using = caster?.useItem?.item is GraspStaff
            if (lifting) {
                val h = height
                speed = max(.58 * speed, min(1.0, abs(h - lastHeight) * .82))
                lastHeight = h
            }
            if (charging) {
                elapsed = if (local && using) caster.ticksUsingItem else (level.gameTime - start).toInt()
                count = Grasp.portion(elapsed, signal.total, order, snapshot)
            }
            if (previousCount != count) {
                val remaining = order.subList(count, order.size)
                bounds = if (remaining.isEmpty()) null else {
                    val low = BlockPos(remaining.minOf { it.x }, remaining.minOf { it.y }, remaining.minOf { it.z })
                    val top = remaining.maxOf { it.y }
                    val high = BlockPos(remaining.maxOf { it.x },
                        max(low.y, min(top, signal.anchor.y)), remaining.maxOf { it.z })
                    AABB.encapsulatingFullBlocks(low, high).inflate(.036)
                }
                if (lifting || charging) {
                    val image = if (count == 0) snapshot else snapshot.filterKeys(remaining.toHashSet()::contains)
                    LiftRenderer.show(id, level, image) { height }
                }
                previousCount = count
            }
            if (local && using && (lifting || charging)) {
                val n = if (lifting) height.roundToInt() else count
                if (n != lastHint || level.gameTime % 20L == 0L) {
                    val key = when {
                        !lifting -> "amount"
                        n == 0 -> "pull"
                        else -> "height"
                    }
                    caster.sendOverlayMessage(Component.translatable("item.axiombreaker.grasp.$key", n, order.size))
                    lastHint = n
                }
            }
            if (scene?.active != true) scene = play(center, Grasp.HOLD) { GraspArt(it, center).field(this) }
        }

        fun stop(next: GraspSignal?) {
            scene?.stop()
            tone?.let { mc.soundManager.stop(it) }
            if (!lifting && !charging) return
            val cancelledLift = lifting && next?.phase == Phase.CLEAR
            if (next != null && (cancelledLift || lifting && next.phase == Phase.LAND || charging &&
                    (next.phase == Phase.MARK || next.phase == Phase.CLEAR))) {
                // Keep a settled image through the block-delta packet and the
                // following chunk upload. Never mutate the actual ClientLevel.
                released = next.lift.toDouble()
                destination = if (cancelledLift) signal.positions else next.positions
                if (charging) {
                    val keep = next.positions.toHashSet()
                    LiftRenderer.show(id, level, snapshot.filterKeys { it.asLong() in keep }) { .0 }
                }
                expire = level.gameTime + if (cancelledLift || charging && next.positions.size == order.size) 0 else 3
                finishing.add(this)
            } else finish()
        }

        fun ready(): Boolean {
            if (restored) return RiftProjection.uploaded(id) || level.gameTime >= expire
            val arrived = if (lifting) order.any {
                val dest = it.above(released!!.toInt())
                dest !in snapshot && !level.getBlockState(dest).isAir
            } else order.take(count).any { level.getBlockState(it).isAir }
            if (arrived || level.gameTime >= expire) {
                RiftProjection.finish(id)
                RiftProjection.settle(id, destination)
                restored = true
                expire = level.gameTime + 14
            }
            return false
        }

        fun finish() {
            if (!restored) RiftProjection.finish(id)
            RiftProjection.settled(id)
            LiftRenderer.hide(id)
        }
    }

    fun denied(use: Int) = GraspInput.denied(use)

    fun receive(signal: GraspSignal) {
        val level = mc.level ?: return
        if (world !== level) reset(level)
        finishing.removeIf { field ->
            if (field.signal.owner != signal.owner) false else { field.finish(); true }
        }
        fields.remove(signal.owner)?.stop(signal)
        if (signal.phase != Phase.CLEAR) {
            val field = Field(level, signal)
            fields[signal.owner] = field
            field.start()
            if (signal.phase == Phase.LAND && signal.owner == mc.player?.uuid) {
                kick = Kick(.41)
                mc.player?.sendOverlayMessage(Component.translatable("item.axiombreaker.grasp.placed",
                    signal.lift, Component.keybind("key.use")))
            }
        }
    }

    fun fire(shot: GraspShot) {
        val level = mc.level ?: return
        if (world !== level) reset(level)
        val local = shot.owner == mc.player?.uuid
        val force = Grasp.power(shot.amount)
        sound(Voices.graspFire.get(), shot.core, 1f, (1.03 - .1 * force).toFloat())
        blasts.add(level.gameTime + 3L to shot)
        if (local) {
            kick = Kick(.9 + .34 * force)
            mc.player?.sendOverlayMessage(Component.empty())
        }
        var onset = -1L
        var flash = local && !mc.options.hideLightningFlash().get()
        play(shot.end, 106) { frame ->
            val now = Util.getMillis()
            if (onset < 0) {
                onset = now
                if (now - lastFlash < 750 || mc.cameraEntity !== mc.player) flash = false
                if (flash) lastFlash = now
            }
            GraspBlast(frame, shot).draw(if (flash) (now - onset) * .001 else -1.0)
        }
    }

    private class Kick(val power: Double) {
        private val start = Util.getMillis()
        val age get() = (Util.getMillis() - start) * .001
    }

    @JvmStatic @SubscribeEvent
    fun angles(event: ViewportEvent.ComputeCameraAngles) {
        val k = kick ?: return
        if (mc.player == null || mc.cameraEntity !== mc.player) return
        val t = k.age
        val a = k.power * mc.options.screenEffectScale().get() * mc.options.damageTiltStrength().get()
        val strike = sin(t * 32) * exp(-8 * t)
        val shock = if (t < .14) .0 else sin((t - .14) * 23) * exp(-5 * (t - .14))
        event.pitch -= (a * (1.82 * strike + 1.1 * shock)).toFloat()
        event.roll += (a * (.6 * strike - .82 * shock)).toFloat()
    }

    @JvmStatic @SubscribeEvent
    fun fieldOfView(event: ViewportEvent.ComputeFov) {
        val player = mc.player ?: return
        if (mc.cameraEntity !== player) return
        val field = fields[player.uuid]
        val k = kick
        val zoom = when {
            field?.charging == true -> -.06 * ease(field.fraction)
            k != null -> k.power * (.095 * ease(k.age / .17) - .024) * (1 - ease((k.age - .18) / .7))
            else -> return
        }
        val scale = mc.options.screenEffectScale().get() * mc.options.fovEffectScale().get()
        event.setFOV((event.getFOV() * (1 + zoom * scale)).toFloat())
    }

    private fun reset(level: ClientLevel?) {
        hover?.stop()
        hover = null
        fields.values.forEach { it.stop(null) }
        fields.clear()
        finishing.forEach { it.finish() }
        finishing.clear()
        blasts.clear()
        LiftRenderer.clear()
        kick = null
        world = level
    }

    @JvmStatic @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        val level = mc.level
        if (world !== level) reset(level)
        val player = mc.player ?: return
        if (level == null) return
        if ((kick?.age ?: .0) > 1.2) kick = null
        finishing.removeIf { if (it.ready()) { it.finish(); true } else false }
        blasts.removeIf { (at, shot) ->
            if (at > level.gameTime) false else {
                sound(Voices.graspBlast.get(), shot.end, 1f, (1.02 - .12 * Grasp.power(shot.amount)).toFloat())
                true
            }
        }
        fields.values.forEach { it.update() }
        if (player.uuid !in fields && !player.isSpectator && !player.isUsingItem &&
            (player.mainHandItem.item is GraspStaff || player.offhandItem.item is GraspStaff)) {
            if (hover?.active != true) {
                val origin = player.eyePosition
                hover = play(origin, Grasp.HOLD) { frame ->
                    val hit = Grasp.ray(player, Grasp.RANGE)
                    if (hit.type == HitResult.Type.BLOCK) GraspArt(frame, origin).selection(hit.blockPos)
                }
            }
        } else {
            hover?.stop()
            hover = null
        }
    }
}
