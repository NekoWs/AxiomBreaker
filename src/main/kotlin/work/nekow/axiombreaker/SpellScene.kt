package work.nekow.axiombreaker

import com.mojang.logging.LogUtils
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.glass.Descent as GlassDescent
import work.nekow.axiombreaker.glass.Firmament as GlassFirmament
import work.nekow.axiombreaker.glass.Prism
import work.nekow.axiombreaker.glass.Rupture as GlassRupture
import work.nekow.axiombreaker.starfire.StormScene
import work.nekow.particledrawing.api.ClientParticleTerrain
import work.nekow.particledrawing.api.ParticleTerrainSnapshot
import work.nekow.particledrawing.api.procedural.*
import work.nekow.particledrawing.api.procedural.ProceduralPriority.*
import work.nekow.particledrawing.math.ResourceId
import work.nekow.particledrawing.math.Vec3 as EffectVec
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

internal enum class Field(val pitch: Double, private val glassPitch: Double = pitch) {
    SKY(.72), ECLIPSE(.50), IRIS(.305, .245), STONE(.185), WAVE(.205), SEAL(.33);

    fun pitch(glass: Boolean) = if (glass) glassPitch else pitch
}

internal class StageGround(private val terrain: ParticleTerrainSnapshot) : GroundSurface {
    override fun peak(radius: Double) = terrain.peak(radius).y

    override fun floorAt(local: Vec3, radius: Double, bottom: Double, feather: Double): Double {
        // PD requires a finite baseline. An empty footprint must still be distinguishable from a floor at zero.
        val hit = terrain.floorAt(local.effectVec(), radius, if (bottom.isFinite()) bottom else -64.0, feather)
        return if (hit.complete && hit.hasSurface) hit.y else bottom
    }

    companion object {
        fun capture(level: ClientLevel, origin: Manifestation, yaw: Double): GroundSurface {
            return try {
                StageGround(ClientParticleTerrain.snapshot(level, origin.center.effectVec(), yaw, 21, 32, 24))
            } catch (limit: IllegalArgumentException) {
                LogUtils.getLogger().warn("PD terrain snapshot rejected at {}, using block profile", origin.center, limit)
                GroundProfile(level, origin)
            }
        }
    }
}

