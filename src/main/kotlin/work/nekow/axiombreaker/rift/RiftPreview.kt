package work.nekow.axiombreaker.rift

import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import net.minecraft.core.BlockPos
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos

/** Only air is projected. A viewer never receives coordinates from
 * chunks the server has not already sent to them. */
internal class RiftPreview(val id: Long, val air: LongArray) {
    fun write(buf: FriendlyByteBuf) {
        buf.writeVarLong(id)
        writePositions(buf, air)
    }

    companion object {
        fun forViewer(job: RiftTerrain.Slice, viewer: ServerPlayer): RiftPreview? {
            val chunks = Long2BooleanOpenHashMap()
            val air = LongArrayList()
            for (part in job.blocks) {
                val key = ChunkPos.pack(part.pos)
                if (!chunks.containsKey(key)) chunks.put(key, RiftSight.tracked(viewer, part.pos))
                if (chunks.get(key)) air.add(part.pos.asLong())
            }
            if (air.isEmpty()) return null
            job.previewChunks[viewer] = chunks
            return RiftPreview(job.id, air.toLongArray().apply { sort() })
        }

        // BlockPos packs y in the low bits. A vertical run costs one byte
        // per subsequent voxel. Sorting also bounds large x/z deltas.
        fun writePositions(buf: FriendlyByteBuf, positions: LongArray) {
            buf.writeVarInt(positions.size)
            var previous = 0L
            for (pos in positions) {
                buf.writeVarLong(pos - previous)
                previous = pos
            }
        }

        fun readPositions(buf: FriendlyByteBuf, limit: Int): LongArray {
            val count = buf.readVarInt()
            require(count in 0..limit && count <= buf.readableBytes())
            var previous = 0L
            return LongArray(count) { i ->
                val next = previous + buf.readVarLong()
                require(i == 0 || next > previous)
                previous = next
                next
            }
        }

        fun read(buf: FriendlyByteBuf): RiftPreview {
            val id = buf.readVarLong()
            return RiftPreview(id, readPositions(buf, RiftPlan.MAX_BLOCKS))
        }
    }
}

/** Sent after the vanilla deltas from the last batch, also on interruption. */
internal data class RiftFinish(val id: Long) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<RiftFinish>(Identifier.fromNamespaceAndPath("axiombreaker", "rift_finish"))
        val codec = StreamCodec.composite(ByteBufCodecs.VAR_LONG, RiftFinish::id, ::RiftFinish)
    }
}

/** Revoke preview cells from failed world transactions, without sending
 * their materials or repeating the rest of the cast's projection. */
internal class RiftReject(val id: Long, val positions: LongArray) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        const val LIMIT = RiftTerrain.PER_TICK
        val TYPE = CustomPacketPayload.Type<RiftReject>(Identifier.fromNamespaceAndPath("axiombreaker", "rift_reject"))
        val codec = object : StreamCodec<FriendlyByteBuf, RiftReject> {
            override fun encode(buf: FriendlyByteBuf, packet: RiftReject) {
                require(packet.positions.size in 1..LIMIT)
                buf.writeVarLong(packet.id)
                RiftPreview.writePositions(buf, packet.positions)
            }

            override fun decode(buf: FriendlyByteBuf): RiftReject {
                val id = buf.readVarLong()
                val positions = RiftPreview.readPositions(buf, LIMIT)
                require(positions.isNotEmpty())
                return RiftReject(id, positions)
            }
        }
    }
}
