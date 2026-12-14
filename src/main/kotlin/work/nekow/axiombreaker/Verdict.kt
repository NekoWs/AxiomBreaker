package work.nekow.axiombreaker

import java.util.UUID
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.stats.Stats
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart
import net.minecraft.world.entity.monster.cubemob.AbstractCubeMob
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.event.entity.living.MobSplitEvent
import net.neoforged.neoforge.network.PacketDistributor
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import work.nekow.axiombreaker.StormTiming as Storm
import work.nekow.axiombreaker.SpellTiming.CLOSE
import work.nekow.axiombreaker.SpellTiming.CUT
import work.nekow.axiombreaker.SpellTiming.END
import work.nekow.axiombreaker.SpellTiming.FOLD
import work.nekow.axiombreaker.SpellTiming.GATE
import work.nekow.axiombreaker.SpellTiming.LIFT
import work.nekow.axiombreaker.SpellTiming.WAVE_END
import work.nekow.axiombreaker.glass.Omens as GlassOmens

internal class Verdict(private val caster: ServerPlayer, private val center: Vec3, target: LivingEntity?, rite: Rite = Rite.DECREE) {
    private companion object {
        // Vanilla death takes 20 ticks. Allow for the caster ticking before the dying mob.
        const val SPLIT_TIMEOUT = 22
        const val FINISH_DAMAGE = 2.0
    }

    private val level = caster.level()
    private val start = level.gameTime
    val blocksCast get() = level.gameTime - start < scene.rite.duration
    private val paused = mutableMapOf<Entity, Stasis>()
    private val falling = mutableSetOf<LivingEntity>()
    private val source = level.damageSources().indirectMagic(caster, caster)
    private var nextTransfer = SpellTiming.FIRST_TRANSFER
    private val struck = mutableSetOf<Int>()
    private val splitting = mutableMapOf<AbstractCubeMob, List<LivingEntity>>()
    private var splitDeadline = 0L
    private val forward = center.subtract(caster.position()).let {
        if (it.horizontalDistanceSqr() < .01) Vec3.directionFromRotation(0f, caster.yRot)
        else Vec3(it.x, 0.0, it.z).normalize()
    }
    private val chant = if (rite.glass) Voices.glass else Voices.decree
    private val omens: EdictOmens get() = when (scene.rite) {
        Rite.GLASS -> GlassOmens.original
        Rite.GLASS_PIXEL -> GlassOmens.pixelated
        Rite.DECREE -> Omens.original
        Rite.PIXEL -> Omens.pixelated
        Rite.ABYSS, Rite.STARFIRE -> error("Not an edict")
    }
    private val scene: Manifestation
    private val audience = mutableSetOf<ServerPlayer>()
    private val region: AABB
    private val sealScale: Double
    private var last = 0

    init {
        region = AABB.ofSize(center, 36.1, 28.1, 36.1)
        if (rite == Rite.STARFIRE) {
            scene = Manifestation(center, forward, rite = rite, startedAt = start, casterId = caster.id)
            sealScale = 1.0
        } else if (rite == Rite.ABYSS) {
            val mark = target?.boundingBox?.center ?: center.add(.0, .35, .0)
            scene = Manifestation(center, forward, rite = rite, startedAt = start, gazeAt = mark, casterId = caster.id)
            sealScale = 1.0
            if (target != null && !Stasis.held(target) && canStrike(target)) paused[target] = Stasis(target, caster.id)
        } else {
            val ground = GroundProfile(level, Manifestation(center, forward))
            scene = Manifestation.aboveGround(center, forward, ground, rite).copy(startedAt = start)
            sealScale = scene.sealScale(ground)
            capture(0, target)
        }
        shareScene()
        when (rite) {
            Rite.STARFIRE -> sound(Voices.uplift.get())
            Rite.ABYSS -> sound(Voices.whispers.get())
            else -> {
                sound(chant.edict.get())
                omens.seal(level, scene, sealScale)
            }
        }
    }

    // Late observers need the original clock. Re-entering after a dimension
    // change needs a fresh playback.
    private fun shareScene() {
        audience.removeIf { it.level() !== level || !it.connection.isAcceptingMessages }
        for (viewer in level.players()) {
            if (viewer.position().distanceToSqr(center) > 128 * 128) continue
            if (audience.add(viewer)) PacketDistributor.sendToPlayer(viewer, scene)
        }
    }

