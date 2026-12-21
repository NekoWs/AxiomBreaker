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
import work.nekow.axiombreaker.rift.RiftTerrain.Part

/** Render instructions, never authoritative blocks. The receiver already
 * knows the source materials. Transmit only coordinates and use the common
 * cut plane to recover the source of each arrival, including overlaps. */
internal class RiftPreview(val id: Long, val forward: LongArray, val backward: LongArray, val air: LongArray) {
    fun write(buf: FriendlyByteBuf) {
        buf.writeVarLong(id)
        writePositions(buf, forward)
        writePositions(buf, backward)
        writePositions(buf, air)
    }

    companion object {
        fun forViewer(job: RiftTerrain.Slice, viewer: ServerPlayer): RiftPreview? {
            // The entire plan is inside the caster's release snapshot. For
            // bystanders admit a row only if they have both ends and every
            // intermediate chunk. Never transmit hidden block state IDs.
            val chunks = Long2BooleanOpenHashMap()
            fun visible(pos: BlockPos): Boolean {
                val key = ChunkPos.pack(pos)
                if (!chunks.containsKey(key)) chunks.put(key, RiftSight.tracked(viewer, pos))
                return chunks.get(key)
            }
            val forward = LongArrayList()
            val backward = LongArrayList()
            val air = LongArrayList()
            for (row in job.rows) {
                val head = row.first().pos
                val step = job.plane.stepAt(head)
                if (!visibleRow(row, step, ::visible)) continue
                val moves = if (step == job.plane.step) forward else backward
                rowChanges(row, step, { moves.add(it) }, { air.add(it) })
            }
            for (column in job.faults) {
                if (visible(column.first().pos)) for (part in column) part.each { air.add(it.pos.asLong()) }
            }
            if (air.isEmpty()) return null
            job.previewChunks[viewer] = chunks
            fun ordered(list: LongArrayList) = list.toLongArray().apply { sort() }
            return RiftPreview(job.id, ordered(forward), ordered(backward), ordered(air))
        }

        /** Both ends and every source must have been visible when the
         * preview was sent. Checking the cached chunk decisions is enough
         * to reconstruct the original row admission without storing the
         * entire projection once per viewer. */
        inline fun visibleRow(row: List<Part>, step: BlockPos, visible: (BlockPos) -> Boolean) =
            visible(row.first().pos.offset(step)) && row.all { visible(it.pos) }

        /** Match the changed cells in RiftMove.commit, including overlaps
         * of unlike materials. Equal intermediate cells need no preview. */
        inline fun rowChanges(row: List<Part>, step: BlockPos, move: (Long) -> Unit, clear: (Long) -> Unit) {
            var target = row.first().pos.offset(step)
            for ((i, part) in row.withIndex()) {
                if (i == 0 || row[i - 1].state !== RiftMove.arrival(part)) move(target.asLong())
                for (layer in part.cover) {
                    if (part.carries(layer)) move(layer.pos.offset(step).asLong())
                    clear(layer.pos.asLong())
                }
                target = part.pos
            }
            clear(target.asLong())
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
            val forward = readPositions(buf, RiftPlan.MAX_BLOCKS)
            val backward = readPositions(buf, RiftPlan.MAX_BLOCKS - forward.size)
            val air = readPositions(buf, RiftPlan.MAX_BLOCKS + RiftPlan.MAX_EXCAVATION)
            return RiftPreview(id, forward, backward, air)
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
        private const val LIMIT = 2 * RiftTerrain.PER_TICK + RiftPlan.MAX_EXCAVATION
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
