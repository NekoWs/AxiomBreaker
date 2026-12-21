package work.nekow.axiombreaker

import com.mojang.authlib.GameProfile
import io.netty.buffer.Unpooled
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.gametest.framework.FunctionGameTestInstance
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.gametest.framework.TestData
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.common.util.FakePlayerFactory
import net.neoforged.neoforge.event.RegisterGameTestsEvent
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent
import net.neoforged.neoforge.event.level.BlockEvent
import net.neoforged.neoforge.event.level.block.BreakBlockEvent
import work.nekow.axiombreaker.rift.RiftControl
import work.nekow.axiombreaker.rift.RiftMove
import work.nekow.axiombreaker.rift.RiftPlane
import work.nekow.axiombreaker.rift.RiftSignal
import work.nekow.axiombreaker.rift.RiftSlide
import work.nekow.axiombreaker.rift.RiftStaff
import work.nekow.axiombreaker.rift.RiftTerrain
import work.nekow.axiombreaker.rift.SlipPlane
import java.util.UUID
import java.util.function.Consumer
import kotlin.math.floor

@EventBusSubscriber(modid = "axiombreaker")
object RiftCheck {
    @JvmStatic @SubscribeEvent
    fun register(event: RegisterGameTestsEvent) {
        val name = id("rift")
        val environment = event.registerEnvironment(name)
        val data = TestData(environment, Identifier.withDefaultNamespace("empty"), 40, 0, true)
        event.registerTest(name, object : FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, name), data) {
            override fun run(helper: GameTestHelper) {
                geometry()
                cast(helper)
            }
        })
    }

    private fun id(path: String) = Identifier.fromNamespaceAndPath("axiombreaker", path)

    private fun geometry() {
        val eye = Vec3(2.5, 123.5, 5.5)
        val a = Vec3(-.25, .0, 1.0)
        val b = Vec3(.25, .0, 1.0)
        val plane = RiftPlane.between(eye, a, b)!!
        val reversed = RiftPlane.between(eye, b, a)!!
        check(plane.along.dot(reversed.along) < -.999)
        check(plane.normal.dot(reversed.normal) < -.999)
        check(SlipPlane(plane).step == BlockPos(6, 0, 0))
        check(SlipPlane(reversed).step == BlockPos(-6, 0, 0))
        check(SlipPlane(plane).normal.dot(SlipPlane(reversed).normal) > .999)
        check(SlipPlane(plane).includes(BlockPos.containing(eye).offset(0, 40, 10)))
        check(!SlipPlane(plane).includes(BlockPos.containing(eye).offset(0, 41, 10)))
        check(RiftPlane.between(eye, a, a) == null)
        check(RiftPlane.between(eye, Vec3.ZERO, b) == null)
        check(RiftPlane.between(eye, a, a.reverse()) == null)
        check(RiftPlane.between(eye, a, Vec3(-.24, .0, 1.0)) == null)
        fun cells(p: RiftPlane): Set<BlockPos> {
            val positions = mutableSetOf<BlockPos>()
            RiftTerrain.visit(p) { pos, _ -> check(positions.add(pos)) }
            return positions
        }
        val sampled = cells(plane)
        check(sampled == cells(reversed) && sampled.all { it.y == 123 })
        check(eye.add(.0, .0, 5.0).let(BlockPos::containing) in sampled)
        check(eye.add(.0, .0, -5.0).let(BlockPos::containing) !in sampled)
        // Use the game's actual trigonometry, and a standing player's eye
        // height offset from the block centre. Both outer edges are inclusive.
        val horizontal = RiftPlane.between(eye.add(.0, .12, .0), Entity.calculateViewVector(0f, -10f),
            Entity.calculateViewVector(0f, 10f))!!
        val expected = buildSet {
            for (z in 2..56) for (x in -56..56) {
                if (x * x + z * z <= 56 * 56 && kotlin.math.abs(x) <= z * 1.75)
                    add(BlockPos.containing(eye).offset(x, 0, z))
            }
        }
        check(cells(horizontal) == expected)
        val vertical = RiftPlane.between(eye, Vec3(.0, -.25, 1.0), Vec3(.0, .25, 1.0))!!
        check(cells(vertical).all { it.x == 2 })
        check(SlipPlane(vertical).step == BlockPos(0, 6, 0))
        val diagonal = Vec3(.26, -.34, 1.0)
        val tilted = RiftPlane.between(eye, a, diagonal)!!
        val slip = SlipPlane(tilted)
        check(kotlin.math.abs(Vec3.atLowerCornerOf(slip.step).dot(tilted.normal)) < 1)
        val sloped = cells(tilted)
        check(sloped.isNotEmpty() && sloped == cells(RiftPlane.between(eye, diagonal, a)!!))
        for (pos in sloped) {
            val delta = Vec3.atCenterOf(pos).subtract(eye)
            check(tilted.contains(delta) && kotlin.math.abs(delta.dot(tilted.normal)) <= .50001)
        }
        val buffer = FriendlyByteBuf(Unpooled.buffer())
        try {
            for (phase in RiftSignal.Phase.entries) {
                val signal = RiftSignal(34, phase, eye, a, b, 15327)
                RiftSignal.codec.encode(buffer, signal)
                check(RiftSignal.codec.decode(buffer) == signal)
            }
            for (cancel in listOf(true, false)) {
                val control = RiftControl(15327, cancel)
                RiftControl.codec.encode(buffer, control)
                check(RiftControl.codec.decode(buffer) == control)
            }
            val piece = RiftSlide.Part(BlockPos(-43, 132, -4), Blocks.GRANITE.defaultBlockState())
            val slide = RiftSlide(985, BlockPos.containing(eye), slip.step, slip.normal, listOf(piece))
            RiftSlide.codec.encode(buffer, slide)
            val copy = RiftSlide.codec.decode(buffer)
            check(copy.id == 985L && copy.normal == slip.normal && copy.step == slip.step)
            check(copy.parts.single().pos == piece.pos && copy.parts.single().state === piece.state)
            check(!buffer.isReadable)
        } finally {
            buffer.release()
        }
    }

    private fun cast(helper: GameTestHelper) {
        val level = helper.level
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomRift]"))
        val stack = ItemStack(BuiltInRegistries.ITEM.getValue(id("rift")))
        val other = ItemStack(BuiltInRegistries.ITEM.getValue(id("hoarfrost")))
        check(stack.item is RiftStaff && !other.isEmpty)
        val main = InteractionHand.MAIN_HAND
        val off = InteractionHand.OFF_HAND
        val cooldown = player.cooldowns.getCooldownGroup(stack)
        check(cooldown == player.cooldowns.getCooldownGroup(other))
        val rule = RiftTerrain.enabled.get()
        val originalRule = level.gameRules.get(rule)
        check(!originalRule)
        val template = helper.absoluteVec(Vec3(.5, 100.0, .5))
        val root = Vec3(floor(template.x / 16) * 16 + 8.5, template.y, floor(template.z / 16) * 16 + 2.5)
        player.snapTo(root, 15f, 0f)
        val eye = player.eyePosition
        val origin = BlockPos.containing(eye)
        val stone = origin.offset(0, 0, 4)
        val protected = origin.offset(0, 0, 6)
        val bedrock = origin.offset(2, 0, 4)
        val chest = origin.offset(-2, 0, 4)
        val water = origin.offset(4, 0, 4)
        val missed = origin.offset(0, 2, 4)
        val below = origin.offset(0, -1, 4)
        val behind = origin.offset(0, 0, -3)
        val samples = mapOf(stone to Blocks.STONE, protected to Blocks.STONE, bedrock to Blocks.BEDROCK,
            chest to Blocks.CHEST, chest.west() to Blocks.OAK_PLANKS, water to Blocks.WATER,
            missed to Blocks.STONE, below to Blocks.STONE, behind to Blocks.STONE)
        val landing = stone.east(6)
        val strip = origin.south(8)
        val wall = buildMap {
            for (x in -6..0) for (y in 0..3) {
                val block = when {
                    y == 3 -> Blocks.QUARTZ_BLOCK
                    x == -6 -> Blocks.GRANITE
                    x == 0 -> Blocks.DEEPSLATE
                    else -> Blocks.BRICKS
                }
                put(strip.offset(x, y, 0), block.defaultBlockState())
            }
        }
        val original = (samples.keys + landing + stone.above() + protected.east(6) + wall.keys + wall.keys.map { it.east(6) })
            .associateWith(level::getBlockState)
        check(original.values.all { it.isAir }) { "Rift test region is occupied" }
        val hit = helper.spawnWithNoFreeWill(EntityTypes.COW, helper.relativeVec(root.add(.0, .6, 3.0))).apply {
            snapTo(root.add(.0, .6, 3.0))
            setNoGravity(true)
            getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 100.0
            health = 100f
        }
        val miss = helper.spawnWithNoFreeWill(EntityTypes.COW, helper.relativeVec(root.add(.0, 4.0, 3.0))).apply {
            snapTo(root.add(.0, 4.0, 3.0))
            setNoGravity(true)
        }
        val bus = NeoForge.EVENT_BUS
        var preventRelease = false
        val stop = Consumer<LivingEntityUseItemEvent.Stop> { event ->
            if (preventRelease && event.entity === player) event.isCanceled = true
        }
        var vetoed = false
        var disableOnBreak = false
        var attempts = 0
        var denyPlacement = false
        var rejected = false
        var denyOverlap = false
        var attach = false
        val place = Consumer<BlockEvent.EntityPlaceEvent> { event ->
            if (event.entity === player && event.pos == strip && denyOverlap) event.isCanceled = true
            if (event.entity === player && event.pos == landing && attach)
                level.setBlockAndUpdate(stone.above(), Blocks.CHEST.defaultBlockState())
            if (event.entity === player && denyPlacement && event.pos == landing) {
                check(event.placedBlock.`is`(Blocks.STONE) && event.blockSnapshot.state.isAir)
                event.isCanceled = true
                rejected = true
            }
        }
        val veto = Consumer<BreakBlockEvent> { event ->
            if (event.player === player && disableOnBreak) {
                attempts++
                level.gameRules.set(rule, false, level.server)
            }
            if (event.player === player && event.pos == protected) {
                vetoed = true
                event.isCanceled = true
            }
        }

        fun clearCooldown() = player.cooldowns.removeCooldown(cooldown)
        fun begin(hand: InteractionHand) {
            player.snapTo(root, 15f, 0f)
            check(player.getItemInHand(hand).use(level, player, hand).consumesAction())
            check(player.isUsingItem && player.usedItemHand == hand)
        }
        fun turn() = player.snapTo(root, -15f, 0f)
        fun release() {
            turn()
            player.releaseUsingItem()
            check(!player.isUsingItem)
        }
        bus.addListener(LivingEntityUseItemEvent.Stop::class.java, stop)
        bus.addListener(BreakBlockEvent::class.java, veto)
        bus.addListener(BlockEvent.EntityPlaceEvent::class.java, place)
        try {
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            check(player.mayBuild())
            player.setItemInHand(main, stack)
            player.setItemInHand(off, other)
            RiftStaff.control(player, RiftControl(37, true))
            check(!player.isUsingItem)
            begin(main)
            RiftStaff.control(player, RiftControl(38, false))
            RiftStaff.control(player, RiftControl(37, true))
            check(player.isUsingItem)
            turn()
            RiftStaff.control(player, RiftControl(38, true))
            check(!player.isUsingItem && !player.cooldowns.isOnCooldown(stack) && hit.health == 100f)
            begin(main)
            player.releaseUsingItem()
            check(!player.cooldowns.isOnCooldown(stack) && hit.health == 100f)
            preventRelease = true
            begin(main)
            release()
            preventRelease = false
            check(!player.cooldowns.isOnCooldown(stack) && hit.health == 100f)
            begin(main)
            player.setItemInHand(main, stack.copy())
            release()
            check(!player.cooldowns.isOnCooldown(stack) && hit.health == 100f)
            player.setItemInHand(main, stack)
            begin(main)
            turn()
            player.stopUsingItem()
            player.releaseUsingItem()
            check(!player.cooldowns.isOnCooldown(stack) && hit.health == 100f)
            begin(main)
            turn()
            player.setItemInHand(main, other)
            RiftStaff.tick(player)
            player.releaseUsingItem()
            check(!player.cooldowns.isOnCooldown(stack) && hit.health == 100f)
            player.setItemInHand(main, stack)
            player.gameMode.changeGameModeForPlayer(GameType.SPECTATOR)
            check(stack.use(level, player, main) == InteractionResult.FAIL)
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            for ((pos, block) in samples) level.setBlockAndUpdate(pos, block.defaultBlockState())
            val missedHealth = miss.health
            begin(main)
            release()
            check(hit.health == 45f && miss.health == missedHealth) { "Rift damage was delayed or hit outside the cut" }
            check(player.cooldowns.isOnCooldown(stack) && player.cooldowns.isOnCooldown(other))
            check(stack.use(level, player, main) == InteractionResult.FAIL)
            check(level.getBlockState(stone).`is`(Blocks.STONE))
            // Run the terrain queue with the rule disabled and no world tick in between.
            RiftTerrain.advance(level)
            check(level.getBlockState(stone).`is`(Blocks.STONE))
            hit.discard()
            miss.discard()
            clearCooldown()
            level.gameRules.set(rule, true, level.server)
            player.setItemInHand(main, other)
            player.setItemInHand(off, stack)
            player.gameMode.changeGameModeForPlayer(GameType.ADVENTURE)
            begin(off)
            release()
            RiftTerrain.advance(level)
            check(level.getBlockState(stone).`is`(Blocks.STONE))
            clearCooldown()
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            val slot = player.inventory.selectedSlot
            val plane = SlipPlane(RiftPlane.between(eye, Vec3(-.25, .0, 1.0), Vec3(.25, .0, 1.0))!!)
            val job = RiftTerrain.Slice(player, off, stack, plane, ArrayDeque())
            for (unsafe in listOf(Blocks.TNT, Blocks.SPONGE, Blocks.CARVED_PUMPKIN, Blocks.JACK_O_LANTERN,
                Blocks.SAND, Blocks.PISTON, Blocks.CHEST, Blocks.BEDROCK, Blocks.WATER)) {
                check(!RiftMove.movable(level, stone, unsafe.defaultBlockState())) { "Unsafe material: $unsafe" }
            }
            fun checkRollback(cost: Int, vararg positions: BlockPos) {
                val row = positions.map { RiftSlide.Part(it, level.getBlockState(it)) }
                val target = positions.first().east(6)
                var writes = 0
                check(RiftMove.commit(level, job, row) { writes += it } == 0)
                check(cost == writes && level.getBlockState(target).isAir)
                check(row.all { level.getBlockState(it.pos) === it.state })
            }
            val guard = helper.spawnWithNoFreeWill(EntityTypes.COW, helper.relativeVec(Vec3.atBottomCenterOf(landing)))
            try {
                guard.snapTo(Vec3.atBottomCenterOf(landing))
                checkRollback(0, stone)
            } finally {
                guard.discard()
            }
            val frame = ItemFrame(level, stone.north(), Direction.NORTH)
            try {
                frame.setItem(ItemStack(Items.DIAMOND), false)
                check(level.addFreshEntity(frame) && frame.survives())
                checkRollback(0, stone)
                check(frame.survives() && frame.item.`is`(Items.DIAMOND))
            } finally {
                frame.discard()
            }
            level.setBlockAndUpdate(stone.above(), Blocks.TORCH.defaultBlockState())
            checkRollback(4, stone)
            check(level.getBlockState(stone.above()).`is`(Blocks.TORCH))
            level.setBlockAndUpdate(stone.above(), Blocks.AIR.defaultBlockState())
            attach = true
            checkRollback(4, stone)
            attach = false
            check(level.getBlockState(stone.above()).`is`(Blocks.CHEST))
            level.setBlockAndUpdate(stone.above(), Blocks.AIR.defaultBlockState())
            begin(off)
            player.inventory.selectedSlot = (slot + 1) % 9
            release()
            player.inventory.selectedSlot = slot
            check(!player.cooldowns.isOnCooldown(stack))
            // A queued action must honour changes made between release and the
            // level tick, even if the same item type is still equipped.
            fun interrupted(change: () -> Unit) {
                begin(off)
                release()
                check(player.cooldowns.isOnCooldown(stack))
                change()
                RiftTerrain.advance(level)
                clearCooldown()
                check(level.getBlockState(stone).`is`(Blocks.STONE) && !vetoed)
            }
            interrupted { level.gameRules.set(rule, false, level.server) }
            level.gameRules.set(rule, true, level.server)
            interrupted { player.setItemInHand(off, stack.copy()) }
            player.setItemInHand(off, stack)
            interrupted { player.inventory.selectedSlot = (slot + 1) % 9 }
            player.inventory.selectedSlot = slot
            interrupted { player.setItemInHand(main, other.copy()) }
            player.setItemInHand(main, other)
            interrupted { player.gameMode.changeGameModeForPlayer(GameType.ADVENTURE) }
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            interrupted { disableOnBreak = true }
            check(attempts == 1 && !level.gameRules.get(rule))
            disableOnBreak = false
            level.gameRules.set(rule, true, level.server)
            begin(off)
            release()
            level.setBlockAndUpdate(stone, Blocks.GRANITE.defaultBlockState())
            RiftTerrain.advance(level)
            check(level.getBlockState(stone).`is`(Blocks.GRANITE) && vetoed)
            level.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState())
            clearCooldown()
            denyPlacement = true
            begin(off)
            release()
            RiftTerrain.advance(level)
            check(rejected && level.getBlockState(stone).`is`(Blocks.STONE) && level.getBlockState(landing).isAir)
            denyPlacement = false
            clearCooldown()
            begin(off)
            release()
            level.setBlockAndUpdate(landing, Blocks.DIAMOND_BLOCK.defaultBlockState())
            RiftTerrain.advance(level)
            check(level.getBlockState(landing).`is`(Blocks.DIAMOND_BLOCK) && level.getBlockState(stone).`is`(Blocks.STONE))
            level.setBlockAndUpdate(landing, Blocks.AIR.defaultBlockState())
            clearCooldown()
            vetoed = false
            begin(off)
            release()
            RiftTerrain.advance(level)
            check(level.getBlockState(stone).isAir) { "Rift did not cut the horizontal plane" }
            check(level.getBlockState(landing).`is`(Blocks.STONE) && level.getBlockState(protected.east(6)).isAir)
            check(level.getEntitiesOfClass(ItemEntity::class.java, AABB(stone).inflate(1.0)).isEmpty())
            check(vetoed)
            for ((pos, block) in samples) {
                if (pos != stone) check(level.getBlockState(pos).`is`(block)) { "Unexpected terrain change at $pos" }
            }
            level.setBlockAndUpdate(landing, Blocks.AIR.defaultBlockState())
            clearCooldown()
            for ((pos, state) in wall) level.setBlockAndUpdate(pos, state)
            denyOverlap = true
            checkRollback(6, strip, strip.west(6))
            denyOverlap = false
            begin(off)
            release()
            RiftTerrain.advance(level)
            for (x in -6..6) for (y in 0..3) {
                val pos = strip.offset(x, y, 0)
                val expected = wall[pos.west(6)] ?: Blocks.AIR.defaultBlockState()
                check(level.getBlockState(pos) === expected) { "Lost, copied, or reordered wall block at $pos" }
            }
        } finally {
            bus.unregister(place)
            bus.unregister(stop)
            bus.unregister(veto)
            player.stopUsingItem()
            RiftTerrain.cancel(player)
            clearCooldown()
            player.setItemInHand(main, ItemStack.EMPTY)
            player.setItemInHand(off, ItemStack.EMPTY)
            hit.discard()
            miss.discard()
            for ((pos, state) in original) level.setBlockAndUpdate(pos, state)
            level.gameRules.set(rule, originalRule, level.server)
        }
        helper.succeed()
    }
}
