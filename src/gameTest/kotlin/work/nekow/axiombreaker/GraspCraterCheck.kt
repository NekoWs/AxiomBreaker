package work.nekow.axiombreaker

import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.grasp.GraspExcavation
import work.nekow.axiombreaker.grasp.GraspGrip

/** Real block writes and publication on the GameTest server's main thread.
 * The parent fixture supplies a permitted, tracked, otherwise empty volume. */
internal object GraspCraterCheck {
    fun run(grip: GraspGrip, center: Vec3) {
        val level = grip.level
        val radius = 32.0
        val top = BlockPos.containing(center)
        val stone = Blocks.STONE.defaultBlockState()
        val air = Blocks.AIR.defaultBlockState()
        val fixture = BlockPos.betweenClosed(AABB(center, center).inflate(radius))
            .asSequence().filter { p ->
                p.y <= top.y && GraspExcavation.contains(
                    p.x + .5 - center.x, p.y + .5 - center.y, p.z + .5 - center.z, radius
                )
            }.map { it.immutable() }.toList()
        check(fixture.all { grip.sight.valid(it) && level.getBlockState(it).isAir }) {
            "Crater fixture intersects existing terrain or unavailable chunk"
        }
        // A same-state rebuild after submission must survive, even when
        // deeper than the opening passes. Also leave a block outside the rim.
        val rebuilt = top.below(14).east(2)
        val outside = top.east(33)
        check(rebuilt in fixture && level.getBlockState(outside).isAir)
        val flags = Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE
        try {
            for (p in fixture) check(level.setBlock(p, stone, flags))
            level.setBlock(outside, stone, flags)
            val start = System.nanoTime()
            GraspExcavation.submit(grip, center, radius)
            val submitted = System.nanoTime()
            level.setBlock(rebuilt, air, flags)
            level.setBlock(rebuilt, stone, flags)
            val durations = mutableListOf<Double>()
            var remaining = fixture.size - 1
            var firstSurfaceRemaining = -1
            val surface = fixture.filter { it.y == top.y }
            while (remaining > 0 && durations.size < 60) {
                val before = System.nanoTime()
                GraspExcavation.advance(level)
                durations += (System.nanoTime() - before) / 1e6
                remaining = fixture.count { it != rebuilt && !level.getBlockState(it).isAir }
                if (durations.size == 1) firstSurfaceRemaining = surface.count { !level.getBlockState(it).isAir }
            }
            check(remaining == 0 && level.getBlockState(rebuilt) === stone && level.getBlockState(outside) === stone)
            println("AXIOM_CRATER cells=${fixture.size} submitMs=${(submitted-start)/1e6} ticks=${durations.size} " +
                "totalMs=${durations.sum()} worstTickMs=${durations.maxOrNull()} " +
                "surfaceFirst=${surface.size-firstSurfaceRemaining}/${surface.size} passes=${durations}")
        } finally {
            for (p in fixture) if (!level.getBlockState(p).isAir) level.setBlock(p, air, flags)
            level.setBlock(outside, air, flags)
        }
    }
}