/** A single PD playback owns every layer of a cast, including the fog lifetime. */
internal class SpellScene private constructor(
    private val level: ClientLevel,
    private val origin: Manifestation,
    terrain: GroundSurface,
    includeEclipse: Boolean,
    tier: Int,
) {
    private val frames = EdictFrames(origin, terrain, includeEclipse, tier)
    private val captureZone = AABB.ofSize(origin.center, 38.0, 32.0 + origin.feetY * 2, 38.0)
    private val destination = origin.center.add(.0, origin.feetY, .0)
    private var lastQuery = Long.MIN_VALUE
    private var inFlight = emptyList<LivingEntity>()
    private var crownHeight = .0

    // Only read synchronized anchors during frame extraction. Deferred drawing uses local snapshots.
    private fun traces(age: Double, crowded: Boolean): List<Tether> {
        if (age !in (SpellTiming.FIRST_TRANSFER - SpellTiming.SCAN - 2.0)..SpellTiming.LAST_TRANSFER + 2.0) return emptyList()
        val now = level.gameTime
        if (lastQuery != now) {
            lastQuery = now
            inFlight = level.getEntitiesOfClass(LivingEntity::class.java, captureZone) {
                val path = Stasis.path(it)
                path != null && path.moving && path.glass == origin.rite.glass && path.to == destination
            }.sortedBy { it.id }.take(if (crowded) 2 else 5)
            if (crownHeight == .0 && age <= SpellTiming.LAST_TRANSFER && inFlight.isNotEmpty()) {
                crownHeight = origin.feetY + maxOf(2.35, inFlight.first().bbHeight.toDouble().coerceAtMost(8.0) + .45)
            }
        }
        val forward = origin.forward
        return inFlight.mapNotNull { entity ->
            val path = Stasis.path(entity) ?: return@mapNotNull null
            if (!path.moving || path.glass != origin.rite.glass || path.to != destination) return@mapNotNull null
            val p = path.from.subtract(origin.center)
            val local = Vec3(p.x * forward.z - p.z * forward.x, p.y, p.dot(forward))
            val elapsed = now - path.launch + (age - kotlin.math.floor(age)) - 1
            Tether(LiftPath(local, Vec3(.0, origin.feetY, .0), duration = path.duration), elapsed,
                entity.bbWidth.toDouble().coerceIn(.4, 5.0), entity.bbHeight.toDouble().coerceIn(.5, 8.0))
        }
    }

    private fun draw(stage: ProceduralFrame) {
        val count = ClientProceduralScenes.activeCount("axiombreaker")
        val lifts = traces(stage.age, count >= 3)
        frames.draw(stage, count, lifts, crownHeight)
    }

    companion object {
        private val effect = ResourceId("axiombreaker", "manifestation")
        private val unit = EffectVec(1.0, 1.0, 1.0)
        // Leave room in the shared namespace for later casts and their independent points.
        private val pointCaps = intArrayOf(17_000, 10_000, 7_800, 7_000)
        private var nextInstance = 0L

        fun play(level: ClientLevel, origin: Manifestation, includeEclipse: Boolean, mire: Mire?): ProceduralPlayResult {
            val start = minOf(origin.startedAt ?: level.gameTime, level.gameTime)
            val serial = ++nextInstance
            val yaw = atan2(origin.forward.x, origin.forward.z).toFloat().toDouble()
            val ground = StageGround.capture(level, origin, yaw)
            val tier = (ClientProceduralScenes.activeCount("axiombreaker") + 1).coerceAtMost(pointCaps.size)
            val storm = origin.rite == Rite.STARFIRE
            val draw: ProceduralFrameDraw = if (storm) {
                val cyclone = StormScene(level, origin, SealFloor(ground, ground.peak(18.0)))
                ProceduralFrameDraw(cyclone::draw)
            } else if (origin.rite == Rite.ABYSS) {
                val gaze = GazeScene(level, origin, SealFloor(ground, ground.peak(18.0)), requireNotNull(mire))
                ProceduralFrameDraw(gaze::draw)
            } else {
                ProceduralFrameDraw(SpellScene(level, origin, ground, includeEclipse, tier)::draw)
            }
            // A solitary gaze spends more on the near cornea and the horizon.
            // GazeScene re-evaluates density every frame when casts overlap.
            val abyss = origin.rite == Rite.ABYSS
            val limits = if (storm) ProceduralLimits(layers = 10, points = 23_000, vertices = 218_000,
                triangles = 48_000, temporaryBytes = 16 * 1024 * 1024)
            else ProceduralLimits(layers = if (abyss) 10 else 8, points = pointCaps[tier - 1],
                vertices = if (abyss) 201_000 else 110_000, triangles = if (abyss) 51_000 else 24_000,
                gridCandidates = 360_000, temporaryBytes = 16 * 1024 * 1024)
            val clip = ProceduralClip(effect, serial.toString(), origin.center.effectVec(), start xor serial, origin.rite.duration, start)
            return ClientProceduralScenes.play(clip, limits) { frame ->
                frame.local(EffectVec.ZERO, yaw, .0, unit, draw)
            }
        }
    }
}

/** Geometry consumes a snapshot of the synchronized lifts. No live world reads
 * or global style switches when different staffs share a frame. */
