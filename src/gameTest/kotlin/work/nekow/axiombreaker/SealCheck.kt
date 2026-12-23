package work.nekow.axiombreaker

import com.mojang.authlib.GameProfile
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.gametest.framework.FunctionGameTestInstance
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.gametest.framework.TestData
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ChunkTrackingView
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.common.util.FakePlayerFactory
import net.neoforged.neoforge.event.RegisterGameTestsEvent
import work.nekow.axiombreaker.rift.RiftSight
import work.nekow.axiombreaker.seal.SealShape
import work.nekow.axiombreaker.seal.SealStaff
import work.nekow.axiombreaker.seal.SealTerrain
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor

@EventBusSubscriber(modid = "axiombreaker")
object SealCheck {
    @JvmStatic @SubscribeEvent
    fun register(event: RegisterGameTestsEvent) {
        val name = id("seal")
        val environment = event.registerEnvironment(name)
        val data = TestData(environment, Identifier.withDefaultNamespace("empty"), 160, 0, true)
        event.registerTest(name, object : FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, name), data) {
            override fun run(helper: GameTestHelper) {
                shape()
                castAndDamage(helper)
            }
        })
    }

    private fun id(path: String) = Identifier.fromNamespaceAndPath("axiombreaker", path)

    private fun shape() {
        check(abs(SealShape.radius(0) - 8.0) < 1e-6) { "radius(0) expected 8, got ${SealShape.radius(0)}" }
        check(abs(SealShape.radius(50) - 40.0) < 1e-6) { "radius(50) expected 40, got ${SealShape.radius(50)}" }
        check(SealShape.tier(7.9) == 1 && SealShape.tier(8.0) == 1)
        check(SealShape.tier(17.9) == 1 && SealShape.tier(18.0) == 2)
        check(SealShape.tier(28.9) == 2 && SealShape.tier(29.0) == 3)
        check(SealShape.tier(39.9) == 3 && SealShape.tier(40.0) == 4)

        val r = 32.0
        val phase = 0.0
        val cosMid = cos(Math.PI / 8.0)
        val sinMid = kotlin.math.sin(Math.PI / 8.0)
        var prev = Int.MAX_VALUE
        for (u in doubleArrayOf(0.20, 0.40, 0.80, 0.95)) {
            val d = SealShape.depth(u * r * cosMid, u * r * sinMid, r, phase)
            check(d <= prev) { "Depth increased outward at u=$u: $d > $prev" }
            prev = d
        }
        val spokeDepth = SealShape.depth(0.40 * r, 0.0, r, phase)
        val plainDepth = SealShape.depth(0.40 * r * cosMid, 0.40 * r * sinMid, r, phase)
        check(spokeDepth - plainDepth >= 2) { "Expected groove >= 2 deeper: spoke=$spokeDepth plain=$plainDepth" }
        check(SealShape.isGroove(0.0, 0.0, r, phase))
        check(SealShape.isGroove(0.62 * r * cosMid, 0.62 * r * sinMid, r, phase))
        check(!SealShape.inside(r + 0.1, 0.0, r))
        check(SealShape.inside(r * 0.99, 0.0, r))

        // Verify cascading varied-scale sky seals & sequential shatter timing from top layer downward.
        val layers = SealShape.skyLayerCount(4)
        check(layers == 8) { "Expected 8 sky layers at tier 4, got $layers" }
        val r0 = SealShape.skyLayerRadius(0, layers, r)
        val r1 = SealShape.skyLayerRadius(1, layers, r)
        val r2 = SealShape.skyLayerRadius(2, layers, r)
        val r3 = SealShape.skyLayerRadius(3, layers, r)
        check(r1 > r0 * 2.0 && r2 < r1 && r3 > r1) {
            "Expected alternating small & colossal sky seals, got $r0, $r1, $r2, $r3"
        }
        var prevShatter = 0.0
        for (i in layers - 1 downTo 0) {
            val st = SealShape.shatterTick(i, layers, r)
            check(st > prevShatter && st < SealShape.IMPACT_TICKS) { "Invalid shatter order at layer $i: $st" }
            prevShatter = st
        }
        check(abs(SealShape.fallY(SealShape.sky(r), 0.0, SealShape.IMPACT_TICKS.toDouble())) < 1e-6)
        check(SealShape.initialRadius(r) < r * 0.35)
        check(SealShape.depth(0.0, 0.0, 40.0, phase) >= 48) {
            "Expected abyssal center depth >= 48 at R=40, got ${SealShape.depth(0.0, 0.0, 40.0, phase)}"
        }
        check(abs(SealShape.blastRadius(r) - 2.0 * r) < 1e-6)
        check(SealShape.outerBlastDepth(r + 2.0, 0.0, r, phase) >= 1)
        check(SealShape.outerBlastDepth(SealShape.outerEdgeRadius(2.0 * r, 0.0, r, phase) + 1.0, 0.0, r, phase) == 0)
    }

    private fun castAndDamage(helper: GameTestHelper) {
        val level = helper.level
        val rule = SealTerrain.enabled.get()
        val originalRule = level.gameRules.get(rule)
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomSealDamage]"))
        val stack = ItemStack(BuiltInRegistries.ITEM.getValue(id("seal")))
        val base = BlockPos.containing(helper.absoluteVec(Vec3(0.5, 160.0, 0.5)))
        val slab = buildList {
            for (x in -14..14) for (z in -14..14) for (y in -2..0) add(base.offset(x, y, z))
        }
        val zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND)!!
        val initialHp = zombie.health

        fun cleanup() {
            zombie.discard()
            SealStaff.clear()
            player.stopUsingItem()
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY)
            player.cooldowns.removeCooldown(player.cooldowns.getCooldownGroup(stack))
            for (pos in slab) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
            level.gameRules.set(rule, originalRule, level.server)
        }

        try {
            level.gameRules.set(rule, false, level.server)
            for (dx in -2..2) for (dz in -2..2) level.getChunk((base.x shr 4) + dx, (base.z shr 4) + dz)
            for (pos in slab) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState())

            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            player.setItemInHand(InteractionHand.MAIN_HAND, stack)
            player.snapTo(Vec3(base.x + 0.5, base.y + 16.0, base.z + 0.5), 0f, -89f)
            player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(), 16))

            // Empty sky click must pass immediately without starting a charge or consuming cooldown.
            check(!stack.use(level, player, InteractionHand.MAIN_HAND).consumesAction()) {
                "Sky click should not start charging"
            }
            check(!player.cooldowns.isOnCooldown(stack)) { "Sky click should not trigger cooldown" }

            // Press while aiming straight down at the slab -> locks ground target;
            // then turn away toward the sky before releasing -> must still cast at the locked ground point!
            player.snapTo(Vec3(base.x + 0.5, base.y + 16.0, base.z + 0.5), 0f, 89.9f)
            zombie.snapTo(Vec3(base.x + 0.5, base.y + 5.0, base.z + 0.5), 0f, 0f)
            zombie.setDeltaMovement(Vec3(0.6, 0.4, 0.0))
            level.addFreshEntity(zombie)

            check(stack.use(level, player, InteractionHand.MAIN_HAND).consumesAction())
            player.snapTo(Vec3(base.x + 0.5, base.y + 16.0, base.z + 0.5), 145f, -75f)
            player.releaseUsingItem()
            check(player.cooldowns.isOnCooldown(stack)) { "Locked ground cast must trigger cooldown even after turning away" }

            helper.runAfterDelay(3L) {
                if (zombie.isAlive) {
                    check(zombie.deltaMovement.y < 0.0) {
                        "Gravity lock should pull airborne target downward, got vy=${zombie.deltaMovement.y}"
                    }
                }
            }

            helper.runAfterDelay((SealShape.ERUPT_TICKS + 3).toLong()) {
                try {
                    check(slab.all { level.getBlockState(it).`is`(Blocks.STONE) }) {
                        "Disabled rule must not break blocks"
                    }
                    check(!zombie.isAlive || zombie.health < initialHp) {
                        "Seal slam/eruption should damage or kill zombie (alive=${zombie.isAlive}, hp=${zombie.health}/$initialHp)"
                    }
                    cleanup()
                    terrainTwoStageAndBlast(helper)
                    helper.succeed()
                } catch (t: Throwable) {
                    cleanup()
                    throw t
                }
            }
        } catch (t: Throwable) {
            cleanup()
            throw t
        }
    }

    private fun terrainTwoStageAndBlast(helper: GameTestHelper) {
        val level = helper.level
        val rule = SealTerrain.enabled.get()
        val originalRule = level.gameRules.get(rule)
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomSealTerrain]"))
        val stack = ItemStack(BuiltInRegistries.ITEM.getValue(id("seal")))
        val base = BlockPos.containing(helper.absoluteVec(Vec3(0.5, 160.0, 0.5)))
        val r = SealShape.R_MIN
        val outerR = ceil(SealShape.blastRadius(r) * 1.06).toInt()
        val maxD = SealShape.maxDepth(r)
        val minY = -maxD - 3
        val outerMinY = -ceil(r * 1.1).toInt() - 2
        val span = outerR + 3
        val fixture = buildList {
            for (x in -span..span) for (z in -span..span) {
                val y0 = if (abs(x) <= ceil(r).toInt() + 1 && abs(z) <= ceil(r).toInt() + 1) minY else outerMinY
                for (y in y0..0) add(base.offset(x, y, z))
            }
        }
        val bedrock = base.offset(1, -2, 0)
        try {
            level.gameRules.set(rule, true, level.server)
            for (dx in -3..3) for (dz in -3..3) level.getChunk((base.x shr 4) + dx, (base.z shr 4) + dz)
            for (pos in fixture) level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2)
            level.setBlock(bedrock, Blocks.BEDROCK.defaultBlockState(), 2)

            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            player.setItemInHand(InteractionHand.MAIN_HAND, stack)
            player.snapTo(Vec3(base.x + 0.5, base.y + 18.0, base.z + 0.5), 0f, 89.9f)
            player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(), 16))

            val surfaceY = base.y + 1
            val center = Vec3(base.x + 0.5, surfaceY.toDouble(), base.z + 0.5)
            val yawPhase = SealStaff.phaseFromYaw(player.yRot).toDouble()
            val sight = RiftSight(player)

            // Stage 1: initial slam carves only the narrow deep shaft, leaving both R and 2R surface intact!
            val smallJob = checkNotNull(SealTerrain.planInitial(player, InteractionHand.MAIN_HAND, stack, center, r, yawPhase, sight))
            SealTerrain.submit(level, smallJob)
            repeat(20) { SealTerrain.advance(level) }
            check(level.getBlockState(BlockPos(base.x, surfaceY - 1, base.z)).isAir) { "Initial puncture should clear center" }
            check(level.getBlockState(base.offset(6, 0, 0)).`is`(Blocks.STONE)) {
                "Inner crater column should still be intact before core eruption"
            }
            check(level.getBlockState(base.offset(12, 0, 0)).`is`(Blocks.STONE)) {
                "Outer 2R surface should look outwardly intact before core eruption"
            }

            // Stage 2: inside-out seismic peeling shockwave — unlocks concentric rings progressively!
            val eruptJob = checkNotNull(SealTerrain.planEruption(player, InteractionHand.MAIN_HAND, stack, center, r, yawPhase, sight))
            SealTerrain.submit(level, eruptJob)
            // After only 4 wave ticks, inner core is peeling open while 1.5R (12 blocks) has NOT been reached yet!
            repeat(4) { SealTerrain.advance(level) }
            val outerCol = base.offset(12, 0, 0)
            check(level.getBlockState(base.offset(3, 0, 0)).isAir) {
                "Inner ring at 3 blocks should already be peeled open by tick 4 of seismic wave"
            }
            check(level.getBlockState(outerCol).`is`(Blocks.STONE)) {
                "Outer 1.5R column at $outerCol must still be intact before the inside-out vibration wave reaches it"
            }
            // Finish rolling the wave all the way to 2R!
            repeat(76) { SealTerrain.advance(level) }

            val centerDepth = SealShape.depth(0.0, 0.0, r, yawPhase)
            for (y in (surfaceY - centerDepth)..(surfaceY - 1)) {
                val p = BlockPos(base.x, y, base.z)
                check(level.getBlockState(p).isAir) { "Center column not cleared at y=$y: ${level.getBlockState(p)}" }
            }
            val floorState = level.getBlockState(BlockPos(base.x, surfaceY - centerDepth - 1, base.z))
            check(floorState.`is`(Blocks.GOLD_BLOCK)) { "Center eye floor must be gold_block, got $floorState" }
            check(level.getBlockState(bedrock).`is`(Blocks.BEDROCK)) { "Bedrock must remain intact" }

            // Confirm outer 2R zone (1.5R = 12 blocks) was peeled open once the vibration wave arrived!
            check(level.getBlockState(outerCol).isAir) {
                "Expected outer 2R terrain at $outerCol to be destroyed by seismic peeling wave, got ${level.getBlockState(outerCol)}"
            }
            val beyond = base.offset(outerR + 2, 0, 0)
            check(level.getBlockState(beyond).`is`(Blocks.STONE)) {
                "Ground beyond 2R blast edge must remain untouched, got ${level.getBlockState(beyond)}"
            }
            check(floor(r) == SealShape.R_MIN)
            println("Seal 2-stage abyssal & 2R subterranean blast test passed: R=$r outerR=$outerR centerDepth=$centerDepth")
        } finally {
            SealTerrain.clear()
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY)
            for (pos in fixture) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2)
            level.gameRules.set(rule, originalRule, level.server)
        }
    }
}
