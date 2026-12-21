package work.nekow.axiombreaker.grasp

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.neoforged.neoforge.network.PacketDistributor
import work.nekow.axiombreaker.rift.RiftSight
import java.util.BitSet

/** Exact cleared voxels. A fully solid slice costs only the section key
 * and two occupancy words, even when it contained a thousand blocks. */
internal class GraspHeat(val section: Long, val removed: BitSet) : CustomPacketPayload {
    override fun type() = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<GraspHeat>(Identifier.fromNamespaceAndPath("axiombreaker", "grasp_heat"))
        val codec = object : StreamCodec<FriendlyByteBuf, GraspHeat> {
            override fun encode(buf: FriendlyByteBuf, packet: GraspHeat) {
                val words = packet.removed.toLongArray()
                require(words.size <= 64)
                var full = 0L
                var mixed = 0L
                for (i in words.indices) when (words[i]) {
                    -1L -> full = full or (1L shl i)
                    0L -> Unit
                    else -> mixed = mixed or (1L shl i)
                }
                buf.writeLong(packet.section).writeLong(full).writeLong(mixed)
                for (word in words) if (word != 0L && word != -1L) buf.writeLong(word)
            }

            override fun decode(buf: FriendlyByteBuf): GraspHeat {
                val section = buf.readLong()
                val full = buf.readLong()
                val mixed = buf.readLong()
                require(full and mixed == 0L)
                val words = LongArray(64) { i ->
                    when {
                        full and (1L shl i) != 0L -> -1L
                        mixed and (1L shl i) != 0L -> buf.readLong()
                        else -> 0L
                    }
                }
                return GraspHeat(section, BitSet.valueOf(words))
            }
        }

        fun collect(positions: Collection<BlockPos>, cleared: (BlockPos) -> Boolean): Collection<GraspHeat> {
            val sections = Long2ObjectOpenHashMap<GraspHeat>()
            for (p in positions) {
                if (!cleared(p)) continue
                val key = SectionPos.asLong(p)
                val cell = ((p.y and 15) shl 8) or ((p.z and 15) shl 4) or (p.x and 15)
                sections.getOrPut(key) { GraspHeat(key, BitSet(4096)) }.removed.set(cell)
            }
            return sections.values
        }

        fun publish(level: ServerLevel, positions: Collection<BlockPos>) {
            if (level.players().isEmpty()) return
            val cuts = collect(positions) { level.isLoaded(it) && level.getBlockState(it).isAir }
            for (packet in cuts) for (viewer in level.players()) {
                if (RiftSight.tracked(viewer, SectionPos.x(packet.section), SectionPos.z(packet.section)))
                    PacketDistributor.sendToPlayer(viewer, packet)
            }
        }
    }
}
