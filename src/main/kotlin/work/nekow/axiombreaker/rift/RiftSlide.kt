package work.nekow.axiombreaker.rift

import net.minecraft.core.BlockPos
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/** Pick a lattice translation parallel to the blade, without driving the
 * moving bank through the stationary one. A vertical stroke lifts a side. */
internal class SlipPlane(val cut: RiftPlane) {
    val normal: Vec3
    val step: BlockPos
    private val underside: Double

    init {
        val n = cut.normal
        normal = if (cut.reverseBank) n.reverse() else n
        underside = -.5 * maxOf(abs(n.x), abs(n.y), abs(n.z)) - 1e-6
        val along = if (cut.reverseLift) cut.along.reverse() else cut.along
        var best = Double.POSITIVE_INFINITY
        var move = BlockPos.ZERO
        for (x in -7..7) for (y in -7..7) for (z in -7..7) {
            val lengthSq = x * x + y * y + z * z
            if (lengthSq !in 20..55) continue
            val delta = Vec3(x.toDouble(), y.toDouble(), z.toDouble())
            val rise = normal.dot(delta)
            if (rise < -.015 || along.dot(delta) < .86 * sqrt(lengthSq.toDouble())) continue
            val cost = delta.distanceToSqr(along.scale(6.0)) + 15 * rise * rise
            if (cost < best) {
                best = cost
                move = BlockPos(x, y, z)
            }
        }
        step = move
    }

    // The fan is extruded along its normal, not radially from the player.
    // This keeps roofs over their walls and prevents a spherical bite.
    fun includes(pos: BlockPos): Boolean {
        val d = Vec3.atCenterOf(pos).subtract(cut.eye)
        val height = d.dot(normal)
        if (height < underside || height > 40.0) return false
        val z = d.dot(cut.forward)
        val x = d.dot(cut.along)
        return z >= RiftPlane.NEAR - .004 && abs(x) <= z * RiftPlane.SPREAD + .004 &&
            z * z + x * x <= RiftPlane.RANGE * RiftPlane.RANGE + .4
    }
}

/** Each entry describes a confirmed move. Clients never supply block IDs or
 * positions. The normal block updates still own the final states and collision. */
internal class RiftSlide(
    val id: Long, val origin: BlockPos, val step: BlockPos, val normal: Vec3,
    val parts: List<Part>,
) : CustomPacketPayload {
    class Part(val pos: BlockPos, val state: BlockState)
    override fun type() = TYPE

    companion object {
        const val LIMIT = 4096
        val TYPE = CustomPacketPayload.Type<RiftSlide>(Identifier.fromNamespaceAndPath("axiombreaker", "rift_slide"))
        val codec = object : StreamCodec<FriendlyByteBuf, RiftSlide> {
            override fun encode(buf: FriendlyByteBuf, packet: RiftSlide) {
                buf.writeLong(packet.id)
                buf.writeBlockPos(packet.origin)
                buf.writeBlockPos(packet.step)
                Vec3.STREAM_CODEC.encode(buf, packet.normal)
                require(packet.parts.size in 1..LIMIT)
                buf.writeVarInt(packet.parts.size)
                for (part in packet.parts) {
                    val pos = part.pos.subtract(packet.origin)
                    buf.writeByte(pos.x)
                    buf.writeByte(pos.y)
                    buf.writeByte(pos.z)
                    buf.writeVarInt(Block.getId(part.state))
                }
            }
            override fun decode(buf: FriendlyByteBuf): RiftSlide {
                val id = buf.readLong()
                val origin = buf.readBlockPos()
                val step = buf.readBlockPos()
                val normal = Vec3.STREAM_CODEC.decode(buf)
                val n = buf.readVarInt()
                require(n in 1..LIMIT)
                val parts = List(n) {
                    val pos = origin.offset(buf.readByte().toInt(), buf.readByte().toInt(), buf.readByte().toInt())
                    Part(pos, Block.stateById(buf.readVarInt()))
                }
                return RiftSlide(id, origin, step, normal, parts)
            }
        }
    }
}
