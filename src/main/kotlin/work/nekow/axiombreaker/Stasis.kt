package work.nekow.axiombreaker

import io.netty.buffer.ByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.attachment.AttachmentType
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import net.neoforged.neoforge.event.tick.EntityTickEvent
import net.neoforged.neoforge.registries.DeferredRegister
import net.neoforged.neoforge.registries.NeoForgeRegistries
import work.nekow.axiombreaker.mixin.WitherBar
import java.util.function.Supplier

/** One synchronized trajectory for the frozen entity and the light that follows it.
 * Two different edicts can share a landing point without sharing their captives. */
internal data class LiftPath(
    val from: Vec3, val to: Vec3 = from, val launch: Long = 0, val duration: Int = SpellTiming.SCAN,
    val gazeOwner: Int? = null, val glass: Boolean = false,
) {
    val moving get() = from != to

    fun at(elapsed: Double): Vec3 {
        if (!moving || elapsed <= .0) return from
        if (elapsed >= duration) return to
        val t = elapsed / duration
        // A quiet vertical ascent, then a level glide. No sideways kick or bounce.
        val rise = .74 * ease((t - .055) / .72) + .26 * ease(t)
        val drift = ease((t - .28) / .72)
        return Vec3(from.x + (to.x - from.x) * drift, from.y + (to.y - from.y) * rise,
            from.z + (to.z - from.z) * drift)
    }

    companion object {
        private const val GLASS = 4
        val codec = object : StreamCodec<ByteBuf, LiftPath> {
            override fun encode(buf: ByteBuf, value: LiftPath) {
                Vec3.STREAM_CODEC.encode(buf, value.from)
                if (value.gazeOwner != null) {
                    buf.writeByte(2)
                    buf.writeInt(value.gazeOwner)
                    buf.writeLong(value.launch)
                } else if (value.moving) {
                    buf.writeByte(if (value.glass) GLASS or 1 else 1)
                    Vec3.STREAM_CODEC.encode(buf, value.to)
                    buf.writeLong(value.launch)
                    buf.writeByte(value.duration)
                } else buf.writeByte(if (value.glass) GLASS else 0)
            }
            override fun decode(buf: ByteBuf): LiftPath {
                val from = Vec3.STREAM_CODEC.decode(buf)
                val tag = buf.readUnsignedByte().toInt()
                return when (tag) {
                    0, GLASS -> LiftPath(from, glass = tag == GLASS)
                    1, GLASS or 1 -> LiftPath(from, Vec3.STREAM_CODEC.decode(buf), buf.readLong(),
                        buf.readUnsignedByte().toInt().coerceIn(1, SpellTiming.SCAN), glass = tag != 1)
                    2 -> LiftPath(from, gazeOwner = buf.readInt(), launch = buf.readLong())
                    else -> error("Unknown anchor type")
                }
            }
        }
    }
}

/** A temporary, tracked anchor. No changes to saved AI or gravity settings. */
internal class Stasis(val entity: Entity, private val gazeOwner: Int? = null, private val glass: Boolean = false) {
    private val origin = entity.position()
    private val velocity = entity.deltaMovement
    private val world = entity.level()
    var transferAt = 0
    var transferred = false
        private set

    init {
        hold(origin)
    }

    private fun hold(point: Vec3) {
        entity.deltaMovement = Vec3.ZERO
        entity.needsSync = true
        entity.setData(anchor, LiftPath(point, launch = if (gazeOwner == null) 0L else world.gameTime,
            gazeOwner = gazeOwner, glass = glass))
        pin(entity, point)
    }

    fun lift(destination: Vec3, duration: Int = SpellTiming.SCAN) {
        if (entity.isPassenger) entity.stopRiding()
        entity.resetFallDistance()
        entity.setOnGround(false)
        entity.setData(anchor, LiftPath(origin, destination, world.gameTime, duration, glass = glass))
    }

