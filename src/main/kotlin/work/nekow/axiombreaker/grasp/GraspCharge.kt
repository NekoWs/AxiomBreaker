package work.nekow.axiombreaker.grasp

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3

/** A sample is a skin for an orbiting object. It is never placed in the world. */
internal data class GraspShard(val pos: BlockPos, val state: BlockState) {
    companion object {
        const val MAX = 512
        val codec: Codec<GraspShard> = RecordCodecBuilder.create { b ->
            b.group(BlockPos.CODEC.fieldOf("pos").forGetter(GraspShard::pos),
                BlockState.CODEC.fieldOf("state").forGetter(GraspShard::state)).apply(b, ::GraspShard)
        }

        fun index(i: Int, size: Int, target: Int) = (2 * i + 1) * target / (2 * size)

        inline fun sample(order: List<BlockPos>, target: Int, state: (Int) -> BlockState): List<GraspShard> {
            val size = minOf(MAX, target, order.size)
            return List(size) { i ->
                val j = index(i, size, target)
                GraspShard(order[j], state(j))
            }
        }
    }
}

/** The paid portion survives even once the last real block is gone. Only
 * unspent blocks remain in the mark's spatial index and collision geometry. */
internal data class GraspCharge(val ticks: Int, val spent: Int, val target: Int, val focus: Vec3,
                                val shards: List<GraspShard>) {
    companion object {
        val codec: Codec<GraspCharge> = RecordCodecBuilder.create { b ->
            b.group(Codec.intRange(1, Grasp.DRAW - 1).fieldOf("ticks").forGetter(GraspCharge::ticks),
                Codec.intRange(0, Grasp.CAPACITY).fieldOf("spent").forGetter(GraspCharge::spent),
                Codec.intRange(1, Grasp.CAPACITY).fieldOf("target").forGetter(GraspCharge::target),
                Vec3.CODEC.fieldOf("focus").forGetter(GraspCharge::focus),
                GraspShard.codec.listOf(0, GraspShard.MAX).fieldOf("shards").forGetter(GraspCharge::shards)
            ).apply(b, ::GraspCharge)
        }
    }
}