    private fun sound(voice: SoundEvent, at: Vec3 = center) {
        level.playSound(null, at.x, at.y, at.z, voice, SoundSource.PLAYERS, 1f, 1f)
    }

    fun advance(): Boolean {
        if (caster.level() !== level) return false
        val age = (level.gameTime - start).toInt()
        if (age == last) return true
        last = age
        if (scene.rite == Rite.ABYSS) return advanceGaze(age)
        if (scene.rite == Rite.STARFIRE) return advanceStorm(age)
        when (age) {
            GATE -> {
                sound(chant.horizon.get())
                omens.ascent(level, scene)
            }
            LIFT -> {
                sound(chant.gaze.get())
                omens.focus(level, scene)
            }
            CUT -> {
                sound(chant.sentence.get(), scene.focus)
                omens.unwrite(level, scene)
            }
            FOLD -> omens.invert(level, scene)
            CLOSE -> {
                sound(chant.silence.get(), scene.focus)
                omens.collapse(level, scene, sealScale)
            }
        }
        if (age < CLOSE) {
            capture(age)
            if (age <= SpellTiming.LAST_TRANSFER) gather(age)
        }
        if (age == CUT || age == FOLD || age in CLOSE..WAVE_END) strike(age)
        if (age == CLOSE) {
            for ((entity, lock) in paused) {
                if (lock.transferred && entity is LivingEntity && entity.isAlive && entity.level() === level) {
                    falling.add(entity)
                }
                lock.release()
            }
            paused.clear()
        }
        if (age > CLOSE) lower(age)
        return age < WAVE_END || (age < END - 1 && falling.isNotEmpty()) ||
            (splitting.isNotEmpty() && level.gameTime < splitDeadline)
    }

    private fun advanceStorm(age: Int): Boolean {
        if (age >= Storm.END) return splitting.isNotEmpty() && level.gameTime < splitDeadline
        shareScene()
        when (age) {
            Storm.TEMPEST -> sound(Voices.tempest.get())
            Storm.CORE -> sound(Voices.collapse.get(), center.add(.0, Storm.CORE_Y, .0))
            Storm.NOVA -> sound(Voices.nova.get(), center.add(.0, Storm.CORE_Y, .0))
            Storm.ECHO -> sound(Voices.echo.get(), center.add(.0, Storm.CORE_Y, .0))
        }
        // Leave the interval between waves ballistic. Don't let vanilla fall
        // damage steal the finishing hit from the returning shock front.
        if (age >= Storm.NOVA) falling.removeIf { entity ->
            if (!entity.isAlive || entity.level() !== level || entity.onGround() ||
                Stasis.held(entity) || !inField(entity)) return@removeIf true
            entity.resetFallDistance()
            false
        }
        if (age < 12 || age > Storm.ECHO + Storm.WAVE_TICKS) return true
        val echo = age >= Storm.ECHO
        val elapsed = age - if (echo) Storm.ECHO else Storm.NOVA
        val wave = elapsed in 0..Storm.WAVE_TICKS
        val collision = age == Storm.FIRST || age == Storm.SECOND || age == Storm.THIRD
        if (!wave && age in Storm.NOVA until Storm.RETURN) return true
        if (elapsed == 0) struck.clear()
        for (entity in level.getEntitiesOfClass(LivingEntity::class.java, region)) {
            if (Stasis.held(entity) || !inField(entity) || !canStrike(entity)) continue
            val delta = entity.position().subtract(center)
            val r = delta.horizontalDistance()
            if (wave) {
                if (r > Storm.radius(elapsed.toDouble(), echo) || !struck.add(entity.id)) continue
                hit(entity, if (echo) FINISH_DAMAGE else .52)
            } else if (collision) hit(entity, .12)
            if (!entity.isAlive || entity.isPassenger || entity is EnderDragon) continue
            // Vanilla movement and collision resolve the wind. No saved flight,
            // gravity or AI flags need restoring if the cast is interrupted.
            val angle = entity.id * 2.39996
            val x = if (r < .05) cos(angle) else delta.x / r
            val z = if (r < .05) sin(angle) else delta.z / r
            val returning = age >= Storm.RETURN
            val close = if (returning) 1.0 else ease((age - Storm.INHALE) / 34.0)
            val wind = ease((age - 12) / 48.0)
            val orbit = (3.6 + 1.7 * sin(age * .05 + angle)) * (1 - close)
            val radial = if (wave) (if (echo) .56 else .86)
                else ((orbit - r) * .105).coerceIn(if (returning) -.91 else -.46, .25) * wind
            val swirl = if (wave) .0 else (.22 + .29 * ease((age - 58) / 120.0)) *
                wind * (1 - .84 * close) * r.coerceAtMost(1.0)
            val height = (2.9 + 2.1 * sin(age * .073 + angle)) * (1 - close) + (Storm.CORE_Y - 1) * close
            val dy = when {
                entity is ServerPlayer -> entity.deltaMovement.y
                wave -> if (echo) .14 else .07
                else -> ((height - delta.y) * .14).coerceIn(-.48, .46) * wind
            }
            val flow = Vec3(x * radial - z * swirl, dy, z * radial + x * swirl)
            entity.deltaMovement = if (wave) flow else entity.deltaMovement.lerp(flow, .56)
            if (entity !is ServerPlayer) {
                entity.resetFallDistance()
                if (wave) falling.add(entity)
            }
            entity.needsSync = true
            if (entity is ServerPlayer) entity.connection.send(ClientboundSetEntityMotionPacket(entity))
        }
        return true
    }