internal class EdictFrames(
    private val origin: Manifestation, terrain: GroundSurface,
    private val includeEclipse: Boolean, private val tier: Int,
) {
    private val glass = origin.rite.glass
    private val prism = if (glass) Prism(origin, terrain) else null
    private val stones = Monoliths(terrain, glass)
    private val sealFloor = SealFloor(terrain, origin.rise)
    private val sealScale = origin.sealScale(terrain)
    private val focus = EffectVec(0.0, origin.focusY, 0.0)
    private val sky = EffectVec(0.0, origin.skyY, SolarEclipse.DEPTH)

    fun draw(stage: ProceduralFrame, count: Int, lifts: List<Tether>, crownHeight: Double) {
        val age = stage.age
        // Keep a later cast inside its point allowance even when an older one ends.
        val spacing = if (origin.pixel) sqrt(maxOf(tier, count).toDouble()) else 1.0
        val crowded = count >= 3
        fun ProceduralFrame.paint(
            id: String, field: Field, priority: ProceduralPriority, ratio: Double = .71,
            jitter: Double = .054, pass: ProceduralStyle = solid, opacity: Double = 1.0, draw: (CanvasMesh) -> Unit
        ) {
            val base = if (opacity < 1.0) fading else pass
            val style = if (!origin.pixel || field == Field.SEAL) base else {
                val plane = if (field == Field.WAVE) ProceduralGridPlane.LOCAL_XZ else ProceduralGridPlane.VIEW
                base.copy(grid = ProceduralGrid(field.pitch(glass) * spacing, ratio, plane, jitter))
            }
            val eye = cameraLocal
            layer(id, style, priority) { draw(CanvasMesh(it, origin.pixel, field, age, spacing, crowded, eye, glass, opacity)) }
        }

        if (age < SpellTiming.CLOSE) {
            stage.paint("seal", Field.SEAL, BODY) { GroundSeal(it, age, sealFloor, sealScale, lifts).render(crownHeight) }
        }
        if (age < SpellTiming.CLOSE + 4) {
            stage.paint("stones", Field.STONE, OUTLINE, .67) { stones.render(it, age, lifts, stage.cameraLocal) }
        }
        if (age in SpellTiming.CLOSE.toDouble()..SpellTiming.CLOSE + 21.0) {
            stage.paint("wave", Field.WAVE, BODY) {
                if (glass) GlassRupture(it).afterimage(age - SpellTiming.CLOSE, sealFloor)
                else Rupture(it).afterimage(age - SpellTiming.CLOSE, sealFloor)
            }
        }
        if (prism != null && age > SpellTiming.LIFT) {
            val camera = stage.cameraLocal
            stage.paint("prism", Field.IRIS, BODY, .72, pass = fading) {
                prism.render(it, age, hypot(camera.x, camera.z))
            }
        }
        if (age in SpellTiming.LIFT.toDouble()..SpellTiming.CLOSE + 18.0) {
            val camera = stage.cameraLocal
            val distance = hypot(camera.x, camera.z)
            stage.local(focus, .0, .0, vertical) { iris ->
                if (glass) {
                    val ratio = .72 - .19 * ease((age - SpellTiming.CLOSE) / 3)
                    iris.paint("iris", Field.IRIS, BODY, ratio) { GlassRupture(it).render(age, distance) }
                } else {
                    // Close the gaps between square samples while the void occludes the captive.
                    val void = ease((age - SpellTiming.FOLD + 4) / 4) * (1 - ease((age - SpellTiming.CLOSE + 10) / 6))
                    val ratio = .88 + .24 * void - .20 * ease((age - SpellTiming.CLOSE) / 3)
                    iris.paint("iris", Field.IRIS, BODY, ratio, .054 * (1 - void)) { Rupture(it).render(age, distance) }
                }
            }
            if (age in SpellTiming.CLOSE - 6.0..SpellTiming.CLOSE + 13.0) {
                stage.paint("descent", Field.IRIS, BODY, .85) {
                    if (glass) GlassDescent(it).render(age, origin.skyY, origin.focusY, sealFloor, distance)
                    else Descent(it).render(age, origin.skyY, origin.focusY, sealFloor, distance)
                }
            }
            val lit = if (glass) {
                age in SpellTiming.CUT - 3.0..SpellTiming.CUT + 5.0 ||
                    age in SpellTiming.FOLD - 3.0..SpellTiming.FOLD + 17.5 ||
                    age in SpellTiming.CLOSE - 6.0..SpellTiming.CLOSE + 7.0
            } else age <= SpellTiming.CLOSE + 10.0
            if (!origin.pixel && lit) {
                stage.paint("impact", Field.IRIS, DETAIL, pass = glow) {
                    if (glass) GlassDescent(it).light(age, origin.skyY, origin.focusY, sealFloor, distance)
                    else Descent(it).light(age, origin.skyY, origin.focusY, sealFloor, distance)
                }
            }
        }
        stage.local(sky, .0, SolarEclipse.PITCH, unit) { vault ->
            if (age in 2.0..68.0) {
                vault.paint("firmament", Field.SKY, BODY, .59) {
                    if (glass) GlassFirmament.render(it, age) else Firmament.render(it, age)
                }
            }
            if (includeEclipse) {
                val sun = origin.rite.eclipse(age) ?: return@local
                if (origin.pixel) {
                    vault.paint("shadow", Field.ECLIPSE, BODY, 1.16, .0, opacity = sun.opacity, draw = sun::shadow)
                    vault.paint("rim", Field.ECLIPSE, OUTLINE, .76, .025, opacity = sun.opacity, draw = sun::rim)
                } else {
                    vault.paint("body", Field.ECLIPSE, BODY, opacity = sun.opacity, draw = sun::render)
                    vault.paint("corona", Field.ECLIPSE, DETAIL, pass = glow, draw = sun::light)
                }
            }
        }
    }

    private companion object {
        private val solid = ProceduralStyle()
        private val fading = ProceduralStyle(pass = ProceduralPass.ALPHA)
        private val glow = ProceduralStyle(pass = ProceduralPass.ADDITIVE)
        private val unit = EffectVec(1.0, 1.0, 1.0)
        private val vertical = EffectVec(1.0, Manifestation.VERTICAL_SCALE, 1.0)
    }
}
