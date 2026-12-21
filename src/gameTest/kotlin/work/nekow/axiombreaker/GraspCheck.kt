package work.nekow.axiombreaker

import com.mojang.authlib.GameProfile
import com.mojang.serialization.JsonOps
import io.netty.buffer.Unpooled
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.gametest.framework.FunctionGameTestInstance
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.gametest.framework.TestData
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ChunkTrackingView
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.level.block.state.properties.SlabType
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.common.util.FakePlayerFactory
import net.neoforged.neoforge.event.RegisterGameTestsEvent
import net.neoforged.neoforge.event.level.block.BreakBlockEvent
import net.neoforged.neoforge.event.level.BlockEvent
import work.nekow.axiombreaker.grasp.*
import java.util.UUID
import java.util.function.Consumer
import kotlin.math.atan
import kotlin.math.floor

@EventBusSubscriber(modid = "axiombreaker")
object GraspCheck {
    private fun id(path: String) = Identifier.fromNamespaceAndPath("axiombreaker", path)

    @JvmStatic @SubscribeEvent
    fun register(event: RegisterGameTestsEvent) {
        val name = id("grasp")
        val environment = event.registerEnvironment(name)
        val data = TestData(environment, Identifier.withDefaultNamespace("empty"), 40, 0, true)
        event.registerTest(name, object : FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, name), data) {
            override fun run(helper: GameTestHelper) {
                try {
                    protocol()
                    terrain(helper)
                } catch (e: IllegalStateException) {
                    error("${e.message} @ ${e.stackTrace.firstOrNull()}")
                }
                helper.succeed()
            }
        })
    }

    private fun protocol() {
        val owner = UUID.randomUUID()
        val anchor = BlockPos(-140, 84, 94)
        val cells = BlockPos.betweenClosed(anchor.offset(-4,-8,-4), anchor.offset(4,8,4))
            .map { it.asLong() }.toLongArray()
        check(cells.size == Grasp.CAPACITY)
        val buf = FriendlyByteBuf(Unpooled.buffer())
        try {
            for (phase in GraspSignal.Phase.entries) {
                val signal = GraspSignal(owner, phase, anchor, 14, cells.size, cells,
                    if (phase == GraspSignal.Phase.LIFT) 22f else 0f,
                    if (phase == GraspSignal.Phase.LIFT) 21.0 else .0,
                    if (phase == GraspSignal.Phase.CHARGE) 17 else 0,
                    if (phase == GraspSignal.Phase.CHARGE) Vec3(1.0, 2.0, -8.0) else Vec3.ZERO)
                GraspSignal.codec.encode(buf, signal)
                val decoded = GraspSignal.codec.decode(buf)
                check(decoded.copy(positions = signal.positions) == signal)
                check(decoded.positions.contentEquals(signal.positions) && !buf.isReadable)
            }
            val shot = GraspShot(owner, Vec3(.5,84.0,94.5), Vec3(9.0,62.0,23.0), 1, true)
            GraspShot.codec.encode(buf, shot)
            check(GraspShot.codec.decode(buf) == shot && !buf.isReadable)
            for (cancel in listOf(false,true)) {
                val control = GraspControl(23, cancel)
                GraspControl.codec.encode(buf, control)
                check(GraspControl.codec.decode(buf) == control)
            }
            val denied = GraspDenied(23)
            GraspDenied.codec.encode(buf, denied)
            check(GraspDenied.codec.decode(buf) == denied && !buf.isReadable)
        } finally {
            buf.release()
        }

        val mark = GraspMark(anchor, 14, 9, linkedMapOf(
            anchor to Blocks.STONE.defaultBlockState(), anchor.below() to Blocks.IRON_ORE.defaultBlockState()))
        val encoded = GraspMark.codec.encodeStart(JsonOps.INSTANCE, mark).getOrThrow()
        val decoded = GraspMark.codec.parse(JsonOps.INSTANCE, encoded).getOrThrow()
        check(decoded.anchor == mark.anchor && decoded.lift == mark.lift &&
            decoded.total == mark.total && decoded.cells == mark.cells)
        check(Grasp.converted(14, 729, 729) == 216)
        check(Grasp.converted(1, 729, 729) == 1 && Grasp.converted(45, 729, 729) == 729)
        check(Grasp.converted(0, 1, 1) == 0 && Grasp.converted(1, 1, 1) == 1)
        check(Grasp.height(18f, 18f, 23.0, 32) == .0)
        check(Grasp.height(18f, -90f, 23.0, 32) == 32.0)
        check(Grasp.height(90f, 88f, 5.0, 32) > 1.0)
        val lower = Blocks.OAK_DOOR.defaultBlockState()
        val door = mapOf(anchor to lower, anchor.above() to
            lower.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER))
        val order = Grasp.order(anchor, door)
        check(Grasp.portion(1, 2, order, door) == 0 && Grasp.portion(45, 2, order, door) == 2)
    }

    private fun terrain(helper: GameTestHelper) {
        val level = helper.level
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomGrasp]"))
        val hand = InteractionHand.MAIN_HAND
        val staff = ItemStack(BuiltInRegistries.ITEM.getValue(id("grasp")))
        check(staff.item is GraspStaff)
        val rule = GraspTerrain.enabled.get()
        val oldRule = level.gameRules.get(rule)
        val data = GraspData.get(level)
        // Separate from the Rift gallery and its transient drops at Y + 160.
        val point = helper.absoluteVec(Vec3(.5, 262.0, .5))
        val eye = Vec3(floor(point.x / 16) * 16 + 8.5, point.y + 7, floor(point.z / 16) * 16 + 2.5)
        val anchor = BlockPos.containing(eye.add(.0,-7.0,21.0))
        val samples = linkedMapOf<BlockPos, net.minecraft.world.level.block.state.BlockState>()
        for (x in 0..2) for (y in -8..0) {
            val block = when ((y + 9 + x) % 3) {
                0 -> Blocks.STONE
                1 -> Blocks.IRON_ORE
                else -> Blocks.GRANITE
            }
            samples[anchor.offset(x,y,0)] = block.defaultBlockState()
        }
        val possible = samples.keys.flatMap { p -> (0..32).map(p::above) }.toSet()
        val chest = anchor.offset(-2, 0, 0)
        val conflict = anchor.above(14)
        val cactus = anchor.offset(3,14,0)
        val ground = BlockPos.containing(eye).north(15).below(2)
        val stalk = ground.offset(4, 3, 3)
        val flower = ground.offset(-4, 4, 3)
        val rim = listOf(ground, stalk.below(), stalk, stalk.above(), flower.below(), flower)
        val original = (possible + chest + cactus + cactus.below() + rim).associateWith(level::getBlockState)
        check(original.values.all { it.isAir })
        val initialPitch = Math.toDegrees(atan(6.0/21.0)).toFloat()
        fun pitch(height: Int) = Math.toDegrees(atan((6.0-height)/21.0)).toFloat()
        fun aim(yaw: Float, pitch: Float) {
            player.snapTo(eye.subtract(.0,player.eyeHeight.toDouble(),.0),yaw,pitch)
        }
        val remaining = LivingEntity::class.java.getDeclaredField("useItemRemaining").apply { isAccessible = true }
        fun hold(ticks: Int) {
            check(player.isUsingItem)
            remaining.setInt(player, Grasp.HOLD - ticks)
        }
        fun begin(select: Boolean = true) {
            if (select) aim(0f,initialPitch)
            check(staff.use(level,player,hand).consumesAction() && player.isUsingItem)
        }
        fun release() {
            player.releaseUsingItem()
            check(!player.isUsingItem)
        }
        fun cooldown() {
            check(staff.use(level,player,hand) == InteractionResult.FAIL && !player.isUsingItem)
            repeat(12) { player.cooldowns.tick() }
            check(!player.cooldowns.isOnCooldown(staff))
        }
        fun unchanged() {
            check(data[player.uuid] == null)
            for (p in possible) check(level.getBlockState(p) == (samples[p] ?: Blocks.AIR.defaultBlockState())) { "Unexpected block at $p" }
        }
        fun placed(height: Int): GraspMark {
            val mark = checkNotNull(data[player.uuid])
            check(mark.anchor == anchor.above(height) && mark.lift == height && mark.total == samples.size)
            val translated = samples.mapKeys { it.key.above(height) }
            check(mark.cells == translated)
            for (p in possible) check(level.getBlockState(p) == (translated[p] ?: Blocks.AIR.defaultBlockState())) { "Unexpected translated block at $p" }
            check(translated.keys.all { !level.getBlockState(it).getCollisionShape(level,it).isEmpty })
            return mark
        }
        fun reset(single: Boolean = false) {
            data[player.uuid] = null
            for (p in possible) level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState())
            for ((p,state) in samples) if (!single || p == anchor) level.setBlockAndUpdate(p,state)
        }
        var breakVeto: BlockPos? = null
        var placeVeto: BlockPos? = null
        var broke = false
        var deniedPlace = false
        val veto = Consumer<BreakBlockEvent> { event ->
            if (event.player === player && event.pos == breakVeto) {
                broke = true
                event.isCanceled = true
            }
        }
        val place = Consumer<BlockEvent.EntityPlaceEvent> { event ->
            if (event.entity === player && event.pos == placeVeto) {
                deniedPlace = true
                event.isCanceled = true
            }
        }
        val bus = NeoForge.EVENT_BUS
        bus.addListener(BreakBlockEvent::class.java, veto)
        bus.addListener(BlockEvent.EntityPlaceEvent::class.java, place)
        try {
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            player.setItemInHand(hand,staff)
            aim(0f,initialPitch)
            player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(),16))
            val cp = player.chunkPosition()
            for (x in cp.x()-2..cp.x()+2) for (z in cp.z()-2..cp.z()+2) level.getChunk(x,z)
            reset()
            level.gameRules.set(rule,false,level.server)
            check(staff.use(level,player,hand) == InteractionResult.FAIL)
            unchanged()
            level.gameRules.set(rule,true,level.server)

            // A delayed cancellation for an earlier gesture cannot stop a
            // different one, and the matching gesture never moves terrain.
            begin()
            GraspStaff.control(player, GraspControl(13, false))
            GraspStaff.control(player, GraspControl(12, true))
            check(player.isUsingItem)
            aim(0f, pitch(14))
            GraspStaff.control(player, GraspControl(13, true))
            check(!player.isUsingItem)
            unchanged()

            // Competing users may preview the same terrain. Only the first
            // to release can use it, even with an overlapping translation.
            val other = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[GraspOther]"))
            val otherStaff = staff.copy()
            try {
                other.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
                other.setItemInHand(hand, otherStaff)
                other.snapTo(player.position(), 0f, initialPitch)
                other.setChunkTrackingView(player.chunkTrackingView)
                begin()
                check(otherStaff.use(level, other, hand).consumesAction() && other.isUsingItem)
                aim(0f, pitch(1))
                release()
                other.xRot = pitch(9)
                other.releaseUsingItem()
                check(data[other.uuid] == null)
                placed(1)
                reset()
            } finally {
                other.stopUsingItem()
                GraspStaff.cancel(other)
                data[other.uuid] = null
                other.setItemInHand(hand, ItemStack.EMPTY)
            }

            begin()
            aim(0f,pitch(14))
            hold(35)
            aim(0f,initialPitch)
            release()
            unchanged()

            for ((height,ticks) in listOf(1 to 1, 8 to 2, 9 to 60, 14 to 1, 14 to 70)) {
                begin()
                hold(ticks)
                aim(0f,pitch(height))
                release()
                placed(height)
                reset()
            }

            begin()
            level.setBlockAndUpdate(conflict,Blocks.DIAMOND_BLOCK.defaultBlockState())
            aim(0f,pitch(14))
            release()
            check(level.getBlockState(conflict).`is`(Blocks.DIAMOND_BLOCK))
            level.setBlockAndUpdate(conflict,Blocks.AIR.defaultBlockState())
            unchanged()

            breakVeto = samples.keys.last()
            begin()
            aim(0f,pitch(14))
            release()
            check(broke)
            unchanged()
            breakVeto = null

            placeVeto = samples.keys.last().above(14)
            begin()
            aim(0f,pitch(14))
            release()
            check(deniedPlace)
            unchanged()
            placeVeto = null

            // A placement must not indirectly destroy a protected neighbour.
            level.setBlockAndUpdate(cactus.below(), Blocks.SAND.defaultBlockState())
            level.setBlockAndUpdate(cactus, Blocks.CACTUS.defaultBlockState())
            begin()
            aim(0f,pitch(14))
            release()
            unchanged()
            check(level.getBlockState(cactus).block === Blocks.CACTUS)
            level.setBlockAndUpdate(cactus, Blocks.AIR.defaultBlockState())
            level.setBlockAndUpdate(cactus.below(), Blocks.AIR.defaultBlockState())

            begin()
            aim(0f,pitch(14))
            level.gameRules.set(rule,false,level.server)
            release()
            unchanged()
            level.gameRules.set(rule,true,level.server)

            begin()
            aim(0f,pitch(14))
            player.setItemInHand(hand,staff.copy())
            GraspStaff.tick(player)
            release()
            player.setItemInHand(hand,staff)
            unchanged()

            level.setBlockAndUpdate(chest,Blocks.CHEST.defaultBlockState())
            val chestEntity = checkNotNull(level.getBlockEntity(chest))
            aim(0f,initialPitch)
            check(staff.use(level,player,hand) == InteractionResult.FAIL)
            check(level.getBlockEntity(chest) === chestEntity)
            level.setBlockAndUpdate(chest,Blocks.AIR.defaultBlockState())
            unchanged()

            val collision = helper.spawnWithNoFreeWill(EntityTypes.COW, helper.relativeVec(Vec3.atBottomCenterOf(anchor.above(14))))
            try {
                collision.setNoGravity(true)
                begin()
                aim(0f,pitch(14))
                release()
                unchanged()
            } finally {
                collision.discard()
            }

            begin()
            aim(0f,pitch(14))
            release()
            val lifted = placed(14)
            val expectedOrder = Grasp.order(lifted.anchor,lifted.cells)
            val consumed = Grasp.converted(14,lifted.total,lifted.cells.size)
            // Interrupting a preview has no material cost or cooldown.
            begin(false)
            hold(39)
            player.stopUsingItem()
            placed(14)
            check(!player.cooldowns.isOnCooldown(staff))
            breakVeto = expectedOrder[consumed - 1]
            broke = false
            begin(false)
            hold(14)
            aim(180f,-15f)
            release()
            check(broke)
            placed(14)
            check(!player.cooldowns.isOnCooldown(staff))
            breakVeto = null
            begin(false)
            hold(14)
            aim(180f,-15f)
            release()
            val partial = checkNotNull(data[player.uuid])
            check(partial.cells.keys == expectedOrder.drop(consumed).toSet())
            check(expectedOrder.take(consumed).all { level.getBlockState(it).isAir })
            check(partial.cells.all { (p,s) -> level.getBlockState(p) === s })
            val survivor = partial.cells.toMap()
            cooldown()
            begin(false)
            hold(45)
            aim(180f,-15f)
            release()
            check(data[player.uuid] == null && survivor.keys.all { level.getBlockState(it).isAir })
            cooldown()

            reset(single = true)
            begin()
            aim(0f,pitch(14))
            release()
            val one = checkNotNull(data[player.uuid])
            check(one.total == 1 && one.cells.size == 1)
            begin(false)
            hold(0)
            release()
            check(data[player.uuid] === one && one.cells.size == 1)
            begin(false)
            hold(1)
            aim(180f,-15f)
            release()
            check(data[player.uuid] == null && level.getBlockState(anchor.above(14)).isAir)
            cooldown()

            // A single block can hit a living target and excavate the ground
            // below it. The upper half and flower sit just outside the radius.
            for (protected in listOf(true, false)) {
                reset(single = true)
                begin()
                aim(0f, pitch(14))
                release()
                level.setBlockAndUpdate(ground, Blocks.STONE.defaultBlockState())
                level.setBlockAndUpdate(stalk.below(), Blocks.DIRT.defaultBlockState())
                level.setBlockAndUpdate(flower.below(), Blocks.DIRT.defaultBlockState())
                val grass = Blocks.TALL_GRASS.defaultBlockState()
                level.setBlockAndUpdate(stalk, grass)
                level.setBlockAndUpdate(stalk.above(), grass.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER))
                level.setBlockAndUpdate(flower, Blocks.DANDELION.defaultBlockState())
                val target = helper.spawnWithNoFreeWill(EntityTypes.IRON_GOLEM,
                    helper.relativeVec(Vec3.atBottomCenterOf(ground.above())))
                try {
                    target.setNoGravity(true)
                    val hp = target.health
                    val expected = rim.associateWith(level::getBlockState)
                    check(expected.values.none { it.isAir })
                    broke = false
                    breakVeto = if (protected) stalk.above() else null
                    begin(false)
                    hold(1)
                    aim(180f, 0f)
                    release()
                    check(hp - target.health in 70f..75f) { "Unexpected one-block damage: ${hp - target.health}" }
                    check(data[player.uuid] == null)
                    if (protected) check(broke && expected.all { (p, s) -> level.getBlockState(p) === s })
                    else check(rim.all { level.getBlockState(it).isAir }) { "Crater or its rim was left behind" }
                    cooldown()
                } finally {
                    breakVeto = null
                    target.discard()
                }
            }

            // Even a same-state replacement between two ticks loses the old
            // binding. It cannot be converted with its former neighbours.
            reset()
            begin()
            aim(0f,pitch(14))
            release()
            val beforeEdit = placed(14)
            val edited = beforeEdit.anchor
            val replaced = level.getBlockState(edited)
            level.setBlockAndUpdate(edited, Blocks.AIR.defaultBlockState())
            level.setBlockAndUpdate(edited, replaced)
            check(!data.marked(edited) && edited !in beforeEdit.cells)
            begin(false)
            hold(45)
            aim(180f,-15f)
            release()
            check(data[player.uuid] == null && level.getBlockState(edited) === replaced)
            cooldown()

            reset()
            val slab = Blocks.STONE_SLAB.defaultBlockState()
            level.setBlockAndUpdate(anchor.below(2), slab)
            begin()
            aim(0f, pitch(14))
            release()
            val more = edited.below(2)
            check(data.marked(more))
            val double = slab.setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE)
            begin(false)
            level.setBlockAndUpdate(more, double)
            check(!data.marked(more))
            hold(45)
            aim(180f,-15f)
            release()
            check(level.getBlockState(more) === double && data[player.uuid] == null)
            cooldown()

            reset()
            level.setBlockAndUpdate(anchor, Blocks.DIRT.defaultBlockState())
            begin()
            level.setBlockAndUpdate(anchor, Blocks.GRASS_BLOCK.defaultBlockState())
            aim(0f,pitch(14))
            release()
            check(data.marked(edited))
            level.setBlockAndUpdate(edited, Blocks.DIRT.defaultBlockState())
            level.setBlockAndUpdate(edited, Blocks.GRASS_BLOCK.defaultBlockState())
            check(data.marked(edited))
            begin(false)
            hold(45)
            aim(180f,-15f)
            release()
            check(data[player.uuid] == null && level.getBlockState(edited).isAir)
            cooldown()

            // A change to a property of the original block, such as a leaf
            // distance update, must not veto a partial discharge.
            reset()
            val leaf = anchor.offset(2, 1, 0)
            val leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true)
            level.setBlockAndUpdate(leaf, leaves)
            begin()
            val updatedLeaf = leaves.setValue(BlockStateProperties.DISTANCE, 4)
            level.setBlockAndUpdate(leaf, updatedLeaf)
            aim(0f,pitch(14))
            release()
            val shiftedLeaf = leaf.above(14)
            check(level.getBlockState(shiftedLeaf) === updatedLeaf)
            check(Grasp.order(lifted.anchor, data[player.uuid]!!.cells).first() == shiftedLeaf)
            begin(false)
            level.setBlockAndUpdate(shiftedLeaf, leaves.setValue(BlockStateProperties.DISTANCE, 2))
            check(data.marked(shiftedLeaf))
            hold(1)
            aim(180f,-15f)
            release()
            check(level.getBlockState(shiftedLeaf).isAir && data[player.uuid]?.cells?.size == samples.size)
            cooldown()

            reset(single = true)
            val sand = Blocks.SAND.defaultBlockState()
            level.setBlockAndUpdate(anchor, sand)
            begin()
            aim(0f,pitch(14))
            release()
            val airborne = anchor.above(14)
            check(data.marked(airborne))
            sand.tick(level, airborne, level.random)
            check(level.getBlockState(airborne) === sand)
            player.isShiftKeyDown = true
            level.gameRules.set(rule,false,level.server)
            check(staff.use(level,player,hand) == InteractionResult.FAIL && data.marked(airborne))
            level.gameRules.set(rule,true,level.server)
            player.gameMode.changeGameModeForPlayer(GameType.ADVENTURE)
            check(staff.use(level,player,hand) == InteractionResult.FAIL && data.marked(airborne))
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            val view = player.chunkTrackingView
            player.setChunkTrackingView(ChunkTrackingView.EMPTY)
            check(staff.use(level,player,hand) == InteractionResult.FAIL && data.marked(airborne))
            player.setChunkTrackingView(view)
            broke = false
            breakVeto = airborne
            check(staff.use(level,player,hand) == InteractionResult.FAIL && broke && data.marked(airborne))
            sand.tick(level, airborne, level.random)
            check(level.getBlockState(airborne) === sand)
            breakVeto = null
            check(staff.use(level,player,hand).consumesAction() && !data.marked(airborne))
            player.isShiftKeyDown = false
            sand.tick(level, airborne, level.random)
            check(level.getBlockState(airborne).isAir)
            val fall = level.getEntitiesOfClass(FallingBlockEntity::class.java, AABB(airborne).inflate(1.0))
            check(fall.size == 1)
            fall.forEach { it.discard() }
            val drops = level.getEntitiesOfClass(ItemEntity::class.java, AABB(anchor).inflate(5.0, 18.0, 5.0))
            check(drops.isEmpty()) { "Unexpected drops: ${drops.map { it.item to it.position() }}" }

            reset()
            begin()
            aim(0f,pitch(14))
            release()
            placed(14)
            player.isShiftKeyDown = true
            check(staff.use(level,player,hand).consumesAction())
            check(data[player.uuid] == null)
            check(samples.all { (p,s) -> level.getBlockState(p.above(14)) === s })
        } finally {
            player.isShiftKeyDown = false
            player.stopUsingItem()
            GraspStaff.cancel(player)
            data[player.uuid] = null
            player.setItemInHand(hand,ItemStack.EMPTY)
            bus.unregister(veto)
            bus.unregister(place)
            for ((p,state) in original) level.setBlockAndUpdate(p,state)
            level.gameRules.set(rule,oldRule,level.server)
        }
    }
}
