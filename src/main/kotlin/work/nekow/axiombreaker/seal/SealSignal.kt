package work.nekow.axiombreaker.seal

import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.registration.PayloadRegistrar

/** Authoritative broadcast for Heaven's Decree · Seal. Clients never send
 * target position, radius, terrain flag or damage to the server. */
internal data class SealSignal(
    val caster: Int,
    val phase: Phase,
    val center: Vec3,
    val radius: Double,
    val yaw: Float,
    val impactTick: Long,
    val terrain: Boolean,
) : CustomPacketPayload {
    enum class Phase { AIM, CANCEL, STRIKE }

    override fun type() = TYPE

    companion object {
        private val TYPE = CustomPacketPayload.Type<SealSignal>(Identifier.fromNamespaceAndPath("axiombreaker", "seal"))

        val codec = object : StreamCodec<FriendlyByteBuf, SealSignal> {
            override fun decode(buf: FriendlyByteBuf): SealSignal {
                val caster = buf.readVarInt()
                val phase = Phase.entries[buf.readUnsignedByte().toInt()]
                val center = Vec3.STREAM_CODEC.decode(buf)
                val radius = buf.readDouble()
                require(radius.isFinite() && radius in SealShape.R_MIN..SealShape.R_MAX)
                val yaw = buf.readFloat()
                val impactTick = buf.readVarLong()
                val terrain = buf.readBoolean()
                return SealSignal(caster, phase, center, radius, yaw, impactTick, terrain)
            }

            override fun encode(buf: FriendlyByteBuf, packet: SealSignal) {
                buf.writeVarInt(packet.caster)
                buf.writeByte(packet.phase.ordinal)
                Vec3.STREAM_CODEC.encode(buf, packet.center)
                buf.writeDouble(packet.radius)
                buf.writeFloat(packet.yaw)
                buf.writeVarLong(packet.impactTick)
                buf.writeBoolean(packet.terrain)
            }
        }

        fun register(registry: PayloadRegistrar) {
            registry.playToClient(TYPE, codec) { packet, context ->
                context.enqueueWork { SealClient.receive(packet) }
            }
        }
    }
}
