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
import net.minecraft.world.item.SwingAnimationType
import net.minecraft.world.item.component.SwingAnimation
import net.minecraft.world.phys.AABB
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.chunk.LevelChunk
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
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.axiombreaker.grasp.GraspSignal.Phase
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
    private class Blast(val at: Long, val shot: GraspShot, val sonic: Boolean, val gain: Float = 1f,
                        val until: Long = Long.MAX_VALUE) {
        fun present() {
            val local = shot.owner == mc.player?.uuid
            val power = Grasp.power(shot.amount)
            if (sonic) {
                sound(Voices.graspSonic.get(), shot.end, gain)
                if (local) kick = Kick(.81 + .57 * power, Impulse.CONTACT)
            } else {
                sound(Voices.graspBlast.get(), shot.end, gain, (1.02 - .12 * power).toFloat())
                if (local) kick = Kick(.88 + 1.15 * power, Impulse.NOVA)
            }
        }
    }
    private val blasts = mutableListOf<Blast>()
    private var world: ClientLevel? = null
    private var hover: ProceduralPlayback? = null
    private var hoverSuppressedUntil = Long.MIN_VALUE
    private var serial = 0L
    private var kick: Kick? = null
    private var lastFlash = -1000L
    private fun visibleFlash() = mc.player != null && mc.cameraEntity === mc.player &&
        !mc.options.hideLightningFlash().get() && mc.options.screenEffectScale().get() > .0
    fun bound(owner: UUID) = fields.containsKey(owner)
    // Scope bulk terrain invalidation to an active lift or its handoff.
    var bulkUpdates = false
        private set
    fun released(owner: UUID) {
        val field = fields[owner] ?: return
        field.freeze()
    }

    private fun suppressHover(until: Long) {
        hoverSuppressedUntil = maxOf(hoverSuppressedUntil, until)
        hover?.stop()
        hover = null
    }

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

    private class LiftTone(val field: Field) : AbstractTickableSoundInstance(
        Voices.graspLift.get(),
        SoundSource.PLAYERS, SoundInstance.createUnseededRandom()
    ) {
        init {
            looping = true
            update()
        }

        private fun update() {
            val pos = field.center.add(.0, field.height, .0)
            x = pos.x
            y = pos.y
            z = pos.z
            val fraction = min(1.0, field.height / field.clearance)
            pitch = (.77 + fraction * .68).toFloat()
            volume = (.33 + .46 * fraction + .16 * field.speed).toFloat()
        }

        override fun tick() {
            if (fields[field.signal.owner] !== field) stop() else update()
        }
    }

    /** Six shrinking extrema. Each consumed position is visited once, even
     * while a very large island is held at full charge indefinitely. */
    private class Extents(private val origin: BlockPos, order: List<BlockPos>) {
        val x = IntArray(Grasp.DEPTH)
        val z = IntArray(Grasp.DEPTH)
        val y = IntArray(Grasp.DEPTH + Grasp.ABOVE)
        var start = 0
        init { for (p in order) add(p, 1) }
        private fun add(p: BlockPos, delta: Int) {
            x[p.x - origin.x + Grasp.RADIUS] += delta
            z[p.z - origin.z + Grasp.RADIUS] += delta
            y[p.y - origin.y + Grasp.DEPTH - 1] += delta
        }
        fun advance(order: List<BlockPos>, n: Int): AABB? {
            while (start < n) add(order[start++], -1)
            while (start > n) add(order[--start], 1)
            if (n >= order.size) return null
            val base = origin.offset(-Grasp.RADIUS, 1 - Grasp.DEPTH, -Grasp.RADIUS)
            val low = base.offset(x.indexOfFirst { it > 0 }, y.indexOfFirst { it > 0 }, z.indexOfFirst { it > 0 })
            val high = base.offset(x.indexOfLast { it > 0 }, y.indexOfLast { it > 0 }, z.indexOfLast { it > 0 })
            return AABB.encapsulatingFullBlocks(low, high).inflate(.036)
        }
    }

    internal class Field(val level: ClientLevel, val signal: GraspSignal, previous: Field? = null) {
        val id = -(++serial)
        val center = Grasp.center(signal.anchor)
        val lifting = signal.phase == Phase.LIFT
        val charging = signal.phase == Phase.CHARGE
        val paused = signal.phase == Phase.PAUSED
        val order = signal.positions.map(BlockPos::of)
        private val marked by lazy(LazyThreadSafetyMode.NONE) { order.toHashSet() }
        private val extents = Extents(signal.anchor, order)
        private val originalBounds = extents.advance(order, 0)
        val clearance = (Grasp.DEPTH - extents.y.indexOfFirst { it > 0 }).coerceAtLeast(1).toDouble()
        private val snapshot = if (!lifting && !charging) emptyArray() else run {
            var chunk: LevelChunk? = null
            Array(order.size) {
                val p = order[it]
                val x = p.x shr 4
                val z = p.z shr 4
                if (chunk == null || chunk.pos.x != x || chunk.pos.z != z)
                    chunk = level.chunkSource.getChunkNow(x, z)
                chunk?.getBlockState(p) ?: Blocks.AIR.defaultBlockState()
            }
        }
        private val high = if (lifting) order.maxByOrNull { it.y } else null
        private var severed: Long = if (signal.phase == Phase.LAND) previous?.severed ?: -1L else -1L
        val severAge get() = age(severed)
        private var armed = true
        private val start = level.gameTime - signal.ticks
        private var released: Double? = null
        private val cutAt = Util.getMillis()
        private var tremorAt = -1L
        private var ceilingAt: Long = if (signal.phase == Phase.LAND) previous?.ceilingAt ?: -1L else -1L
        var ignited = false
            private set
        private var canHit = true
        private var lastTick = cutAt
        private fun age(time: Long) = if (time < 0) -1.0 else (Util.getMillis() - time) * .001
        val cutAge get() = age(cutAt)
        val tremorAge get() = age(tremorAt)
        val ceilingAge get() = age(ceilingAt)
        private fun continues(next: GraspSignal?) = motion != null && next != null &&
            (next.phase == Phase.CHARGE || next.phase == Phase.PAUSED) && core == next.focus
        private val continued = previous?.continues(signal) == true
        private val motion: GraspMotion? = when {
            continued -> previous?.motion?.also { it.transition(charging, cutAt) }
            charging || paused -> GraspMotion(cutAt, charging)
            else -> null
        }
        private val resonance: GraspResonance? = if (continued) previous?.resonance
            else motion?.let { GraspResonance(signal.focus, it) }
        private val previousPose = if (continued) previous?.visualTicks else null
        private var heldPose: Double? = null
        val activity get() = motion?.weight(Util.getMillis()) ?: .0
        val lightTime get() = (Util.getMillis() - (motion?.born ?: cutAt)) / 50.0
        val orbitPhase get() = (motion?.drift(Util.getMillis()) ?: .0) * GraspMotion.RADIANS
        private val visualTicks: Double get() {
            heldPose?.let { return it }
            if (ignited) return Grasp.DRAW.toDouble()
            val now = Util.getMillis()
            val raw = elapsed + if (paused) .0 else ((now - lastTick) / 50.0).coerceIn(.0, 1.0)
            // Reconcile only the small visual difference between the local
            // release and the saved tick. The server still owns every cell.
            val startPose = previousPose ?: return raw
            return startPose + (raw - startPose) * ease((now - cutAt) / 180.0)
        }
        private var lastHeight = .0
        private var expire = 0L
        private var restored = false
        private var destination = longArrayOf()
        private var tone: LiftTone? = null
        private var scene: ProceduralPlayback? = null
        private var previousCount = -1
        private var lastHint = -1
        var bounds: AABB? = null
            private set
        var speed = .0
            private set
        var elapsed = signal.ticks
            private set
        private var previewCount = 0
        val count get() = signal.spent + previewCount
        val fraction get() = (visualTicks / Grasp.DRAW).coerceIn(.0, 1.0)
        val core = signal.focus
        val waiting get() = charging && !ignited
        private val requested: Double get() {
            if (!lifting) return .0
            released?.let { return it }
            val caster = level.getPlayerByUUID(signal.owner)
            return Grasp.height(signal.pitch, caster?.xRot ?: signal.pitch, signal.lever, signal.lift, clearance.toInt(), signal.view)
        }
        val height: Double get() {
            val h = requested
            if (!lifting || released != null || h <= .0 || h >= signal.lift) return h
            val age = tremorAge
            if (age !in .0.. .16) return h
            // Brief impulse only. Never integrate a velocity or lag behind a flick.
            val vibration = .20 * sin(age * 102) * (1 - age / .16)
            return (h + vibration * min(1.0, h)).coerceIn(.0, signal.lift.toDouble())
        }

        fun ignite() {
            if (!waiting || released != null) return
            ignited = true
            elapsed = Grasp.DRAW
            sound(Voices.graspReady.get(), core, 1f)
            if (signal.owner == mc.player?.uuid) {
                kick = Kick(.55)
                // The ready packet can arrive between client ticks. Show the
                // release prompt in the same frame as the star, even at 100%.
                updateHint(force = true)
                // Let the optical transient finish even when the player releases
                // on the very frame the ready packet arrives and closes the field.
                val radius = Grasp.coreRadius(signal.target, 1.0)
                val source = core
                if (visibleFlash()) play(source, 10) { frame ->
                    if (visibleFlash()) GlassOptics.grasp(34, source, Vec3.ZERO, Vec3.ZERO,
                        frame.age, radius, mc.options.screenEffectScale().get() * (1 - ease(frame.age / 10)))
                }
            }
        }

        // Sample on the render path as well as the game tick. A fast flick
        // can clear the entire depth and land between two server updates.
        fun detectSeparation(h: Double) {
            if (!lifting) return
            if (h >= .16 && tremorAt < 0) {
                tremorAt = Util.getMillis()
                sound(Voices.graspTremor.get(), center, .95f)
                if (signal.owner == mc.player?.uuid) kick = Kick(.36)
            }
            if (h < signal.lift - min(3.0, signal.lift * .4)) canHit = true
            if (canHit && h >= signal.lift && ceilingAge !in .0.. .42) {
                ceilingAt = Util.getMillis()
                canHit = false
                sound(Voices.graspCeiling.get(), center.add(.0, h, .0), 1f)
                if (signal.owner == mc.player?.uuid) kick = Kick(1.06)
            }
            if (h < clearance - min(2.0, clearance * .55)) armed = true
            if (!armed || h < clearance) return
            armed = false
            if (severAge in .0.. .45) return
            severed = Util.getMillis()
            val at = center.add(.0, h - clearance + .5, .0)
            mc.execute {
                if (mc.level === level) {
                    sound(Voices.graspSever.get(), at, 1f)
                    if (signal.owner == mc.player?.uuid) kick = Kick(.83)
                }
            }
        }

        fun start() {
            if (lifting) {
                tone = LiftTone(this).also { mc.soundManager.play(it) }
            }
            if (charging || paused) {
                val shards = if (signal.shards.isEmpty() && !paused && signal.spent == 0)
                    GraspShard.sample(order, signal.target) { snapshot[it] } else signal.shards
                GraspOrbit.show(id, level, shards, core, signal.target, checkNotNull(motion)) { visualTicks }
                if (signal.ticks >= Grasp.DRAW) ignited = true
            }
            when (signal.phase) {
                Phase.LIFT -> sound(Voices.graspLock.get(), center, 1f)
                Phase.LAND -> sound(Voices.graspLand.get(), center, if (ceilingAge in .0.. .4) .46f else 1f)
                else -> Unit
            }
            update()
        }

        fun aim(): GraspStrike.Target? {
            if (!ignited || !charging || released != null) return null
            val player = mc.player ?: return null
            if (player.uuid != signal.owner || mc.cameraEntity !== player || player.useItem.item !is GraspStaff) return null
            return GraspStrike.aim(player, marked) { level.isLoaded(it) }
        }

        fun freeze() {
            if ((lifting || charging) && released == null) {
                // Both the key edge and the following client tick can enter
                // here. Freeze the last ray once, before any further turn.
                val target = aim()
                if (charging && !ignited) {
                    heldPose = visualTicks
                    motion?.transition(false, Util.getMillis())
                }
                released = requested.roundToInt().toDouble()
                detectSeparation(released!!)
                tone?.let { mc.soundManager.stop(it) }
                tone = null
                if (target != null) {
                    suppressHover(level.gameTime + 12L)
                    val player = mc.player ?: return
                    player.swing(player.usedItemHand, SwingAnimation(SwingAnimationType.STAB, 6), false)
                    // A real shot closes this field immediately. Let the
                    // reticle and line finish independently of its lifetime.
                    val source = core
                    play(target.end, 4) { frame -> GraspGuide(frame, target.end, source, target).draw(release = true) }
                }
            }
        }

        private fun updateHint(force: Boolean = false) {
            if (!lifting && !charging) return
            val caster = mc.player ?: return
            if (caster.uuid != signal.owner || caster.useItem.item !is GraspStaff) return
            val n = when {
                lifting -> requested.roundToInt()
                ignited -> signal.target
                else -> count
            }
            if (!force && n == lastHint && level.gameTime % 20L != 0L) return
            val key = when {
                ignited -> "ready"
                charging -> "amount"
                n == 0 -> "pull"
                else -> "height"
            }
            caster.sendOverlayMessage(Component.translatable("item.axiombreaker.grasp.$key", n, signal.target,
                (Grasp.blastRadius(if (ignited) signal.target else count) * 2).roundToInt()))
            lastHint = n
        }

        fun update() {
            if (lifting) {
                val h = height
                detectSeparation(requested)
                speed = max(.53 * speed, min(1.0, abs(h - lastHeight) * .32))
                lastHeight = h
            }
            if (charging && released == null) {
                lastTick = Util.getMillis()
                elapsed = max(elapsed, (level.gameTime - start).toInt()).coerceAtMost(Grasp.DRAW)
                previewCount = Grasp.portion(elapsed, signal.target, order, signal.spent) { snapshot[it] }
            }
            if (previousCount != previewCount) {
                bounds = extents.advance(order, previewCount)
                if ((lifting || charging) && originalBounds != null) {
                    if (previousCount < 0 || previousCount > previewCount) {
                        val mask = LiftRenderer.show(id, level, originalBounds, order, snapshot) { height }
                        if (previousCount < 0)
                            RiftProjection.showLift(level, id, Grasp.HOLD + 40L, order, snapshot, mask)
                        previousCount = 0
                    }
                    if (previewCount > previousCount) LiftRenderer.consume(id, previousCount, previewCount)
                }
                previousCount = previewCount
            }
            resonance?.update(fraction)
            updateHint()
            if (scene?.active != true) scene = play(center, Grasp.HOLD) {
                detectSeparation(requested)
                GraspArt(it, center).field(this)
            }
        }

        fun stop(next: GraspSignal?) {
            if (!continues(next)) resonance?.end()
            if (charging || paused) GraspOrbit.hide(id)
            scene?.stop()
            tone?.let { mc.soundManager.stop(it) }
            if (!lifting && !charging || order.isEmpty()) return
            val cancelledLift = lifting && next?.phase == Phase.CLEAR
            if (next != null && (cancelledLift || lifting && next.phase == Phase.LAND || charging &&
                    (next.phase == Phase.MARK || next.phase == Phase.PAUSED || next.phase == Phase.CLEAR))) {
                // Keep a settled image through the block-delta packet and the
                // following chunk upload. Never mutate the actual ClientLevel.
                released = next.lift.toDouble()
                destination = if (cancelledLift) signal.positions else next.positions
                if (charging && originalBounds != null && next.positions.size != order.size - previewCount) {
                    if (next.positions.isEmpty()) LiftRenderer.hide(id) else {
                        val keep = java.util.BitSet(Grasp.CAPACITY)
                        for (pos in next.positions) keep.set(Grasp.index(signal.anchor, BlockPos.of(pos)))
                        val air = Blocks.AIR.defaultBlockState()
                        val image = Array(order.size) { if (keep[Grasp.index(signal.anchor, order[it])]) snapshot[it] else air }
                        LiftRenderer.show(id, level, originalBounds, order, image) { .0 }
                    }
                }
                expire = level.gameTime + if (cancelledLift || charging && next.positions.size == order.size) 0 else 3
                finishing.add(this)
            } else finish()
        }

        fun ready(): Boolean {
            if (restored) return RiftProjection.uploaded(id) || level.gameTime >= expire
            val arrived = if (lifting) high != null && !level.getBlockState(high.above(released!!.toInt())).isAir
                else previewCount > 0 && level.getBlockState(order.first()).isAir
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

    fun ready(packet: GraspReady) {
        if (packet.owner != mc.player?.uuid || GraspInput.current(packet.use)) fields[packet.owner]?.ignite()
    }

    fun paused(owner: UUID) = fields[owner]?.paused == true
    fun unlocked(owner: UUID) = fields[owner]?.let { it.charging && !it.waiting } == true

    fun receive(signal: GraspSignal) {
        val level = mc.level ?: return
        if (world !== level) reset(level)
        if (signal.positions.size >= 4096) bulkUpdates = true
        finishing.removeIf { field ->
            if (field.signal.owner != signal.owner) false else { field.finish(); true }
        }
        if (signal.owner == mc.player?.uuid && (signal.phase == Phase.CLEAR || signal.phase == Phase.LAND))
            GraspInput.resetShare()
        val previous = fields.remove(signal.owner)
        if (signal.phase == Phase.LAND) previous?.detectSeparation(signal.lift.toDouble())
        previous?.stop(signal)
        if (signal.phase != Phase.CLEAR) {
            val field = Field(level, signal, previous)
            fields[signal.owner] = field
            field.start()
            if (signal.phase == Phase.LAND && signal.owner == mc.player?.uuid) {
                if (field.severAge !in .0.. .36 && field.ceilingAge !in .0.. .42) kick = Kick(.41)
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
        val timing = shot.timing(level.gameTime)
        // If a stalled world leaves under half a second for the entire
        // sequence, the launch transient can coincide with the main blast.
        val gain = if (timing.visualTicks < 10) .38f else 1f
        sound(Voices.graspFire.get(), shot.core, gain, (1.03 - .1 * force).toFloat())
        val detonation = timing.tickAt(shot.duration)
        val contact = if (timing.separateContact)
            Blast(timing.tickAt(shot.flight), shot, true, gain, detonation) else null
        val nova = Blast(detonation, shot, false)
        if (contact != null) blasts.add(contact)
        blasts.add(nova)
        if (local) {
            suppressHover(detonation + 12L)
            kick = Kick(1.14 + .80 * force, Impulse.LAUNCH, fields[shot.owner]?.activity ?: 1.0)
            mc.player?.sendOverlayMessage(Component.empty())
        }
        var onset = -1L
        var flash = local && visibleFlash()
        val exposure = GraspExposure(timing)
        play(shot.end, 128) { frame ->
            val now = Util.getMillis()
            if (onset < 0) {
                onset = now
                if (now - lastFlash < 750 || mc.cameraEntity !== mc.player) flash = false
                if (flash) lastFlash = now
            }
            // The PD frame clock is rooted in receipt time. Retain its
            // camera, geometry builder and fractional tick, but sample the
            // authored timeline against the server-stamped launch.
            val corrected = object : ProceduralFrame by frame {
                override val age = timing.age(frame.age)
            }
            // PD advances monotonically even if a world time correction
            // moves gameTime back. Consume each cue on the first visible
            // frame or its tick deadline, whichever arrives first.
            if (blasts.isNotEmpty() && corrected.age >= shot.flight) {
                if (contact != null && blasts.remove(contact) && corrected.age < shot.duration) contact.present()
                if (corrected.age >= shot.duration && blasts.remove(nova)) nova.present()
            }
            val transient = exposure.age(frame.age, corrected.age)
            GraspBlast(corrected, shot).draw(if (flash && visibleFlash()) transient else Double.POSITIVE_INFINITY)
        }
    }

    private enum class Impulse { LIFT, LAUNCH, CONTACT, NOVA }

    private class Kick(val power: Double, val kind: Impulse = Impulse.LIFT, val focus: Double = 1.0) {
        private val start = Util.getMillis()
        val age get() = (Util.getMillis() - start) * .001
    }

    @JvmStatic @SubscribeEvent
    fun angles(event: ViewportEvent.ComputeCameraAngles) {
        val k = kick ?: return
        if (mc.player == null || mc.cameraEntity !== mc.player) return
        val t = k.age - if (k.kind == Impulse.LAUNCH) .095 else .0
        val a = k.power * mc.options.screenEffectScale().get() * mc.options.damageTiltStrength().get()
        if (k.kind == Impulse.LAUNCH) {
            // Hold against the compressed core, then kick on the audible crack.
            val impulse = if (t < 0) -.26 * sin(PI * (t + .095) / .095)
                else sin(t * 37.0) * exp(-10.2 * t)
            event.pitch -= (a * 3.24 * impulse).toFloat()
            event.roll += (a * 1.34 * impulse).toFloat()
            return
        }
        if (k.kind == Impulse.CONTACT) {
            val recoil = sin(48 * t) * exp(-14 * t)
            event.pitch += (a * 1.56 * recoil).toFloat()
            event.roll -= (a * .78 * recoil).toFloat()
            return
        }
        if (k.kind == Impulse.NOVA) {
            val recoil = sin(28 * t) * exp(-8.8 * t)
            val wave = max(.0, t - .23)
            val echo = sin(23 * wave) * exp(-5 * wave)
            event.pitch -= (a * (2.79 * recoil + 1.18 * echo)).toFloat()
            event.roll += (a * (.66 * recoil - .83 * echo)).toFloat()
            return
        }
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
            field?.charging == true || field?.paused == true -> -.11 * ease(field.fraction) * field.activity
            k?.kind == Impulse.LAUNCH -> (-.11 * k.focus - (.195 - .11 * k.focus) * ease(k.age / .09) +
                (.195 + .093 * k.power) * ease((k.age - .09) / .061)) * (1 - ease((k.age - .16) / .21))
            k?.kind == Impulse.CONTACT -> .055 * (1 - ease(k.age / .10)) - .12 * ease(k.age / .63)
            k?.kind == Impulse.NOVA -> (-.12 + (.12 + .104 * k.power) * ease(k.age / .093)) *
                (1 - ease((k.age - .16) / .78))
            k != null -> k.power * (.095 * ease(k.age / .17) - .024) * (1 - ease((k.age - .18) / .7))
            else -> return
        }
        val scale = mc.options.screenEffectScale().get() * mc.options.fovEffectScale().get()
        event.setFOV((event.getFOV() * (1 + zoom * scale)).toFloat())
    }

    private fun reset(level: ClientLevel?) {
        hover?.stop()
        hover = null
        hoverSuppressedUntil = Long.MIN_VALUE
        fields.values.forEach { it.stop(null) }
        fields.clear()
        bulkUpdates = false
        finishing.forEach { it.finish() }
        finishing.clear()
        blasts.clear()
        GraspOrbit.clear()
        GraspInput.resetShare()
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
        bulkUpdates = finishing.any { it.order.size >= 4096 } ||
            fields.values.any { (it.lifting || it.charging) && it.order.size >= 4096 }
        blasts.removeIf { cue ->
            if (cue.at > level.gameTime) return@removeIf false
            if (level.gameTime < cue.until) cue.present()
            true
        }
        fields.values.forEach { it.update() }
        if (level.gameTime >= hoverSuppressedUntil && player.uuid !in fields && !player.isSpectator && !player.isUsingItem &&
            (player.mainHandItem.item is GraspStaff || player.offhandItem.item is GraspStaff)) {
            if (hover?.active != true) {
                val origin = player.eyePosition
                hover = play(origin, Grasp.HOLD) { frame ->
                    val hit = Grasp.ray(player, Grasp.RANGE, fluid = true)
                    LiftRenderer.aim(level, hit.blockPos.takeIf { hit.type == HitResult.Type.BLOCK }, GraspInput.radius)
                    if (hit.type == HitResult.Type.BLOCK) GraspArt(frame, origin).selection(hit.blockPos, GraspInput.radius)
                }
            }
        } else {
            hover?.stop()
            hover = null
        }
    }
}
