package work.nekow.axiombreaker

import java.util.UUID
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import work.nekow.axiombreaker.rift.RiftSignal
import work.nekow.axiombreaker.grasp.GraspSignal
import work.nekow.axiombreaker.seal.SealSignal

/** The ground target stays fixed. Both sides share the same aerial stage, even
 * when the viewer cannot see all the terrain around the target. */
internal data class Manifestation(
    val center: Vec3,
    val forward: Vec3,
    val rise: Double = 0.0,
    val rite: Rite = Rite.DECREE,
    val startedAt: Long? = null,
    val gazeAt: Vec3? = null,
    val casterId: Int = 0,
    val dismissed: Boolean = false,
) : CustomPacketPayload {
    init {
        require((rite == Rite.ABYSS) == (gazeAt != null))
        require(!dismissed || rite.tracked)
    }
    val pixel get() = rite.pixel
    val focusY get() = rise + 12.4
    val feetY get() = focusY - 1.0
    val skyY get() = 50.0 + 1.7 * rise
    val focus get() = center.add(0.0, focusY, 0.0)
    val sky get() = center.add(0.0, skyY, 0.0)

    // Keep the rotating rim inside the lifted disk when a wall grazes its edge.
    fun sealScale(ground: GroundSurface) = if (ground.peak(19.2) > rise) .95 else 1.0

    override fun type() = TYPE
    companion object {
        // Vertical unit of the shared local space around the lifted target.
        const val VERTICAL_SCALE = .67

        fun aboveGround(center: Vec3, forward: Vec3, ground: GroundSurface, rite: Rite = Rite.DECREE): Manifestation {
            // Leave clearance around the lower wings and the outer ends of the cut.
            val rise = maxOf(ground.peak(17.35), ground.peak(19.8) - 6.0)
            return Manifestation(center, forward, rise, rite)
        }

        private val TYPE = CustomPacketPayload.Type<Manifestation>(Identifier.fromNamespaceAndPath("axiombreaker", "manifestation"))
        val codec = object : StreamCodec<FriendlyByteBuf, Manifestation> {
            override fun decode(buf: FriendlyByteBuf): Manifestation {
                fun point() = Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble())
                val center = point()
                val forward = point()
                val rise = buf.readDouble()
                val rite = Rite.entries[buf.readUnsignedByte().toInt()]
                val start = buf.readLong()
                val gaze = if (rite == Rite.ABYSS) point() else null
                return if (rite.tracked) Manifestation(center, forward, rise, rite, start, gaze,
                    buf.readInt(), buf.readBoolean())
                else Manifestation(center, forward, rise, rite, start)
            }
            override fun encode(buf: FriendlyByteBuf, packet: Manifestation) {
                for (point in listOf(packet.center, packet.forward)) {
                    buf.writeDouble(point.x)
                    buf.writeDouble(point.y)
                    buf.writeDouble(point.z)
                }
                buf.writeDouble(packet.rise)
                buf.writeByte(packet.rite.ordinal)
                buf.writeLong(requireNotNull(packet.startedAt))
                packet.gazeAt?.let {
                    buf.writeDouble(it.x)
                    buf.writeDouble(it.y)
                    buf.writeDouble(it.z)
                }
                if (packet.rite.tracked) {
                    buf.writeInt(packet.casterId)
                    buf.writeBoolean(packet.dismissed)
                }
            }
        }

        fun register(event: RegisterPayloadHandlersEvent) {
            val registry = event.registrar("23")
            RiftSignal.register(registry)
            GraspSignal.register(registry)
            SealSignal.register(registry)
            registry.playToClient(GazeDeaths.TYPE, GazeDeaths.codec) { packet, context ->
                context.enqueueWork { Apparition.confirm(packet) }
            }
            registry.playToClient(TYPE, codec) { packet, context ->
                context.enqueueWork { Apparition.begin(packet) }
            }
        }
    }
}

/** The server sends these batches only after damage has resolved. */
internal data class GazeDeaths(val owner: Int, val startedAt: Long, val victims: List<UUID>) : CustomPacketPayload {
    val erasesCorpse get() = owner == EDICT_OWNER
    override fun type() = TYPE
    companion object {
        // Entity IDs assigned by ServerLevel are never zero. Reserve zero for
        // the edict so its victims never enter a gaze's spirit animation.
        const val EDICT_OWNER = 0
        const val BATCH = 128
        val TYPE = CustomPacketPayload.Type<GazeDeaths>(Identifier.fromNamespaceAndPath("axiombreaker", "gaze_deaths"))
        val codec = object : StreamCodec<FriendlyByteBuf, GazeDeaths> {
            override fun encode(buf: FriendlyByteBuf, packet: GazeDeaths) {
                require(packet.victims.size in 1..BATCH)
                buf.writeInt(packet.owner)
                buf.writeLong(packet.startedAt)
                buf.writeByte(packet.victims.size)
                packet.victims.forEach { buf.writeUUID(it) }
            }
            override fun decode(buf: FriendlyByteBuf): GazeDeaths {
                val owner = buf.readInt()
                val start = buf.readLong()
                val count = buf.readUnsignedByte().toInt()
                require(count in 1..BATCH)
                return GazeDeaths(owner, start, List(count) { buf.readUUID() })
            }
        }
    }
}