    // Freeze objects in flight along with the rain. Ground loot and lodged
    // arrows keep their vanilla lifetime. Release restores the saved velocity.
    private fun airborne(entity: Entity): Boolean {
        if (entity.onGround() || entity.deltaMovement.lengthSqr() < 1e-6) return false
        return when (entity) {
            is AbstractArrow -> entity.isPushedByFluid // false for an embedded arrow
            is Projectile, is ItemEntity -> true
            else -> false
        }
    }

    private fun advanceGaze(age: Int): Boolean {
        when (age) {
            GazeTiming.OPEN -> sound(Voices.approach.get())
            GazeTiming.UNDERWATER -> sound(Voices.rend.get())
        }
        if (age > GazeTiming.VERDICT) return splitting.isNotEmpty() && level.gameTime < splitDeadline
        shareScene()
        paused.entries.removeIf { (entity, lock) ->
            val lost = entity.level() !== level || !entity.isAlive || !inField(entity) ||
                (entity is LivingEntity && !canStrike(entity))
            if (lost) lock.release()
            lost
        }
        if (age in GazeTiming.LOCK until GazeTiming.VERDICT) {
            for (entity in level.getEntities(caster, region) { !Stasis.held(it) && it.isAlive && inField(it) }) {
                if (entity is LivingEntity) {
                    if (age > GazeTiming.GRIP || !canStrike(entity)) continue
                } else if (!airborne(entity)) continue
                paused[entity] = Stasis(entity, caster.id)
            }
        }
        // Damage is applied to this cast's anchors only. Someone who walks in
        // after the marsh closes cannot be executed without having been caught.
        if (age == GazeTiming.DRAIN || age == GazeTiming.VERDICT) {
            val deaths = mutableListOf<UUID>()
            for (entity in paused.keys) {
                if (entity !is LivingEntity || !canStrike(entity)) continue
                if (age == GazeTiming.DRAIN) hurt(entity, entity.health * .99f)
                else if (hit(entity, FINISH_DAMAGE)) deaths.add(entity.uuid)
                entity.deltaMovement = Vec3.ZERO
                entity.needsSync = true
            }
            if (age == GazeTiming.VERDICT) {
                confirmDeaths(deaths)
                paused.values.forEach { it.release() }
                paused.clear()
            }
        }
        return age < GazeTiming.VERDICT || (splitting.isNotEmpty() && level.gameTime < splitDeadline)
    }

    private fun confirmDeaths(deaths: List<UUID>) {
        // Ninefold Glass keeps the original death animation and death cloud.
        if (scene.rite.glass || scene.rite == Rite.STARFIRE || deaths.isEmpty()) return
        val owner = if (scene.rite == Rite.ABYSS) caster.id else GazeDeaths.EDICT_OWNER
        for (batch in deaths.chunked(GazeDeaths.BATCH)) {
            val packet = GazeDeaths(owner, start, batch)
            for (viewer in audience) {
                if (viewer.level() === level && viewer.connection.isAcceptingMessages)
                    PacketDistributor.sendToPlayer(viewer, packet)
            }
        }
    }

