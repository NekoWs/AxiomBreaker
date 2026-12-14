package work.nekow.axiombreaker

import net.minecraft.core.BlockPos
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.Shapes
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

internal interface GroundSurface {
    fun peak(radius: Double): Double
    fun floorAt(local: Vec3, radius: Double, bottom: Double, feather: Double = 0.0): Double
}

/** Scene-start collision surfaces, indexed by the world column of the source block. */
internal class GroundProfile(world: Level, origin: Manifestation) : GroundSurface {
    private val center = origin.center
    // Keep the original float yaw for collision tests and the PD stage transform.
    private val yaw = atan2(origin.forward.x, origin.forward.z).toFloat().toDouble()
    private val cosine = cos(yaw)
    private val sine = sin(yaw)
    private val minX = floor(center.x).toInt() - REACH
    private val minZ = floor(center.z).toInt() - REACH
    private val columns = Array(SPAN * SPAN) { mutableListOf<AABB>() }

    init {
        val base = floor(center.y).toInt()
        val low = maxOf(world.minY, base - 32)
        val high = minOf(world.maxY, base + 24)
        val pos = BlockPos.MutableBlockPos()
        val view = LoadedBlocks(world)
        val cube = Shapes.block()
        for (chunkX in (minX shr 4)..((minX + SPAN - 1) shr 4)) {
            for (chunkZ in (minZ shr 4)..((minZ + SPAN - 1) shr 4)) {
                val chunk = view.chunkAt(chunkX, chunkZ) ?: continue
                val sections = chunk.sections
                val firstX = maxOf(minX, chunkX shl 4)
                val lastX = minOf(minX + SPAN - 1, (chunkX shl 4) + 15)
                val firstZ = maxOf(minZ, chunkZ shl 4)
                val lastZ = minOf(minZ + SPAN - 1, (chunkZ shl 4) + 15)
                for (x in firstX..lastX) {
                    for (z in firstZ..lastZ) {
                        val column = columns[index(x, z)]
                        var belowFullBlock = false
                        var y = high
                        while (y >= low) {
                            val section = sections[view.getSectionIndex(y)]
                            if (section.hasOnlyAir()) {
                                if (belowFullBlock) break
                                y = (y and -16) - 1
                                continue
                            }
                            val blockY = y--
                            val state = section.getBlockState(x and 15, blockY and 15, z and 15)
                            if (state.isAir) {
                                if (belowFullBlock) break
                                continue
                            }
                            pos.set(x, blockY, z)
                            val shape = state.getCollisionShape(view, pos)
                            if (shape.isEmpty) {
                                if (belowFullBlock) break
                                continue
                            }
                            if (shape === cube) {
                                if (belowFullBlock) break
                                column.add(AABB(x.toDouble(), blockY.toDouble(), z.toDouble(),
                                    x + 1.0, blockY + 1.0, z + 1.0))
                                belowFullBlock = true
                                continue
                            }
                            for (box in shape.toAabbs()) {
                                val protrudes = box.minX < 0 || box.maxX > 1 || box.minZ < 0 || box.maxZ > 1
                                if (!belowFullBlock || protrudes || box.maxY > 2) {
                                    column.add(box.move(x.toDouble(), blockY.toDouble(), z.toDouble()))
                                }
                            }
                            if (belowFullBlock) break
                            // Preserve protruding shapes immediately under the covering cube.
                            belowFullBlock = Block.isShapeFullBlock(shape)
                        }
                        if (column.size > 1) column.sortByDescending { it.maxY }
                    }
                }
            }
        }
    }

    /** Highest cached collision top intersecting a horizontal disk centered on the target. */
    override fun peak(radius: Double): Double {
        require(radius.isFinite() && radius >= 0)
        val radiusSquared = radius * radius
        val firstX = maxOf(minX, floor(center.x - radius).toInt().coerceAtLeast(minX) - 1)
        val lastX = minOf(minX + SPAN - 1, floor(center.x + radius).toInt().coerceAtMost(minX + SPAN - 1) + 1)
        val firstZ = maxOf(minZ, floor(center.z - radius).toInt().coerceAtLeast(minZ) - 1)
        val lastZ = minOf(minZ + SPAN - 1, floor(center.z + radius).toInt().coerceAtMost(minZ + SPAN - 1) + 1)
        var highest = center.y
        for (x in firstX..lastX) {
            for (z in firstZ..lastZ) {
                for (box in columns[index(x, z)]) {
                    if (box.maxY <= highest) break
                    val dx = maxOf(box.minX - center.x, center.x - box.maxX, 0.0)
                    val dz = maxOf(box.minZ - center.z, center.z - box.maxZ, 0.0)
                    if (dx * dx + dz * dz <= radiusSquared) {
                        highest = box.maxY
                        break
                    }
                }
            }
        }
        return highest - center.y
    }

    /**
     * Tops under the footprint raise its bottom. Outside the footprint the lift tapers
     * over [feather] blocks, so crossing a step does not snap the moving stone upward.
     */
    override fun floorAt(local: Vec3, radius: Double, bottom: Double, feather: Double): Double {
        val x = center.x + local.x * cosine + local.z * sine
        val z = center.z - local.x * sine + local.z * cosine
        val reach = radius + feather
        var result = bottom

        fun consider(box: AABB) {
            val top = box.maxY - center.y
            if (top <= result) return
            val gap = maxOf(box.minX - x, x - box.maxX, box.minZ - z, z - box.maxZ)
            if (gap <= radius) result = top
            else if (gap < reach) {
                result = maxOf(result, bottom + (top - bottom) * ease((reach - gap) / feather))
            }
        }

        // Some collision shapes extend beyond their source block.
        val firstX = maxOf(minX, floor(x - reach).toInt() - 1)
        val lastX = minOf(minX + SPAN - 1, floor(x + reach).toInt() + 1)
        val firstZ = maxOf(minZ, floor(z - reach).toInt() - 1)
        val lastZ = minOf(minZ + SPAN - 1, floor(z + reach).toInt() + 1)
        for (columnX in firstX..lastX) {
            for (columnZ in firstZ..lastZ) {
                for (box in columns[index(columnX, columnZ)]) {
                    if (box.maxY - center.y <= result) break
                    consider(box)
                }
            }
        }
        return result
    }

    private fun index(x: Int, z: Int) = (x - minX) * SPAN + z - minZ

    // Collision shapes can read neighbors. Keep those reads on the same non-loading path.
    private class LoadedBlocks(private val world: Level) : BlockGetter {
        private val source = world.chunkSource
        private val chunks = HashMap<Long, LevelChunk?>()

        fun chunkAt(x: Int, z: Int): LevelChunk? {
            val key = (x.toLong() shl 32) or (z.toLong() and 0xffffffffL)
            if (!chunks.containsKey(key)) chunks[key] = source.getChunkNow(x, z)
            return chunks[key]
        }

        private fun chunkAt(pos: BlockPos): LevelChunk? =
            if (pos.y in minY..maxY) chunkAt(pos.x shr 4, pos.z shr 4) else null

        override fun getMinY() = world.minY
        override fun getHeight() = world.height
        override fun getBlockState(pos: BlockPos) = chunkAt(pos)?.getBlockState(pos) ?: Blocks.AIR.defaultBlockState()
        override fun getFluidState(pos: BlockPos) = getBlockState(pos).fluidState
        override fun getBlockEntity(pos: BlockPos) = chunkAt(pos)?.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK)
    }

    private companion object {
        const val REACH = 21
        const val SPAN = REACH * 2 + 1
    }
}
