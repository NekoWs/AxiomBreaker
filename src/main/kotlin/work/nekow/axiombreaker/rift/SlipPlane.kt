package work.nekow.axiombreaker.rift

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.roundToInt

/** Split through the block layer touched by the blade. A single rounded
 * vector keeps every wall, roof and detached piece on a bank in register. */
internal class SlipPlane(val cut: RiftPlane) {
    val normal = if (cut.reverseBank) cut.normal.reverse() else cut.normal
    private val underside = -.5 * maxOf(abs(normal.x), abs(normal.y), abs(normal.z)) - 1e-6
    private val separation: Double
    val step: BlockPos
    val opposite: BlockPos

    init {
        val along = if (cut.reverseLift) cut.along.reverse() else cut.along
        val shift = along.scale(11.0).add(normal.scale(6.0))
        step = BlockPos(shift.x.roundToInt(), shift.y.roundToInt(), shift.z.roundToInt())
        opposite = BlockPos(-step.x, -step.y, -step.z)
        separation = step.x * normal.x + step.y * normal.y + step.z * normal.z
    }

    // No translated bank can arrive between these two final planes.
    fun inGap(pos: BlockPos): Boolean {
        val d = Vec3.atCenterOf(pos).subtract(cut.eye).dot(normal) - underside
        return d >= -separation && d < separation
    }

    fun stepAt(pos: BlockPos) =
        if (Vec3.atCenterOf(pos).subtract(cut.eye).dot(normal) >= underside) step else opposite

    // Extrude the fan along the normal to keep roofs over their walls.
    fun includes(pos: BlockPos, aboveContact: Boolean = false): Boolean {
        val d = Vec3.atCenterOf(pos).subtract(cut.eye)
        if (abs(d.dot(normal)) > 96.0) return false
        // Looking down can project the top of a wall behind the eye.
        // Keep it with its already intersected base, within both limits.
        if (aboveContact && d.y <= 96.0) return true
        val z = d.dot(cut.forward)
        val x = d.dot(cut.along)
        return z >= RiftPlane.NEAR - .004 && abs(x) <= z * RiftPlane.SPREAD + .004 &&
            z * z + x * x <= cut.reach * cut.reach + .4
    }
}