    // AbstractCubeMob.remove posts the event, adds the children, then removes
    // the parent. Keep the live list so later event handlers can still edit it.
    fun split(event: MobSplitEvent) {
        val parent = event.parent as? AbstractCubeMob ?: return
        if (parent.level() === level && parent in splitting) splitting[parent] = event.children
    }

    fun finishSplit(parent: AbstractCubeMob) {
        if (parent.level() !== level) return
        val spawned = splitting.remove(parent) ?: return
        val deaths = mutableListOf<UUID>()
        for (child in spawned) {
            // A cancelled split or rejected spawn must never receive a hit.
            if (level.getEntity(child.id) !== child || !canStrike(child) || !struck.add(child.id)) continue
            if (hit(child, FINISH_DAMAGE)) deaths.add(child.uuid)
            // Magic applies knockback even on death. Do not launch the corpse
            // (and its next generation) away from the point of the split.
            if (!child.isAlive) {
                child.deltaMovement = Vec3.ZERO
                child.needsSync = true
            }
        }
        if (deaths.isNotEmpty()) confirmDeaths(deaths)
    }

    private fun canStrike(entity: LivingEntity) =
        Targeting.eligible(caster, entity) && !entity.isInvulnerableTo(level, source)

    private fun inField(entity: Entity): Boolean {
        val delta = center.subtract(entity.position())
        return abs(delta.y) <= 14.00001 && delta.horizontalDistanceSqr() <= 18.00001 * 18.00001
    }

    private fun capture(age: Int, target: LivingEntity? = null) {
        paused.entries.removeIf { (entity, lock) ->
            val lost = !entity.isAlive || entity.level() !== level || entity.isSpectator ||
                (entity is Player && entity.isCreative)
            // Unfrozen neighbors can push a captive after its cancelled entity tick.
            if (lost || (entity is EnderDragon && Targeting.dying(entity))) {
                lock.release(aborted = lost)
                return@removeIf true
            }
            if (entity.deltaMovement != Vec3.ZERO) entity.deltaMovement = Vec3.ZERO
            false
        }
        val arrivals = level.getEntities(caster, region) { entity ->
            entity !is EnderDragonPart && !(entity is EnderDragon && Targeting.dying(entity)) &&
                entity.isAlive && !entity.isSpectator && !(entity is Player && entity.isCreative) &&
                !Stasis.held(entity) && inField(entity)
        }
        if (arrivals.isEmpty()) return
        // Protected bystanders and projectiles pause in place. Only valid victims
        // are processed by the moving seal, with the actual crosshair lock first.
        val queued = mutableListOf<LivingEntity>()
        for (entity in arrivals) {
            paused[entity] = Stasis(entity, glass = scene.rite.glass)
            if (entity is LivingEntity && canStrike(entity)) queued.add(entity)
        }
        // Preserve the original 84-tick capture window despite the longer procession.
        val remaining = SpellTiming.LAST_TRANSFER - age
        if (queued.isEmpty() || remaining < SpellTiming.CADENCE) return
        if (remaining < SpellTiming.SCAN) {
            val destination = center.add(.0, scene.feetY, .0)
            for (entity in queued) {
                val lock = paused.getValue(entity)
                lock.transferAt = SpellTiming.LAST_TRANSFER
                lock.lift(destination, remaining)
            }
            return
        }
        queued.sortWith(compareBy<LivingEntity> { it !== target }.thenBy { it.distanceToSqr(center) }.thenBy { it.id })
        val first = nextTransfer.coerceIn(age + SpellTiming.SCAN, SpellTiming.LAST_TRANSFER)
        val span = minOf((queued.size - 1) * SpellTiming.CADENCE, SpellTiming.LAST_TRANSFER - first)
        for ((index, entity) in queued.withIndex()) {
            val at = first + span * index / maxOf(1, queued.size - 1)
            paused.getValue(entity).transferAt = at
            nextTransfer = at + SpellTiming.CADENCE
        }
    }

    private fun gather(age: Int) {
        val destination = center.add(.0, scene.feetY, .0)
        for ((entity, lock) in paused) {
            if (entity !is LivingEntity || lock.transferAt == 0 || lock.transferred || !entity.isAlive || entity.level() !== level) continue
            when (lock.transferAt - age) {
                SpellTiming.SCAN -> {
                    if (canStrike(entity)) lock.lift(destination) else lock.transferAt = 0
                }
                in 1 until SpellTiming.SCAN -> lock.follow()
                0 -> lock.arrive(canStrike(entity))
            }
        }
    }

