package work.nekow.axiombreaker.seal

import com.mojang.logging.LogUtils
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.ARGB
import net.minecraft.util.Util
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent
import net.neoforged.neoforge.client.event.InputEvent
import net.neoforged.neoforge.client.event.ViewportEvent
import org.joml.Vector3f
import org.joml.Vector4f
import work.nekow.axiombreaker.Voices
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.effectVec
import work.nekow.particledrawing.api.procedural.ClientProceduralScenes
import work.nekow.particledrawing.api.procedural.ProceduralClip
import work.nekow.particledrawing.api.procedural.ProceduralFrame
import work.nekow.particledrawing.api.procedural.ProceduralFrameDraw
import work.nekow.particledrawing.api.procedural.ProceduralLimits
import work.nekow.particledrawing.api.procedural.ProceduralPlayback
import work.nekow.particledrawing.math.ResourceId
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object SealClient {
    private const val SLAM_IMPACT_MS = 120L
    private const val ERUPT_IMPACT_MS = 220L
    private const val SCENE_DURATION = SealShape.ERUPT_TICKS + 240
    private val effect = ResourceId("axiombreaker", "seal")
    private val limits = ProceduralLimits(layers = 12, points = 22000, vertices = 260000, triangles = 90000)

    private val aims = mutableMapOf<Int, Aiming>()
    private val activeStrikes = mutableListOf<ActiveStrike>()
    private var localPreview: ActiveStrike? = null
    private var lastImpactMs = -1000L
    private var serial = 0L
    private var kick: Kick? = null

    private enum class KickKind { TIER, MAX_WAVE, UNFOLD, SHATTER, SLAM, QUAKE, ERUPT }

    private class Kick(val kind: KickKind, val radius: Double, val center: Vec3, val strength: Double = 1.0) {
        val time = Util.getMillis()
        val age get() = (Util.getMillis() - time).coerceAtLeast(0L) * .001
    }

    private class ActiveStrike(
        var playback: ProceduralPlayback?,
        val center: Vec3,
        val radius: Double,
        val impactTick: Long,
        val isLocalPreview: Boolean,
    ) {
        val releaseTick get() = impactTick - SealShape.IMPACT_TICKS
        val eruptTick get() = impactTick + SealShape.QUAKE_TICKS

        fun darkness(worldTick: Double, eye: Vec3): Double {
            if (isLocalPreview) return 0.0
            val t = worldTick - releaseTick
            if (t < 0.0 || t > SealShape.ERUPT_TICKS + 140.0) return 0.0
            val rise = ease(t / 8.0)
            // Deepen dramatically during the inner-injury quake & 2-tick pre-eruption vacuum!
            val quakeDeep = if (t >= SealShape.IMPACT_TICKS && t < SealShape.ERUPT_TICKS) {
                0.24 * ((t - SealShape.IMPACT_TICKS) / SealShape.QUAKE_TICKS)
            } else 0.0
            val falloff = 1.0 - ease((t - SealShape.ERUPT_TICKS - 45.0) / 95.0)
            val dist = ease((220.0 - eye.distanceTo(center)) / 72.0)
            val scale = 0.62 + 0.38 * ((radius - SealShape.R_MIN) / (SealShape.R_MAX - SealShape.R_MIN)).coerceIn(0.0, 1.0)
            return ((rise * 0.76 + quakeDeep).coerceAtMost(0.96)) * falloff * dist * scale
        }

        fun flare(worldTick: Double): Double {
            if (isLocalPreview) return 0.0
            val afterSlam = worldTick - impactTick
            val slamF = if (afterSlam in 0.0..10.0) 0.55 * exp(-0.32 * afterSlam) else 0.0
            val afterErupt = worldTick - eruptTick
            val eruptF = if (afterErupt in 0.0..46.0) exp(-0.11 * afterErupt) * (1.0 - ease((afterErupt - 22.0) / 24.0)) else 0.0
            return maxOf(slamF, eruptF)
        }
    }

    private class ChargeHum(private val player: Player, private val anchor: Vec3) : AbstractTickableSoundInstance(
        Voices.sealCharge.get(), SoundSource.PLAYERS, SoundInstance.createUnseededRandom(),
    ) {
        var charge = 0f

        init {
            looping = true
            volume = .24f
            pitch = .80f
            follow()
        }

        private fun follow() {
            val eye = player.eyePosition
            val to = anchor.subtract(eye)
            val d = to.length()
            val p = if (d > 1e-3) eye.add(to.scale(minOf(d, 10.0) / d)) else eye
            x = p.x
            y = p.y
            z = p.z
        }

        override fun tick() {
            if (player.isRemoved || aims[player.id]?.hum !== this) {
                stop()
                return
            }
            follow()
            pitch = .80f + .48f * charge
            volume = .24f + .52f * charge
        }
    }

    /** Anchored firmly to `lockedCenter` & `lockedYaw` — never follows the mouse while charging! */
    private class Aiming(val player: Player, val lockedCenter: Vec3, val lockedYaw: Float) {
        val since = player.level().gameTime
        val hum = ChargeHum(player, lockedCenter)
        var playback: ProceduralPlayback? = null
        var lastTier = 1
        var tierFlashAt = -100.0
        var maxWaveAt = -100.0
        var charge = 0.0

        fun render(frame: ProceduralFrame) {
            val mc = Minecraft.getInstance()
            val local = player === mc.player
            val partial = (frame.age % 1.0).toFloat()
            val ticks = if (local) player.ticksUsingItem.toDouble() + partial else frame.age
            val radius = SealShape.radius(ticks)
            val tier = SealShape.tier(radius)
            charge = (ticks / SealShape.CHARGE_TICKS).coerceIn(0.0, 1.0)
            val flash = (1.0 - (ticks - tierFlashAt) / 10.0).coerceIn(0.0, 1.0)
            val maxWaveAge = if (maxWaveAt >= 0.0) ticks - maxWaveAt else -1.0
            SealArt.aim(frame, lockedCenter, radius, lockedYaw.toDouble(), tier, flash, ticks, maxWaveAge)
        }

        fun update() {
            val mc = Minecraft.getInstance()
            val elapsed = (player.level().gameTime - since).coerceAtLeast(0L)
            val radius = SealShape.radius(elapsed.toInt())
            val tier = SealShape.tier(radius)
            charge = (elapsed.toDouble() / SealShape.CHARGE_TICKS).coerceIn(0.0, 1.0)
            hum.charge = charge.toFloat()
            if (tier > lastTier) {
                lastTier = tier
                tierFlashAt = elapsed.toDouble()
                if (tier == 4 && maxWaveAt < 0.0) {
                    maxWaveAt = elapsed.toDouble()
                }
                if (player === mc.player) {
                    val pitch = 0.88f + 0.10f * tier
                    sound(Voices.sealTier.get(), player.eyePosition.add(player.lookAngle.scale(3.0)),
                        if (tier == 4) 1.0f else 0.90f, pitch)
                    if (mc.cameraEntity === player) {
                        kick = Kick(if (tier == 4) KickKind.MAX_WAVE else KickKind.TIER,
                            radius, lockedCenter, if (tier == 4) 1.05 else 0.48 + 0.16 * tier)
                    }
                }
            }
            if (player === mc.player) {
                player.sendOverlayMessage(
                    Component.translatable("item.axiombreaker.seal.radius", radius.roundToInt(), tier)
                        .withStyle(if (tier == 4) ChatFormatting.GOLD else ChatFormatting.YELLOW),
                )
            }
        }
    }

    private fun sound(event: SoundEvent, at: Vec3, volume: Float, pitch: Float = 1f) {
        val s = SimpleSoundInstance(
            event, SoundSource.PLAYERS, volume, pitch,
            SoundInstance.createUnseededRandom(), at.x, at.y, at.z,
        )
        Minecraft.getInstance().soundManager.play(s)
    }

    private fun play(anchor: Vec3, duration: Int, draw: ProceduralFrameDraw): ProceduralPlayback? {
        val level = Minecraft.getInstance().level ?: return null
        val clip = ProceduralClip(effect, (++serial).toString(), anchor.effectVec(), serial, duration, level.gameTime)
        val result = ClientProceduralScenes.play(clip, limits, draw = draw)
        if (result.playback == null) LogUtils.getLogger().warn("PD declined Seal scene: {}", result.rejection)
        return result.playback
    }

    fun aim(player: Player, center: Vec3, yaw: Float) {
        cancel(player.id)
        val state = Aiming(player, center, yaw)
        aims[player.id] = state
        state.playback = play(center, SealStaff.HOLD, state::render)
        sound(Voices.sealMark.get(), player.eyePosition.add(player.lookAngle.scale(2.0)), .85f)
        Minecraft.getInstance().soundManager.play(state.hum)
    }

    fun cancel(id: Int) {
        val state = aims.remove(id) ?: return
        state.playback?.stop()
        Minecraft.getInstance().soundManager.stop(state.hum)
    }

    fun release(player: Player) {
        val state = aims.remove(player.id) ?: return
        state.playback?.stop()
        Minecraft.getInstance().soundManager.stop(state.hum)
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        if (player !== mc.player) return
        val elapsed = (level.gameTime - state.since).coerceAtLeast(0L).toInt()
        val radius = SealShape.radius(elapsed)
        val impactTick = level.gameTime + SealShape.IMPACT_TICKS
        localPreview?.playback?.stop()
        localPreview = startStrike(state.lockedCenter, radius, state.lockedYaw, impactTick, terrain = false, isLocalPreview = true)
    }

    private fun startStrike(
        center: Vec3,
        radius: Double,
        yaw: Float,
        impactTick: Long,
        terrain: Boolean,
        isLocalPreview: Boolean,
    ): ActiveStrike {
        val mc = Minecraft.getInstance()
        val level = mc.level
        val tier = SealShape.tier(radius)
        val layerCount = SealShape.skyLayerCount(tier)
        val debris = if (!isLocalPreview) SealDebris(level, center, radius, yaw.toDouble(), terrain) else null
        val strikeRef = ActiveStrike(null, center, radius, impactTick, isLocalPreview)

        var unfoldPlayed = false
        var fallPlayed = false
        val shatteredPlayed = BooleanArray(layerCount)
        var slamPlayed = false
        var eruptPlayed = false

        val canFlash = !isLocalPreview && !mc.options.hideLightningFlash().get() && mc.options.screenEffectScale().get() > 0
        var slamFlashActive = canFlash
        var slamFlashStart = -1L
        var eruptFlashActive = canFlash
        var eruptFlashStart = -1L

        val playback = play(center, SCENE_DURATION) { frame ->
            val nowLevel = mc.level ?: return@play
            val partial = (frame.age % 1.0).toFloat()
            val worldTick = nowLevel.gameTime.toDouble() + partial
            val t = worldTick - strikeRef.releaseTick.toDouble()

            if (!isLocalPreview) {
                val player = mc.player
                fun nearPos(maxDist: Double, yOff: Double = 0.0): Vec3 {
                    if (player == null) return center.add(0.0, yOff, 0.0)
                    val eye = player.eyePosition
                    val to = center.add(0.0, yOff, 0.0).subtract(eye)
                    val d = to.length()
                    return if (d > 1e-3) eye.add(to.scale(minOf(d, maxDist) / d)) else center
                }

                // Act 1 (t >= 0): Rapid upward seal unfolding & cascading sky seals!
                if (!unfoldPlayed && t >= 0.0) {
                    unfoldPlayed = true
                    sound(Voices.sealUnfold.get(), nearPos(24.0, 8.0), 0.96f)
                    if (player != null && mc.cameraEntity === player) kick = Kick(KickKind.UNFOLD, radius, center, 0.72)
                }

                // Act 2 onset (t >= UNLOCK_TICKS): Supersonic dive rush begins!
                if (!fallPlayed && t >= SealShape.UNLOCK_TICKS.toDouble()) {
                    fallPlayed = true
                    sound(Voices.sealFall.get(), nearPos(28.0, SealShape.sky(radius) * 0.45), 0.92f)
                }

                // Act 2 progressive shatters: fire ascending shatter sound + micro-kick as each sky seal breaks!
                for (i in layerCount - 1 downTo 0) {
                    if (!shatteredPlayed[i] && t >= SealShape.shatterTick(i, layerCount, radius)) {
                        shatteredPlayed[i] = true
                        val step = (layerCount - 1 - i)
                        val pitch = 0.84f + 0.12f * step
                        sound(Voices.sealShatter.get(), nearPos(26.0, SealShape.skyLayerY(i, layerCount, radius)), 0.90f, pitch)
                        if (player != null && mc.cameraEntity === player) {
                            kick = Kick(KickKind.SHATTER, radius, center, 0.55 + 0.14 * step)
                        }
                    }
                }

                // Act 3 onset (t >= IMPACT_TICKS): Hard compact slam + inner-injury subterranean quake begins!
                if (!slamPlayed && t >= SealShape.IMPACT_TICKS.toDouble()) {
                    slamPlayed = true
                    sound(Voices.sealImpact.get(), nearPos(20.0), 0.96f)
                    sound(Voices.sealQuake.get(), nearPos(22.0), 0.96f)
                    if (player != null && mc.cameraEntity === player) {
                        kick = Kick(KickKind.SLAM, radius, center, 1.0)
                    }
                }

                // Act 4 onset (t >= ERUPT_TICKS): CATACLYSMIC PLANETARY CORE ERUPTION!!
                if (!eruptPlayed && t >= SealShape.ERUPT_TICKS.toDouble()) {
                    eruptPlayed = true
                    if (player != null) {
                        val eye = player.eyePosition
                        val toCenter = center.subtract(eye)
                        val dist = toCenter.length()
                        val dir = if (dist > 1e-3) toCenter.scale(1.0 / dist) else player.lookAngle
                        val right = dir.cross(Vec3(0.0, 1.0, 0.0)).let {
                            if (it.lengthSqr() < 1e-4) Vec3(1.0, 0.0, 0.0) else it.normalize()
                        }
                        val near = eye.add(dir.scale(minOf(dist, 20.0)))
                        sound(Voices.sealErupt.get(), near, 1.0f)
                        sound(Voices.sealEruptLeft.get(), near.subtract(right.scale(42.0)), 0.80f)
                        sound(Voices.sealEruptRight.get(), near.add(right.scale(42.0)), 0.80f)
                        if (terrain) sound(Voices.sealCollapse.get(), eye.add(dir.scale(minOf(dist, 30.0))), 0.88f)
                        if (mc.cameraEntity === player) {
                            val scale = 0.95 + 0.65 * ((radius - SealShape.R_MIN) / (SealShape.R_MAX - SealShape.R_MIN)).coerceIn(0.0, 1.0)
                            kick = Kick(KickKind.ERUPT, radius, center, scale)
                        }
                    }
                }
            }

            // Real-time millisecond clocks for both impact frames (Act 3 slam & Act 4 mega eruption).
            var slamPhase = -1.0
            if (slamFlashActive && slamPlayed && t < SealShape.ERUPT_TICKS) {
                val now = Util.getMillis()
                if (slamFlashStart < 0L) {
                    if (now - lastImpactMs < 400L || mc.cameraEntity !== mc.player) {
                        slamFlashActive = false
                    } else {
                        slamFlashStart = now
                        lastImpactMs = now
                    }
                }
                if (slamFlashActive) {
                    val p = (now - slamFlashStart).toDouble() / SLAM_IMPACT_MS
                    if (p >= 1.0) slamFlashActive = false else slamPhase = p
                }
            }

            var eruptPhase = -1.0
            if (eruptFlashActive && eruptPlayed) {
                val now = Util.getMillis()
                if (eruptFlashStart < 0L) {
                    if (now - lastImpactMs < 400L || mc.cameraEntity !== mc.player) {
                        eruptFlashActive = false
                    } else {
                        eruptFlashStart = now
                        lastImpactMs = now
                    }
                }
                if (eruptFlashActive) {
                    val p = (now - eruptFlashStart).toDouble() / ERUPT_IMPACT_MS
                    if (p >= 1.0) eruptFlashActive = false else eruptPhase = p
                }
            }

            SealArt.strike(frame, center, radius, yaw.toDouble(), tier, t,
                terrain, debris, slamPhase, eruptPhase, isLocalPreview)
        }
        strikeRef.playback = playback
        if (!isLocalPreview && playback != null) {
            activeStrikes.add(strikeRef)
            playback.own { activeStrikes.remove(strikeRef) }
        }
        return strikeRef
    }

    fun receive(signal: SealSignal) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val player = mc.player ?: return
        if (signal.caster == player.id) {
            if (signal.phase == SealSignal.Phase.AIM) return
            if (signal.phase == SealSignal.Phase.CANCEL) {
                cancel(player.id)
                localPreview?.playback?.stop()
                localPreview = null
                return
            }
            cancel(player.id)
            localPreview?.playback?.stop()
            localPreview = null
        } else {
            cancel(signal.caster)
        }
        when (signal.phase) {
            SealSignal.Phase.AIM -> (level.getEntity(signal.caster) as? Player)?.let { aim(it, signal.center, signal.yaw) }
            SealSignal.Phase.CANCEL -> Unit
            SealSignal.Phase.STRIKE -> {
                startStrike(signal.center, signal.radius, signal.yaw, signal.impactTick, signal.terrain, isLocalPreview = false)
            }
        }
    }

    // --- Refined obsidian-indigo eclipse, pure white nuclear flash & restrained champagne horizon fog ---
    private val sealEclipseSky = Vector3f(.014f, .016f, .030f)
    private val sealFlareSky = Vector3f(.99f, .96f, .88f)
    private val sealLightGold = Vector3f(.98f, .90f, .74f)

    private fun dominantAtmosphere(eye: Vec3, worldTick: Double): Pair<Double, Double> {
        var dark = 0.0
        var flare = 0.0
        for (aim in aims.values) {
            val chargeDark = ease((aim.charge - 0.25) / 0.75) * 0.42 * ease((160.0 - eye.distanceTo(aim.lockedCenter)) / 64.0)
            if (chargeDark > dark) dark = chargeDark
        }
        for (s in activeStrikes) {
            val d = s.darkness(worldTick, eye)
            val f = s.flare(worldTick) * ease((220.0 - eye.distanceTo(s.center)) / 72.0)
            if (d > dark) dark = d
            if (f > flare) flare = f
        }
        return dark.coerceIn(0.0, 0.96) to flare.coerceIn(0.0, 1.0)
    }

    @JvmStatic @SubscribeEvent
    fun sky(event: ExtractLevelRenderStateEvent) {
        if (aims.isEmpty() && activeStrikes.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = event.deltaTracker.getGameTimeDeltaPartialTick(false).toDouble()
        val worldTick = level.gameTime.toDouble() + partial
        val (darkD, flareD) = dominantAtmosphere(event.camera.position(), worldTick)
        if (darkD <= 0.005 && flareD <= 0.005) return
        val dark = darkD.toFloat()
        val flare = (flareD * if (mc.options.hideLightningFlash().get()) 0.35 else 1.0).toFloat()
        val state = event.renderState
        val sky = state.skyRenderState
        if (sky.skybox == DimensionType.Skybox.OVERWORLD) {
            val vis = 1f - (dark * 1.55f).coerceAtMost(1f)
            sky.rainBrightness *= vis
            sky.sunriseAndSunsetColor = Vector4f(sky.sunriseAndSunsetColor).mul(1f, 1f, 1f, vis)
            val tint = Vector3f(sealEclipseSky).lerp(sealFlareSky, flare * 0.85f)
            sky.skyColor = Vector3f(sky.skyColor).lerp(tint, maxOf(dark, flare * 0.90f))
            sky.starBrightness += (0.38f * (1f - flare) - sky.starBrightness) * dark
            val cloudTint = ARGB.color((0.18f * ARGB.alpha(state.cloudColor)).toInt(), 0x4b2e1e)
            state.cloudColor = ARGB.srgbLerp(dark, state.cloudColor, cloudTint)
        }
        val light = mc.gameRenderer.gameRenderState().lightmapRenderState
        if (light.needsUpdate) {
            val floor = (minOf(0.20f, light.skyFactor) + 0.68f * flare).coerceAtMost(1f)
            light.skyFactor += (floor - light.skyFactor) * maxOf(dark, flare)
            light.skyLightColor = Vector3f(light.skyLightColor).lerp(sealLightGold, maxOf(dark * 0.68f, flare * 0.92f))
        }
    }

    @JvmStatic @SubscribeEvent
    fun haze(event: ViewportEvent.ComputeFogColor) {
        if (aims.isEmpty() && activeStrikes.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val worldTick = level.gameTime.toDouble() + event.partialTick.toDouble()
        val (dark, rawFlare) = dominantAtmosphere(event.camera.position(), worldTick)
        if (dark <= 0.005 && rawFlare <= 0.005) return
        val flare = rawFlare * if (mc.options.hideLightningFlash().get()) 0.35 else 1.0
        val w = maxOf(dark, flare * 0.92)
        fun mix(day: Float, target: Double) = (day * (1.0 - w) + target * w).toFloat()
        event.red = mix(event.red, 0.075 + 0.84 * flare)
        event.green = mix(event.green, 0.080 + 0.78 * flare)
        event.blue = mix(event.blue, 0.115 + 0.66 * flare)
    }

    @JvmStatic @SubscribeEvent
    fun angles(event: ViewportEvent.ComputeCameraAngles) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (mc.cameraEntity !== player) return
        val scaleOpt = mc.options.screenEffectScale().get() * mc.options.damageTiltStrength().get()
        if (scaleOpt <= 0.001) return

        // Continuous seismic rumble during Act 3 swelling AND rolling wave shock as Act 4 wave sweeps past!
        val level = mc.level
        if (level != null && activeStrikes.isNotEmpty()) {
            val worldTick = level.gameTime.toDouble() + event.partialTick.toDouble()
            for (s in activeStrikes) {
                val q = worldTick - s.impactTick
                if (q in 0.0..SealShape.QUAKE_TICKS.toDouble()) {
                    val u = q / SealShape.QUAKE_TICKS
                    val dist = player.eyePosition.distanceTo(s.center)
                    val falloff = (1.0 - ((dist - (s.radius + 24.0)) / 150.0).coerceIn(0.0, 1.0)) * 0.75 + 0.25
                    val amp = scaleOpt * falloff * (0.45 + 1.45 * u) * (1.0 - ease((q - 13.5) / 2.5))
                    event.pitch += (amp * sin(worldTick * 2.7)).toFloat()
                    event.roll += (amp * 0.85 * sin(worldTick * 3.3 + 1.1)).toFloat()
                    event.yaw += (amp * 0.45 * sin(worldTick * 2.1 + 2.4)).toFloat()
                }
                val after = worldTick - s.eruptTick
                val waveDur = SealShape.waveDuration(s.radius)
                if (after in 0.0..(waveDur + 12.0)) {
                    val frontR = SealShape.waveFront(after, s.radius)
                    val horiz = kotlin.math.hypot(player.x - s.center.x, player.z - s.center.z)
                    val waveProx = exp(-kotlin.math.abs(horiz - frontR) / maxOf(7.0, s.radius * 0.28))
                    val tailFade = 1.0 - ease((after - waveDur) / 12.0)
                    val rumble = scaleOpt * tailFade * (0.32 + 1.95 * waveProx)
                    event.pitch += (rumble * sin(worldTick * 3.1)).toFloat()
                    event.roll += (rumble * 0.75 * sin(worldTick * 3.8 + 0.9)).toFloat()
                    event.yaw += (rumble * 0.35 * sin(worldTick * 2.4 + 2.0)).toFloat()
                }
            }
        }

        val active = kick ?: return
        val dist = player.eyePosition.distanceTo(active.center)
        val innerZone = active.radius * 2.0 + 36.0
        val falloff = (1.0 - ((dist - innerZone) / (220.0 - innerZone).coerceAtLeast(32.0)).coerceIn(0.0, 1.0)) * .75 + .25
        val t = active.age
        val power = falloff * active.strength * scaleOpt
        when (active.kind) {
            KickKind.TIER -> {
                event.pitch += (power * 1.1 * sin(32.0 * t) * exp(-13.0 * t)).toFloat()
            }
            KickKind.MAX_WAVE -> {
                val w = sin(24.0 * t) * exp(-7.5 * t)
                event.pitch += (power * 2.0 * w).toFloat()
                event.roll += (power * 1.1 * sin(36.0 * t) * exp(-8.0 * t)).toFloat()
            }
            KickKind.UNFOLD -> {
                // Majestic upward lift as the heavens unfold overhead.
                event.pitch -= (power * 1.75 * sin(20.0 * t) * exp(-7.2 * t)).toFloat()
            }
            KickKind.SHATTER -> {
                event.pitch += (power * 1.35 * sin(38.0 * t) * exp(-14.0 * t)).toFloat()
                event.roll += (power * 0.85 * sin(44.0 * t) * exp(-14.0 * t)).toFloat()
            }
            KickKind.SLAM -> {
                event.pitch += (power * 3.2 * sin(18.0 * t) * exp(-6.2 * t)).toFloat()
                event.roll += (power * 1.2 * sin(32.0 * t) * exp(-6.8 * t)).toFloat()
            }
            KickKind.QUAKE -> Unit
            KickKind.ERUPT -> {
                // Cataclysmic upward-blasting core detonation shock + long rolling seismic tremor!
                val blast = -sin(14.5 * t) * exp(-3.4 * t)
                val tremor = sin(41.0 * t) * exp(-4.2 * t)
                val roll = sin(23.0 * t) * exp(-3.8 * t)
                event.pitch += (power * (4.6 * blast + 1.35 * tremor)).toFloat()
                event.roll += (power * (2.1 * roll + 0.65 * tremor)).toFloat()
                event.yaw += (power * 0.85 * sin(31.0 * t) * exp(-4.6 * t)).toFloat()
            }
        }
    }

    @JvmStatic @SubscribeEvent
    fun field(event: ViewportEvent.ComputeFov) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (mc.cameraEntity !== player) return
        val aim = aims[player.id]
        val active = kick
        val zoom = when {
            aim != null -> -.042 * aim.charge
            active != null && active.kind == KickKind.MAX_WAVE && active.age < .45 -> {
                .048 * (1.0 - ease(active.age / .40))
            }
            active != null && active.kind == KickKind.UNFOLD && active.age < .48 -> {
                .056 * (1.0 - ease(active.age / .44))
            }
            active != null && active.kind == KickKind.SLAM && active.age < .80 -> {
                val t = active.age
                // Impact pulse followed by tight inward inhale right before core eruption!
                .065 * exp(-7.0 * t) - .065 * ease((t - 0.55) / 0.25)
            }
            active != null && active.kind == KickKind.ERUPT && active.age < 1.35 -> {
                val t = active.age
                .155 * active.strength * (1.0 - ease(t / .48)) * exp(-1.6 * t)
            }
            active != null && active.kind == KickKind.TIER && active.age < .22 -> {
                -.018 * (1.0 - ease(active.age / .20))
            }
            else -> return
        }
        val gain = mc.options.fovEffectScale().get() * mc.options.screenEffectScale().get()
        event.setFOV((event.getFOV() * (1.0 + zoom * gain)).toFloat())
    }

    @JvmStatic @SubscribeEvent
    fun input(event: InputEvent.InteractionKeyMappingTriggered) {
        if (!event.isUseItem) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (player.getItemInHand(event.hand).item !is SealStaff || player.isSpectator) return
        event.setSwingHand(false)
        event.isCanceled = true
        if (!player.isUsingItem) mc.gameMode?.useItem(player, event.hand)
    }

    @JvmStatic @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        val mc = Minecraft.getInstance()
        val maxKickAge = when (kick?.kind) {
            KickKind.TIER, KickKind.SHATTER -> .28
            KickKind.MAX_WAVE, KickKind.UNFOLD -> .55
            KickKind.SLAM, KickKind.QUAKE -> .90
            KickKind.ERUPT -> 1.45
            null -> .0
        }
        if (mc.level == null || (kick?.age ?: 0.0) > maxKickAge) kick = null
        if (mc.level == null) activeStrikes.clear()
        if (aims.isEmpty()) return
        for ((id, state) in aims.toMap()) {
            val player = state.player
            val elapsed = player.level().gameTime - state.since
            if (player.level() !== mc.level || player.isRemoved || !player.isAlive ||
                (player.useItem.item !is SealStaff && elapsed > 4)) {
                cancel(id)
            } else {
                state.update()
            }
        }
    }
}
