package work.nekow.axiombreaker.rift

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ChunkTrackingView
import net.minecraft.server.level.FullChunkStatus
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.LevelChunk

/** A cast may use only chunks already sent to this player. Keep the release
 * set fixed and recheck tracking before writes. Looking up a chunk never adds
 * a ticket and a later teleport cannot extend the strike. */
internal class RiftSight(private val caster: ServerPlayer) {
    private val chunks = Long2ObjectOpenHashMap<LevelChunk>()

    init {
        val view = caster.chunkTrackingView
        val source = caster.level().chunkSource
        view.forEach { pos ->
            if (tracked(caster, pos.x, pos.z)) {
                val chunk = source.getChunkNow(pos.x, pos.z)
                if (chunk != null && chunk.fullStatus.isOrAfter(FullChunkStatus.BLOCK_TICKING))
                    chunks.put(ChunkPos.pack(pos.x, pos.z), chunk)
            }
        }
    }

    fun chunk(x: Int, z: Int): LevelChunk? = chunks.get(ChunkPos.pack(x shr 4, z shr 4))

    val loaded: Collection<LevelChunk> get() = chunks.values

    fun valid(pos: BlockPos): Boolean {
        val chunk = chunk(pos.x, pos.z) ?: return false
        val cx = pos.x shr 4
        val cz = pos.z shr 4
        return tracked(caster, cx, cz) && chunk.fullStatus.isOrAfter(FullChunkStatus.BLOCK_TICKING) &&
            caster.level().chunkSource.getChunkNow(cx, cz) === chunk
    }

    companion object {
        fun reach(player: ServerPlayer): Int {
            val view = player.chunkTrackingView as? ChunkTrackingView.Positioned ?: return 32
            // The view is measured from chunk centres. Allow the opposite
            // corners of the edge chunks; actual visibility is checked below.
            return (view.viewDistance().coerceIn(2, 32) + 2) * 16
        }

        fun tracked(player: ServerPlayer, x: Int, z: Int) = player.chunkTrackingView.isInViewDistance(x, z) &&
            player.level().chunkSource.chunkMap.isChunkTracked(player, x, z)

        fun tracked(player: ServerPlayer, pos: BlockPos) = tracked(player, pos.x shr 4, pos.z shr 4)
    }
}
