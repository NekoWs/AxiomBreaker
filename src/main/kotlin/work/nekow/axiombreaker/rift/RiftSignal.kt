package work.nekow.axiombreaker.rift

import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.registration.PayloadRegistrar

/** Only two sight rays are synchronised. No client packet can specify a victim,
 * cut location, block or damage. The caster renders their own input locally. */
internal data class RiftSignal(
    val caster: Int, val phase: Phase, val eye: Vec3, val start: Vec3, val end: Vec3, val stroke: Int = 0,
) : CustomPacketPayload {
    enum class Phase { DRAW, CANCEL, CUT }
    override fun type() = TYPE

    companion object {
        private val TYPE = CustomPacketPayload.Type<RiftSignal>(Identifier.fromNamespaceAndPath("axiombreaker", "rift"))
        val codec = object : StreamCodec<FriendlyByteBuf, RiftSignal> {
            override fun decode(buf: FriendlyByteBuf): RiftSignal {
                fun vector() = Vec3.STREAM_CODEC.decode(buf)
                return RiftSignal(buf.readVarInt(), Phase.entries[buf.readUnsignedByte().toInt()],
                    vector(), vector(), vector(), buf.readVarInt())
            }

            override fun encode(buf: FriendlyByteBuf, packet: RiftSignal) {
                buf.writeVarInt(packet.caster)
                buf.writeByte(packet.phase.ordinal)
                Vec3.STREAM_CODEC.encode(buf, packet.eye)
                Vec3.STREAM_CODEC.encode(buf, packet.start)
                Vec3.STREAM_CODEC.encode(buf, packet.end)
                buf.writeVarInt(packet.stroke)
            }
        }

        fun register(registry: PayloadRegistrar) {
            registry.playToClient(TYPE, codec) { packet, context ->
                context.enqueueWork { RiftClient.receive(packet) }
            }
            registry.playToClient(RiftSlide.TYPE, RiftSlide.codec) { packet, context ->
                context.enqueueWork { RiftMotion.receive(packet) }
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
