package work.nekow.axiombreaker.grasp

import net.minecraft.core.BlockPos
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.registration.PayloadRegistrar
import java.util.UUID

/** One server snapshot per transition. The same ordered positions drive the
 * moving terrain, material trails, and the exact subset consumed on release. */
internal data class GraspSignal(
    val owner: UUID, val phase: Phase, val anchor: BlockPos = BlockPos.ZERO,
    val lift: Int = 0, val total: Int = 0, val positions: LongArray = longArrayOf(),
    val pitch: Float = 0f, val lever: Double = .0, val ticks: Int = 0, val focus: Vec3 = Vec3.ZERO,
    val target: Int = positions.size
) : CustomPacketPayload {
    enum class Phase { LIFT, LAND, MARK, CHARGE, CLEAR }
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
                }
                if (packet.phase == Phase.CHARGE) {
                    buf.writeVarInt(packet.ticks)
                    Vec3.STREAM_CODEC.encode(buf, packet.focus)
                    buf.writeVarInt(packet.target)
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
                return GraspSignal(owner, phase, anchor, lift, total, cells,
                    if (phase == Phase.LIFT) buf.readFloat() else 0f,
                    if (phase == Phase.LIFT) buf.readDouble() else .0,
                    if (phase == Phase.CHARGE) buf.readVarInt() else 0,
                    if (phase == Phase.CHARGE) Vec3.STREAM_CODEC.decode(buf) else Vec3.ZERO,
                    if (phase == Phase.CHARGE) buf.readVarInt().also { require(it in 1..count) } else count)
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
                context.enqueueWork { GraspStaff.scale(context.player() as ServerPlayer, packet.radius, packet.share) }
            }
        }
    }
}

private fun id(path: String) = Identifier.fromNamespaceAndPath("axiombreaker", path)

internal data class GraspScale(val radius: Int, val share: Int = 100) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<GraspScale>(id("grasp_scale"))
        val codec = StreamCodec.composite(ByteBufCodecs.VAR_INT, GraspScale::radius,
            ByteBufCodecs.VAR_INT, GraspScale::share, ::GraspScale)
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
    val owner: UUID, val core: Vec3, val end: Vec3, val amount: Int, val impact: Boolean
) : CustomPacketPayload {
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
            }
            override fun decode(buf: FriendlyByteBuf) = GraspShot(buf.readUUID(),
                Vec3.STREAM_CODEC.decode(buf), Vec3.STREAM_CODEC.decode(buf),
                buf.readVarInt().also { require(it in 1..Grasp.CAPACITY) }, buf.readBoolean())
        }
    }
}

/** This packet only cancels an existing use. Vanilla owns both button edges,
 * duration, aim, inventory, and permissions. */
internal data class GraspControl(val use: Int, val cancel: Boolean) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<GraspControl>(id("grasp_control"))
        val codec = StreamCodec.composite(ByteBufCodecs.VAR_INT, GraspControl::use,
            ByteBufCodecs.BOOL, GraspControl::cancel, ::GraspControl)
    }
}

internal data class GraspDenied(val use: Int) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<GraspDenied>(id("grasp_denied"))
        val codec = StreamCodec.composite(ByteBufCodecs.VAR_INT, GraspDenied::use, ::GraspDenied)
    }
}