    private fun strike(age: Int) {
        val area = region.expandTowards(.0, maxOf(.0, scene.feetY + 2 - 14), .0)
        val deaths = mutableListOf<UUID>()
        for (entity in level.getEntitiesOfClass(LivingEntity::class.java, area)) {
            val lock = paused[entity]
            if (entity.level() !== level || (lock != null && lock.transferAt > age)) continue
            val captive = lock?.transferred == true
            if ((!captive && !inField(entity)) || !canStrike(entity)) continue
            val fraction = when (age) {
                CUT -> .30
                FOLD -> .60
                else -> {
                    val distance = center.subtract(entity.position()).horizontalDistance()
                    if (distance > SpellTiming.waveRadius((age - CLOSE).toDouble()) + .001 ||
                        !struck.add(entity.id)) continue
                    FINISH_DAMAGE
                }
            }
            if (hit(entity, fraction)) deaths.add(entity.uuid)
            if (entity.isAlive && entity in paused) {
                entity.deltaMovement = Vec3.ZERO
                entity.needsSync = true
            }
        }
        confirmDeaths(deaths)
    }

    private fun hit(entity: LivingEntity, fraction: Double): Boolean {
        val amount = (entity.maxHealth * fraction).toFloat()
        if (scene.rite.glass || scene.rite == Rite.STARFIRE) {
            hurt(entity, amount)
            return false
        }
        if (scene.rite == Rite.ABYSS) {
            hurt(entity, amount)
            return entity.isDeadOrDying
        }
        return entity.edictHit { hurt(entity, amount) }
    }

    private fun hurt(entity: LivingEntity, amount: Float) {
        if (entity is EnderDragon) {
            // A normal body hit quarters the damage. Route through the vanilla head
            // and let a lethal hit enter DYING, skipping only the flight to the portal.
            if (entity.head.hurtServer(level, source, amount) && Targeting.dying(entity)) entity.health = 0f
        } else {
            entity.hurtServer(level, source, amount)
        }
        Stasis.refreshBoss(entity)
        if (entity is AbstractCubeMob && !entity.isAlive && entity.size > 1) {
            splitting[entity] = emptyList()
            splitDeadline = level.gameTime + SPLIT_TIMEOUT
        }
    }

    // Only survivors of the closing hit descend.
    private fun lower(age: Int) {
        val duration = END - CLOSE - 9
        val release = ease((age - CLOSE).toDouble() / duration)
        val height = scene.feetY * (1 - release)
        val speed = .5 + scene.feetY / duration
        falling.removeIf { entity ->
            if (!entity.isAlive || entity.level() !== level || Stasis.held(entity) ||
                center.subtract(entity.position()).horizontalDistanceSqr() > 12.25) return@removeIf true
            entity.resetFallDistance()
            if (entity.onGround()) return@removeIf true
            val delta = center.subtract(entity.position())
            val pull = .17 * (1 - release)
            entity.deltaMovement = Vec3(
                delta.x * pull, ((height + delta.y) * .34).coerceIn(-speed, .25), delta.z * pull
            )
            entity.needsSync = true
            false
        }
    }

    fun cancel() {
        // Do not interrupt the lingering stare after the verdict.
        if ((scene.rite == Rite.ABYSS && last < GazeTiming.VERDICT) ||
            (scene.rite == Rite.STARFIRE && last < Storm.END)) {
            val stop = scene.copy(dismissed = true)
            for (viewer in level.players()) {
                if (viewer in audience && viewer.connection.isAcceptingMessages) {
                    PacketDistributor.sendToPlayer(viewer, stop)
                }
            }
        }
        paused.values.forEach { it.release(aborted = true) }
        paused.clear()
        falling.clear()
        splitting.clear()
    }
}

/** NeoForge can cancel a death even at zero health. Wait for the vanilla
 * death transition, leaving the dragon's cinematic under vanilla control. */
internal inline fun LivingEntity.edictHit(attack: () -> Unit): Boolean {
    val player = this as? ServerPlayer
    val deaths = player?.stats?.getValue(Stats.CUSTOM, Stats.DEATHS)
    val dying = pose == Pose.DYING
    attack()
    if (this is EnderDragon || !isDeadOrDying) return false
    return if (player == null) !dying && pose == Pose.DYING
        else player.stats.getValue(Stats.CUSTOM, Stats.DEATHS) != deaths
}
