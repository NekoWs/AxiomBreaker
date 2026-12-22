package work.nekow.axiombreaker.grasp

import net.minecraft.core.BlockPos
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.registration.PayloadRegistrar
import java.util.UUID

/** One server snapshot per transition. The same ordered positions drive the
 * moving terrain, material trails, and the exact subset consumed on release. */
internal data class GraspSignal(
    val owner: UUID, val phase: Phase, val anchor: BlockPos = BlockPos.ZERO,
    val lift: Int = 0, val total: Int = 0, val positions: LongArray = longArrayOf(),
    val pitch: Float = 0f, val lever: Double = .0, val ticks: Int = 0, val focus: Vec3 = Vec3.ZERO,
    val target: Int = positions.size, val spent: Int = 0, val shards: List<GraspShard> = emptyList(),
    val view: GraspView = GraspView(0.0, 0.0, 70)
) : CustomPacketPayload {
    enum class Phase { LIFT, LAND, MARK, CHARGE, PAUSED, CLEAR }
    override fun type() = TYPE

    companion object {
        private val TYPE = CustomPacketPayload.Type<GraspSignal>(id("grasp"))
        val codec = object : StreamCodec<FriendlyByteBuf, GraspSignal> {
            override fun encode(buf: FriendlyByteBuf, packet: GraspSignal) {
                buf.writeUUID(packet.owner)
                buf.writeByte(packet.phase.ordinal)
                buf.writeBlockPos(packet.anchor)
                buf.writeByte(packet.lift)
                buf.writeVarInt(packet.total)
                buf.writeVarInt(packet.positions.size)
                // Zig-zag deltas cost one byte along a conversion row. Even
                // worst-case jumps fit in three bytes per cell at 65×81×65.
                var previous = 0
                for (packed in packet.positions) {
                    val index = Grasp.index(packet.anchor, BlockPos.of(packed))
                    val delta = index - previous
                    buf.writeVarInt((delta shl 1) xor (delta shr 31))
                    previous = index
                }
                if (packet.phase == Phase.LIFT) {
                    buf.writeFloat(packet.pitch)
                    buf.writeDouble(packet.lever)
                    buf.writeDouble(packet.view.near)
                    buf.writeDouble(packet.view.top)
                    buf.writeByte(packet.view.fov)
                    buf.writeDouble(packet.view.far)
                }
                if (packet.phase == Phase.CHARGE || packet.phase == Phase.PAUSED) {
                    buf.writeVarInt(packet.ticks)
                    Vec3.STREAM_CODEC.encode(buf, packet.focus)
                    buf.writeVarInt(packet.target)
                    buf.writeVarInt(packet.spent)
                    buf.writeVarInt(packet.shards.size)
                    for (shard in packet.shards) {
                        buf.writeVarInt(Grasp.index(packet.anchor, shard.pos))
                        buf.writeVarInt(Block.getId(shard.state))
                    }
                }
            }

            override fun decode(buf: FriendlyByteBuf): GraspSignal {
                val owner = buf.readUUID()
                val phase = Phase.entries[buf.readUnsignedByte().toInt()]
                val anchor = buf.readBlockPos()
                val lift = buf.readUnsignedByte().toInt()
                val total = buf.readVarInt()
                val count = buf.readVarInt()
                require(count in 0..Grasp.CAPACITY && lift in 0..Grasp.RISE && total in count..Grasp.CAPACITY)
                var index = 0
                val cells = LongArray(count) {
                    val delta = buf.readVarInt()
                    index += (delta ushr 1) xor -(delta and 1)
                    Grasp.position(anchor, index).asLong()
                }
                val signal = GraspSignal(owner, phase, anchor, lift, total, cells)
                return when (phase) {
                    Phase.LIFT -> signal.copy(pitch = buf.readFloat(), lever = buf.readDouble(),
                        view = GraspView(buf.readDouble(), buf.readDouble(), buf.readUnsignedByte().toInt(), buf.readDouble()))
                    Phase.CHARGE, Phase.PAUSED -> {
                        val ticks = buf.readVarInt()
                        val focus = Vec3.STREAM_CODEC.decode(buf)
                        val target = buf.readVarInt()
                        val spent = buf.readVarInt()
                        val samples = buf.readVarInt()
                        require(ticks in 0..Grasp.DRAW && spent in 0..target && target in 1..total &&
                            count + spent <= total && samples in 0..GraspShard.MAX)
                        val shards = List(samples) {
                            GraspShard(Grasp.position(anchor, buf.readVarInt()), Block.stateById(buf.readVarInt()))
                        }
                        signal.copy(ticks = ticks, focus = focus, target = target, spent = spent, shards = shards)
                    }
                    else -> signal
                }
            }
        }

        fun register(registry: PayloadRegistrar) {
            registry.playToClient(TYPE, codec) { packet, context ->
                context.enqueueWork { GraspClient.receive(packet) }
            }
            registry.playToClient(GraspShot.TYPE, GraspShot.codec) { packet, context ->
                context.enqueueWork { GraspClient.fire(packet) }
            }
            registry.playToClient(GraspHeat.TYPE, GraspHeat.codec) { packet, context ->
                context.enqueueWork { GraspAfterheat.receive(packet) }
            }
            registry.playToClient(GraspDenied.TYPE, GraspDenied.codec) { packet, context ->
                context.enqueueWork { GraspClient.denied(packet.use) }
            }
            registry.playToClient(GraspReady.TYPE, GraspReady.codec) { packet, context ->
                context.enqueueWork { GraspClient.ready(packet) }
            }
            registry.playToServer(GraspControl.TYPE, GraspControl.codec) { packet, context ->
                context.enqueueWork { GraspStaff.control(context.player() as ServerPlayer, packet) }
            }
            registry.playToServer(GraspScale.TYPE, GraspScale.codec) { packet, context ->
                context.enqueueWork { GraspStaff.scale(context.player() as ServerPlayer, packet.radius, packet.share, packet.fov) }
            }
        }
    }
}

