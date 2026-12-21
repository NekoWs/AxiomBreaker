package work.nekow.axiombreaker.rift

import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.registration.PayloadRegistrar

/** Reach and physical effects are authoritative, like the two sight rays.
 * The input packet cannot specify distance, terrain, a target or damage. */
internal data class RiftSignal(
    val caster: Int, val phase: Phase, val eye: Vec3, val start: Vec3, val end: Vec3, val stroke: Int = 0,
    val reach: Int = 256, val terrain: Boolean = false, val preview: RiftPreview? = null,
) : CustomPacketPayload {
    enum class Phase { DRAW, CANCEL, CUT }
    override fun type() = TYPE

    companion object {
        private val TYPE = CustomPacketPayload.Type<RiftSignal>(Identifier.fromNamespaceAndPath("axiombreaker", "rift"))
        val codec = object : StreamCodec<FriendlyByteBuf, RiftSignal> {
            override fun decode(buf: FriendlyByteBuf): RiftSignal {
                fun vector() = Vec3.STREAM_CODEC.decode(buf)
                return RiftSignal(buf.readVarInt(), Phase.entries[buf.readUnsignedByte().toInt()],
                    vector(), vector(), vector(), buf.readVarInt(), buf.readVarInt().also {
                        require(it in 1..RiftPlane.MAX_REACH)
                    }, buf.readBoolean(), if (buf.readBoolean()) RiftPreview.read(buf) else null)
            }

            override fun encode(buf: FriendlyByteBuf, packet: RiftSignal) {
                buf.writeVarInt(packet.caster)
                buf.writeByte(packet.phase.ordinal)
                Vec3.STREAM_CODEC.encode(buf, packet.eye)
                Vec3.STREAM_CODEC.encode(buf, packet.start)
                Vec3.STREAM_CODEC.encode(buf, packet.end)
                buf.writeVarInt(packet.stroke)
                buf.writeVarInt(packet.reach)
                buf.writeBoolean(packet.terrain)
                buf.writeBoolean(packet.preview != null)
                packet.preview?.write(buf)
            }
        }

        fun register(registry: PayloadRegistrar) {
            registry.playToClient(TYPE, codec) { packet, context ->
                context.enqueueWork { RiftClient.receive(packet) }
            }
            registry.playToClient(RiftFinish.TYPE, RiftFinish.codec) { packet, context ->
                context.enqueueWork { RiftProjection.finish(packet.id) }
            }
            registry.playToClient(RiftReject.TYPE, RiftReject.codec) { packet, context ->
                context.enqueueWork { RiftProjection.reject(packet.id, packet.positions) }
            }
            registry.playToServer(RiftControl.TYPE, RiftControl.codec) { packet, context ->
                context.enqueueWork { RiftStaff.control(context.player() as ServerPlayer, packet) }
            }
        }
    }
}

/** Correlates the local preview with an existing vanilla use. Never starts
 * or releases a spell. Closing a menu can only cancel that particular use. */
internal data class RiftControl(val stroke: Int, val cancel: Boolean) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<RiftControl>(Identifier.fromNamespaceAndPath("axiombreaker", "rift_control"))
        val codec = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, RiftControl::stroke, ByteBufCodecs.BOOL, RiftControl::cancel, ::RiftControl)
    }
}