    // Some entities near the boundary are tracked without receiving simulation ticks.
    fun follow() {
        val path = path(entity) ?: return
        val next = path.at((world.gameTime - path.launch).toDouble())
        if (next != entity.position()) pin(entity, next)
    }

    fun arrive(eligible: Boolean) {
        val path = path(entity) ?: return
        transferred = eligible
        hold(if (eligible) path.to else origin)
    }

    fun release(aborted: Boolean = false) {
        val displaced = transferred || path(entity)?.moving == true
        entity.removeData(anchor)
        if (!entity.isAlive || entity.level() !== world) return
        if (displaced && aborted) pin(entity, origin)
        entity.deltaMovement = if (transferred && !aborted) Vec3.ZERO else velocity
        entity.needsSync = true
    }

    companion object {
        private val types = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, "axiombreaker")
        private val anchor = types.register("anchor", Supplier {
            AttachmentType.builder(Supplier { LiftPath(Vec3.ZERO) }).sync(LiftPath.codec).build()
        })

        fun register(bus: IEventBus) {
            types.register(bus)
            NeoForge.EVENT_BUS.apply {
                addListener(::pause)
                addListener(AttackEntityEvent::class.java) { if (held(it.entity)) it.isCanceled = true }
                addListener(PlayerInteractEvent.LeftClickBlock::class.java) { if (held(it.entity)) it.isCanceled = true }
                addListener(PlayerInteractEvent.RightClickBlock::class.java) { if (held(it.entity)) it.isCanceled = true }
                addListener(PlayerInteractEvent.RightClickItem::class.java) { if (held(it.entity)) it.isCanceled = true }
            }
        }

        fun held(entity: Entity) = entity.hasData(anchor)
        fun path(entity: Entity): LiftPath? = entity.getExistingDataOrNull(anchor)

        fun refreshBoss(entity: Entity) {
            if (entity.level().isClientSide) return
            when (entity) {
                is WitherBoss -> if (entity.invulnerableTicks == 0) {
                    (entity as WitherBar).getAxiomBreakerBar().progress =
                        (entity.health / entity.maxHealth).coerceIn(0f, 1f)
                }
                is EnderDragon -> entity.dragonFight?.updateDragon(entity)
            }
        }

        private fun pin(entity: Entity, point: Vec3) {
            // A vanilla teleport can still glide for several frames on tracking clients.
            if (entity.level().isClientSide) entity.interpolation.cancel()
            if (entity is ServerPlayer && entity.position().distanceToSqr(point) > 1e-8) {
                entity.teleportTo(point.x, point.y, point.z)
            }
            if (entity is EnderDragon && point != entity.position()) {
                val delta = point.subtract(entity.position())
                for (part in entity.subEntities) {
                    part.setOldPosAndRot()
                    part.setPos(part.position().add(delta))
                }
            }
            entity.snapTo(point)
            entity.deltaMovement = Vec3.ZERO
        }

        private fun pause(event: EntityTickEvent.Pre) {
            val entity = event.entity
            val path = path(entity) ?: return
            refreshBoss(entity)
            if (!entity.isAlive || entity.isSpectator) return
            if (entity is EnderDragon && Targeting.dying(entity)) return
            // ClientLevel ticks entities immediately before advancing its world clock.
            val elapsed = (entity.level().gameTime - path.launch).toDouble() + if (entity.level().isClientSide) 1.0 else .0
            pin(entity, path.at(elapsed))
            // The cancelled tick would normally update the position used by partial-tick rendering.
            if (path.moving && entity.level().isClientSide) {
                entity.setOldPosAndRot(path.at(elapsed - 1), entity.yRot, entity.xRot)
            }
            // Server players still need connection bookkeeping and teleport acknowledgements.
            if (entity is ServerPlayer) return
            event.isCanceled = true
            // The three hits must remain independent, and the red hurt flash must fade.
            if (entity is LivingEntity) {
                if (entity.damageCooldownTime > 0) entity.damageCooldownTime--
                if (entity.hurtTime > 0) entity.hurtTime--
            }
        }
    }
}
