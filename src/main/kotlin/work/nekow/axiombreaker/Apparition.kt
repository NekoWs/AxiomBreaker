package work.nekow.axiombreaker

import com.google.common.reflect.TypeToken
import com.mojang.logging.LogUtils
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.resources.Identifier
import net.minecraft.util.context.ContextKey
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.neoforged.neoforge.client.renderstate.RegisterRenderStateModifiersEvent
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.monster.cubemob.AbstractCubeMob
import net.neoforged.neoforge.client.event.ClientTickEvent
import java.util.UUID
import java.util.WeakHashMap
import net.minecraft.util.ARGB
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent
import net.neoforged.neoforge.client.event.RenderLivingEvent
import net.neoforged.neoforge.client.event.ViewportEvent
import org.joml.Vector3f
import org.joml.Vector4f
import work.nekow.axiombreaker.glass.EclipseMotion as GlassMotion
import work.nekow.axiombreaker.glass.PrismMotion
import work.nekow.axiombreaker.starfire.StormLight
import work.nekow.particledrawing.api.procedural.ProceduralPlayback

@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object Apparition {
    private val logger = LogUtils.getLogger()
    private class Scene(val origin: Manifestation, val playback: ProceduralPlayback, val mire: Mire?) {
        fun time(partial: Double) = playback.age + if (playback.paused) .0 else partial
    }
    private val scenes = mutableListOf<Scene>()

    private val bodyId = ContextKey<Int>(Identifier.fromNamespaceAndPath("axiombreaker", "body_id"))
    private val split = ContextKey<Boolean>(Identifier.fromNamespaceAndPath("axiombreaker", "drowned_split"))
    private val erased = ContextKey<Boolean>(Identifier.fromNamespaceAndPath("axiombreaker", "erased_corpse"))
    // A slime may split again *after* playback stopped. Hold only the exact
    // server-confirmed UUIDs for the duration of their vanilla death animation.
    private val deaths = WeakHashMap<ClientLevel, MutableMap<UUID, Long>>()
    // The server can confirm a newly split slime before its spawn packet arrives.
    // Once tracked, bind the confirmation to that instance, never its respawn.
    private class Erasure(val level: ClientLevel, var body: LivingEntity?) {
        val expiresAt = level.gameTime + 32
        var sawDeath = body?.isDeadOrDying == true
    }
    private val erasures = mutableMapOf<UUID, Erasure>()

    @JvmStatic @SubscribeEvent
    fun modifiers(event: RegisterRenderStateModifiersEvent) {
        val type = object : TypeToken<EntityRenderer<Entity, EntityRenderState>>() {}
        event.registerEntityModifier<Entity, EntityRenderState>(type) { entity, state ->
            if (entity is LivingEntity && scenes.isNotEmpty()) state.setRenderData(bodyId, entity.id)
            if (entity is AbstractCubeMob && shattered(entity)) state.setRenderData(split, true)
            if (entity is LivingEntity && erasedCorpse(entity)) state.setRenderData(erased, true)
        }
    }

    @JvmStatic @SubscribeEvent
    fun spirit(event: RenderLivingEvent.Pre<*, *, *>) {
        val state = event.renderState
        if (state.getRenderData(split) == true && state.getRenderData(Spirit.key) == null) {
            event.isCanceled = true
        } else Spirit.submit(event)
    }

    fun confirm(packet: GazeDeaths) {
        val level = Minecraft.getInstance().level ?: return
        if (packet.erasesCorpse) {
            for (uuid in packet.victims) {
                val entity = level.getEntity(uuid) as? LivingEntity
                if (entity !is EnderDragon) erasures[uuid] = Erasure(level, entity)
            }
            return
        }
        val known = deaths.getOrPut(level) { mutableMapOf() }
        for (uuid in packet.victims) known[uuid] = level.gameTime + 32
        for (scene in scenes) scene.mire?.confirm(packet, scene.time(.0))
    }

    @JvmStatic @SubscribeEvent
    fun expire(event: ClientTickEvent.Post) {
        val level = Minecraft.getInstance().level
        erasures.entries.removeIf { (uuid, death) ->
            if (level !== death.level || death.expiresAt <= level.gameTime) return@removeIf true
            val entity = death.body ?: level.getEntity(uuid) as? LivingEntity ?: return@removeIf false
            if (entity.isRemoved || entity is EnderDragon || entity.level() !== level) return@removeIf true
            death.body = entity
            if (entity.isDeadOrDying) death.sawDeath = true
            death.sawDeath && entity.isAlive
        }
        if (level == null) return
        val known = deaths[level] ?: return
        known.values.removeIf { it <= level.gameTime }
        if (known.isEmpty()) deaths.remove(level)
    }

    fun shattered(entity: LivingEntity): Boolean {
        val level = entity.level() as? ClientLevel ?: return false
        return deaths[level]?.containsKey(entity.uuid) == true
    }

    fun erasedCorpse(entity: LivingEntity): Boolean {
        if (erasures.isEmpty() || !entity.isDeadOrDying || entity is EnderDragon) return false
        val death = erasures[entity.uuid] ?: return false
        if (death.level !== entity.level() || death.expiresAt <= death.level.gameTime) return false
        if (death.body != null && death.body !== entity) return false
        death.body = entity
        death.sawDeath = true
        return true
    }

    // Installed only by the optional comparison source set.
    var eclipsePreview: ((Manifestation, ProceduralPlayback) -> Unit)? = null

    fun begin(packet: Manifestation) {
        val world = Minecraft.getInstance().level ?: return
        if (packet.dismissed) {
            val original = packet.copy(dismissed = false)
            scenes.firstOrNull { it.origin == original }?.playback?.stop()
            return
        }
        if (packet.rite.tracked && scenes.any { it.origin == packet }) return
        val preview = eclipsePreview
        val mire = if (packet.rite == Rite.ABYSS) Mire(world, packet) else null
        val result = SpellScene.play(world, packet, includeEclipse = preview == null, mire = mire)
        val playback = result.playback
        if (playback == null) {
            logger.warn("PD declined AxiomBreaker scene at {} ({})", packet.center, result.rejection)
            return
        }
        val scene = Scene(packet, playback, mire)
        scenes.add(scene)
        playback.own { scenes.remove(scene) }
        if (!packet.rite.tracked) preview?.invoke(packet, playback)
    }

    // Use the deepest local eclipse. Turning around or starting another spell must
    // never bring the vanilla moon back halfway through totality.
    private fun Scene.night(eye: Vec3, partial: Double): Double {
        val t = time(partial)
        val umbra = if (origin.rite == Rite.STARFIRE) StormLight(t).eclipse
        else if (origin.rite == Rite.ABYSS) {
            (.33 * ease(t / 24) + .67 * ease((t - 19) / 44)) * (1 - ease((t - GazeTiming.RELEASE) / 34))
        } else ease((t - origin.rite.eclipseStart) / 44) * (1 - ease((t - SpellTiming.CLOSE - 4) / 37))
        return umbra * ease((128 - eye.distanceTo(origin.center)) / 40)
    }

    private fun dominant(eye: Vec3, partial: Double) = scenes.maxByOrNull { it.night(eye, partial) }

    // Collapse only a body still pinned at this exact destination. Removing the
    // anchor (including cancellation) restores the original model immediately.
    private fun Scene.compress(entry: EntityRenderState, compression: Double): Boolean {
        if (entry !is LivingEntityRenderState) return false
        val id = entry.getRenderData(bodyId) ?: return false
        val body = Minecraft.getInstance().level?.getEntity(id) as? LivingEntity ?: return false
        if (body is EnderDragon || !body.isAlive) return false
        val path = Stasis.path(body) ?: return false
        if (path.glass || path.moving || path.gazeOwner != null || path.to != origin.center.add(.0, origin.feetY, .0)) return false
        if (compression >= .995) return true
        entry.y += (origin.focus.y - entry.y) * compression
        entry.scale *= (1 - compression).toFloat()
        entry.shadowPieces.clear()
        entry.nameTag = null
        entry.leashStates = null
        entry.displayFireAnimation = false
        return false
    }

    @JvmStatic @SubscribeEvent
    fun sky(event: ExtractLevelRenderStateEvent) {
        val state = event.renderState
        if (erasures.isNotEmpty()) state.entityRenderStates.removeIf { it.getRenderData(erased) == true }
        if (scenes.isEmpty()) return
        val partial = event.deltaTracker.getGameTimeDeltaPartialTick(false).toDouble()
        val dominant = dominant(event.camera.position(), partial) ?: return
        val amount = dominant.night(event.camera.position(), partial).toFloat()
        val abyss = dominant.origin.rite == Rite.ABYSS
        val storm = if (dominant.origin.rite == Rite.STARFIRE) StormLight(dominant.time(partial)) else null
        for (scene in scenes) {
            if (scene.origin.rite == Rite.STARFIRE) continue
            val age = scene.time(partial)
            val mire = scene.mire
            if (mire == null) {
                if (!scene.origin.rite.glass && age > SpellTiming.CLOSE - 13 && age < SpellTiming.CLOSE) {
                    val compression = EclipseMotion(age).compression
                    state.entityRenderStates.removeIf { scene.compress(it, compression) }
                }
                continue
            }
            if (age < 9 || mire.bodies(age).isEmpty()) continue
            val pupil = mire.pupil(age)
            state.entityRenderStates.removeIf { entry ->
                val id = entry.getRenderData(bodyId)
                id != null && mire.hide(id, entry, age, pupil)
            }
        }
        if (amount <= 0f) return
        // Over the mire the updraft replaces the local rain and snow.
        if (abyss || storm != null) {
            val weight = ease((54 - event.camera.position().distanceTo(dominant.origin.center)) / 17)
            state.weatherRenderState.intensity *= (1 - weight * amount).toFloat()
        }
        val sky = state.skyRenderState
        val glass = dominant.origin.rite.glass
        val edict = if (abyss || glass || storm != null) null else EclipseMotion(dominant.time(partial))
        val hush = edict?.still?.toFloat() ?: 0f
        if (sky.skybox == DimensionType.Skybox.OVERWORLD) {
            // In 26.3 only the vanilla sun and moon share this alpha. Stars are independent.
            val visibility = 1f - (amount * 1.65f).coerceAtMost(1f)
            sky.rainBrightness *= visibility
            sky.sunriseAndSunsetColor = Vector4f(sky.sunriseAndSunsetColor).mul(1f, 1f, 1f, visibility)
            val skyTint = when {
                storm != null -> Vector3f(.021f, .025f, .084f)
                    .lerp(Vector3f(.104f, .027f, .073f), storm.heat.toFloat())
                    .mul((1 - storm.black - .83 * storm.vacuum).toFloat())
                    .lerp(Vector3f(.76f, .86f, 1f), storm.flare.toFloat())
                abyss -> trench
                glass -> glassNight
                else -> midnight
            }
            val stars = when {
                storm != null -> (.49 * storm.vacuum).toFloat()
                abyss -> .04f
                glass -> .57f
                else -> .36f * (1 - hush)
            }
            sky.skyColor = Vector3f(sky.skyColor).lerp(skyTint, amount)
            sky.starBrightness += (stars - sky.starBrightness) * amount
            val clouds = if (storm != null) 0 else ARGB.color((.12f * ARGB.alpha(state.cloudColor)).toInt(),
                if (abyss || glass) 0x283261 else 0x43323b)
            state.cloudColor = ARGB.srgbLerp(amount, state.cloudColor, clouds)
        }
        // Vanilla refreshes the light map once a tick. Tint only the newly extracted
        // values, leaving block light, night vision and the actual world clock intact.
        val light = Minecraft.getInstance().gameRenderer.gameRenderState().lightmapRenderState
        if (light.needsUpdate) {
            if (storm != null) {
                val tint = Vector3f(glassLight).lerp(amber, storm.heat.toFloat())
                    .lerp(Vector3f(1f, 1f, 1f), storm.flare.toFloat())
                val fill = (.14 + .17 * storm.heat - .13 * storm.black - .08 * storm.vacuum + .81 * storm.flare).toFloat()
                light.skyFactor += (fill - light.skyFactor) * amount
                light.skyLightColor = Vector3f(light.skyLightColor).lerp(tint, amount)
            } else if (abyss) {
                val t = dominant.time(partial)
                fun pulse(tick: Int, width: Int) = 1 - ease(kotlin.math.abs(t - tick) / width)
                val shock = .28 * pulse(GazeTiming.FIX, 5) + .41 * pulse(GazeTiming.SECOND_FALL + 2, 6)
                val drain = pulse(GazeTiming.DRAIN, 9)
                val white = stare(t)
                val tint = Vector3f(brine).lerp(amber, (.21 * ease((t - 128) / 54) + shock + .69 * drain).toFloat())
                    .lerp(bone, white.toFloat())
                val floor = .068f + (.34 * shock + .14 * drain + .32 * white).toFloat()
                light.skyFactor += (floor - light.skyFactor) * amount
                light.skyLightColor = Vector3f(light.skyLightColor).lerp(tint, amount)
            } else if (glass) {
                light.skyFactor += (minOf(.21f, light.skyFactor) - light.skyFactor) * amount
                light.skyLightColor = Vector3f(light.skyLightColor).lerp(glassLight, amount)
            } else if (edict != null) {
                val glint = (.17 * edict.cutHit + .11 * edict.foldHit + .36 * edict.blaze).toFloat()
                val floor = minOf(.20f - .125f * hush, light.skyFactor) + glint
                light.skyFactor += (floor - light.skyFactor) * amount
                val tint = Vector3f(starlight).lerp(bone, (glint * 2.5f).coerceAtMost(1f))
                light.skyLightColor = Vector3f(light.skyLightColor).lerp(tint, amount)
            }
        }
        // Keep the captive readable against the dark sky. Only the visual light
        // sample at the focus changes, never the blocks or the entity's metadata.
        for (scene in scenes) {
            val time = scene.time(partial)
            if (scene.origin.rite == Rite.STARFIRE) {
                val fire = StormLight(time)
                val intensity = (fire.heat * 18 + fire.flare * 22) * scene.night(event.camera.position(), partial)
                for (entity in state.entityRenderStates) {
                    val d = scene.origin.center.distanceToSqr(entity.x, entity.y - 4, entity.z)
                    val glow = (intensity * (1 - d / 324)).toInt().coerceAtMost(15)
                    if (glow > LightCoordsUtil.block(entity.lightCoords))
                        entity.lightCoords = LightCoordsUtil.withBlock(entity.lightCoords, glow)
                }
                continue
            }
            if (scene.origin.rite == Rite.ABYSS) {
                val strength = scene.night(event.camera.position(), partial)
                val glow = stare(time) + (1 - ease(kotlin.math.abs(time - 207) / 59))
                val center = scene.origin.center
                for (entity in state.entityRenderStates) {
                    val dx = entity.x - center.x
                    val dz = entity.z - center.z
                    if (kotlin.math.abs(entity.y - center.y) > 14 || dx * dx + dz * dz > 324) continue
                    val id = entity.getRenderData(bodyId) ?: continue
                    if (scene.mire?.holds(id) != true) continue
                    val watched = 1 - ease(kotlin.math.sqrt(dx * dx + dz * dz) / 6)
                    val block = ((11 + 4 * watched + 3 * glow) * strength).toInt().coerceAtMost(15)
                    if (block > LightCoordsUtil.block(entity.lightCoords)) {
                        entity.lightCoords = LightCoordsUtil.withBlock(entity.lightCoords, block)
                    }
                }
                continue
            }
            if (time >= SpellTiming.CLOSE + 10) continue
            val focus = scene.origin.focus
            val glint = if (scene.origin.rite.glass) {
                with(GlassMotion(time)) { maxOf(cutHit, foldHit, flash, PrismMotion.passImpulse(time)) }
            } else with(EclipseMotion(time)) { maxOf(cutHit, foldHit, flash) }
            val intensity = (11 + 4 * glint) * amount * (1 - ease((time - SpellTiming.CLOSE) / 10))
            for (entity in state.entityRenderStates) {
                val d2 = focus.distanceToSqr(entity.x, entity.y + 1.0, entity.z)
                if (d2 >= 36.0) continue
                val block = (intensity * (1 - d2 / 36.0) + .5).toInt()
                if (block > LightCoordsUtil.block(entity.lightCoords)) {
                    entity.lightCoords = LightCoordsUtil.withBlock(entity.lightCoords, block)
                }
            }
        }
    }

    private val glassNight = Vector3f(.012f, .018f, .064f)
    private val glassLight = Vector3f(.55f, .68f, 1f)
    private val midnight = Vector3f(.016f, .012f, .025f)
    private val starlight = Vector3f(.85f, .69f, .57f)
    private val trench = Vector3f(.004f, .012f, .013f)
    private val brine = Vector3f(.51f, .73f, .65f)
    private fun stare(t: Double) = ease((t - GazeTiming.DILATE) / (GazeTiming.STARE - GazeTiming.DILATE)) *
        (1 - ease((t - GazeTiming.VERDICT) / 3))

    private val bone = Vector3f(1f, .92f, .71f)
    private val amber = Vector3f(1f, .61f, .29f)

    @JvmStatic @SubscribeEvent
    fun haze(event: ViewportEvent.ComputeFogColor) {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val partial = event.partialTick.toDouble()
        val scene = dominant(event.camera.position(), partial) ?: return
        val delta = scene.origin.center.subtract(player.position())
        val facing = (player.lookAngle.dot(delta.normalize()) * 1.5).coerceIn(0.0, 1.0)
        val power = facing * ease((94 - delta.length()) / 42)
        val time = scene.time(partial)
        if (scene.origin.rite == Rite.ABYSS) {
            val dark = scene.night(event.camera.position(), partial)
            val drain = power * (1 - ease(kotlin.math.abs(time - GazeTiming.DRAIN) / 8))
            val white = power * stare(time)
            fun tint(day: Float, shade: Double) = (day * (1 - dark) + shade * dark).toFloat()
            event.red = tint(event.red, .026 + .10 * drain + .14 * white)
            event.green = tint(event.green, .061 + .017 * drain + .10 * white)
            event.blue = tint(event.blue, .065 + .063 * white)
            return
        }
        val darkness = scene.night(event.camera.position(), partial)
        if (scene.origin.rite == Rite.STARFIRE) {
            val fire = StormLight(time)
            val rim = fire.heat * power
            val shade = 1 - .96 * fire.black - .76 * fire.vacuum
            fun tint(day: Float, base: Double, hot: Double, flash: Double) = (day * (1 - darkness) +
                darkness * ((base + hot * rim) * shade + flash * fire.flare * power)).toFloat()
            event.red = tint(event.red, .047, .22, .68)
            event.green = tint(event.green, .053, .065, .76)
            event.blue = tint(event.blue, .14, .048, .83)
            return
        }
        if (scene.origin.rite.glass) {
            glassHaze(event, time, power, darkness, scene.origin.pixel)
            return
        }
        if (darkness <= .0) return
        val motion = EclipseMotion(time)
        val rim = power * motion.sun * (1 - motion.clasp)
        val gold = power * motion.cutHit
        val burn = power * motion.foldHit
        val pearl = power * motion.blaze
        // The horizon briefly catches the color of each impact. Snuff out the
        // last reflected light as the sphere shrinks down to a single point.
        fun dusk(day: Float, hue: Double) =
            (day * (1 - darkness) + hue * darkness * (1 - .76 * motion.still)).toFloat()
        event.red = dusk(event.red, .071 + .086 * rim + .25 * gold + .17 * burn + .38 * pearl)
        event.green = dusk(event.green, .048 + .043 * rim + .16 * gold + .046 * burn + .31 * pearl)
        event.blue = dusk(event.blue, .065 + .014 * rim + .075 * gold + .016 * burn + .21 * pearl)
    }

    private fun glassHaze(event: ViewportEvent.ComputeFogColor, time: Double, power: Double, darkness: Double, pixel: Boolean) {
        val weight = ease((time - 2) / 18) * (1 - ease((time - SpellTiming.CLOSE - 4) / 39)) * power
        val dawn = ease((time - 33) / 40) * (1 - ease((time - 96) / 12))
        val hush = 1 - ease((time - 23) / 26) + ease((time - 94) / 15) * (1 - ease((time - SpellTiming.CLOSE + 1) / 17))
        val violet = ease((time - SpellTiming.FOLD + 3) / 7) * (1 - ease((time - SpellTiming.CLOSE + 1) / 7))
        if (pixel) {
            event.red = (event.red * (1 - weight) + (.31 + .32 * dawn - .23 * hush + .21 * violet) * weight).toFloat()
            event.green = (event.green * (1 - weight) + (.46 + .18 * dawn - .35 * hush) * weight).toFloat()
            event.blue = (event.blue * (1 - weight) + (.74 + .03 * dawn - .51 * hush + .28 * violet) * weight).toFloat()
        } else {
            event.red = (event.red * (1 - weight) + (.37 + .18 * dawn - .28 * hush + .14 * violet) * weight).toFloat()
            event.green = (event.green * (1 - weight) + (.51 + .11 * dawn - .40 * hush) * weight).toFloat()
            event.blue = (event.blue * (1 - weight) + (.75 + .06 * dawn - .51 * hush + .20 * violet) * weight).toFloat()
        }
        if (darkness <= .0) return
        val motion = GlassMotion(time)
        val gold = .48 * power * motion.cutHit
        val blue = power * motion.foldHit
        val pearl = power * motion.flash
        // A reflected wash along the horizon on each hit, never a full-screen flash.
        fun dusk(day: Float, hue: Double) = (day * (1 - darkness) + hue * darkness).toFloat()
        event.red = dusk(event.red, .056 + .17 * gold + .018 * blue + .24 * pearl)
        event.green = dusk(event.green, .067 + .09 * gold + .13 * blue + .25 * pearl)
        event.blue = dusk(event.blue, .145 + .04 * gold + .23 * blue + .28 * pearl)
    }
}