private fun id(path: String) = Identifier.fromNamespaceAndPath("axiombreaker", path)

internal data class GraspScale(val radius: Int, val share: Int = 100, val fov: Int = 70) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<GraspScale>(id("grasp_scale"))
        val codec = StreamCodec.composite(ByteBufCodecs.VAR_INT, GraspScale::radius,
            ByteBufCodecs.VAR_INT, GraspScale::share, ByteBufCodecs.VAR_INT, GraspScale::fov, ::GraspScale)
    }
}

internal data class GraspReady(val owner: UUID, val use: Int) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<GraspReady>(id("grasp_ready"))
        val codec = StreamCodec.composite(net.minecraft.core.UUIDUtil.STREAM_CODEC, GraspReady::owner,
            ByteBufCodecs.VAR_INT, GraspReady::use, ::GraspReady)
    }
}

internal data class GraspShot(
    val owner: UUID, val core: Vec3, val end: Vec3, val amount: Int, val impact: Boolean,
    val startedAt: Long = -1L
) : CustomPacketPayload {
    val flight get() = Grasp.flight(core, end)
    val duration get() = flight + Grasp.IMPLODE
    fun detonationTick(fallback: Long) = (if (startedAt >= 0L) startedAt else fallback) + duration

    // Keep the first two authored ticks at their original rate, for the
    // suppression and launch transients. Make up network transit time
    // continuously through the remainder of the projectile and implosion.
    fun timing(receivedAt: Long) = GraspShotTiming(receivedAt, duration,
        if (startedAt < 0L) duration else (detonationTick(receivedAt) - receivedAt - 1L)
            .coerceIn(3L, duration.toLong()).toInt())

    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<GraspShot>(id("grasp_shot"))
        val codec = object : StreamCodec<FriendlyByteBuf, GraspShot> {
            override fun encode(buf: FriendlyByteBuf, packet: GraspShot) {
                buf.writeUUID(packet.owner)
                Vec3.STREAM_CODEC.encode(buf, packet.core)
                Vec3.STREAM_CODEC.encode(buf, packet.end)
                buf.writeVarInt(packet.amount)
                buf.writeBoolean(packet.impact)
                buf.writeLong(packet.startedAt)
            }
            override fun decode(buf: FriendlyByteBuf) = GraspShot(buf.readUUID(),
                Vec3.STREAM_CODEC.decode(buf), Vec3.STREAM_CODEC.decode(buf),
                buf.readVarInt().also { require(it in 1..Grasp.CAPACITY) }, buf.readBoolean(), buf.readLong())
        }
    }
}

/** Shared client visual and audio cues use one corrected flight clock. */
internal class GraspShotTiming(val receivedAt: Long, val duration: Int, val visualTicks: Int) {
    // A very late shot may leave less than a quarter second between
    // contact and release. Merge both the impact sound and exposure.
    val separateContact get() = visualTicks >= 8

    fun age(elapsed: Double): Double = when {
        elapsed <= 2.0 -> elapsed
        elapsed >= visualTicks -> duration + elapsed - visualTicks
        else -> 2.0 + (elapsed - 2.0) * (duration - 2.0) / (visualTicks - 2.0)
    }

    fun tickAt(authored: Int): Long = receivedAt + kotlin.math.ceil(when {
        authored <= 2 -> authored.toDouble()
        authored >= duration -> visualTicks + (authored - duration).toDouble()
        else -> 2.0 + (authored - 2.0) * (visualTicks - 2.0) / (duration - 2.0)
    }).toLong()
}

/** Start a short exposure on the first *presented* frame of each event.
 * A compressed flight can skip contact entirely. Never replay that flash
 * over the nova, or hold back the actual excavation to wait for a frame. */
internal class GraspExposure(private val timing: GraspShotTiming) {
    private var contact = Double.NaN
    private var release = Double.NaN

    fun age(elapsed: Double, authored: Double): Double {
        val delta = authored - timing.duration
        if (delta >= .0) {
            if (delta >= 4.0) return Double.POSITIVE_INFINITY
            if (release.isNaN()) release = elapsed
            return elapsed - release
        }
        if (delta < -Grasp.IMPLODE || delta >= 4.0 - Grasp.IMPLODE || !timing.separateContact)
            return Double.POSITIVE_INFINITY
        if (contact.isNaN()) contact = elapsed
        return elapsed - contact
    }
}

/** Vanilla owns button edges and duration. A matching pause request fences
 * off a throw if READY is still in transit when the button is released. */
internal data class GraspControl(val use: Int, val cancel: Boolean, val pause: Boolean = false) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<GraspControl>(id("grasp_control"))
        val codec = StreamCodec.composite(ByteBufCodecs.VAR_INT, GraspControl::use,
            ByteBufCodecs.BOOL, GraspControl::cancel, ByteBufCodecs.BOOL, GraspControl::pause, ::GraspControl)
    }
}

internal data class GraspDenied(val use: Int) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<GraspDenied>(id("grasp_denied"))
        val codec = StreamCodec.composite(ByteBufCodecs.VAR_INT, GraspDenied::use, ::GraspDenied)
    }
}
