package work.nekow.axiombreaker

import com.mojang.authlib.GameProfile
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
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.common.util.FakePlayerFactory
import net.neoforged.neoforge.event.RegisterGameTestsEvent
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent
import net.neoforged.neoforge.event.level.block.BreakBlockEvent
import work.nekow.axiombreaker.rift.RiftControl
import work.nekow.axiombreaker.rift.RiftPlane
import work.nekow.axiombreaker.rift.RiftPreview
import work.nekow.axiombreaker.rift.RiftReject
import work.nekow.axiombreaker.rift.RiftFinish
import work.nekow.axiombreaker.rift.RiftPlan
import work.nekow.axiombreaker.rift.RiftSight
import work.nekow.axiombreaker.rift.RiftSignal
import work.nekow.axiombreaker.rift.RiftStaff
import work.nekow.axiombreaker.rift.RiftTerrain
import java.util.UUID
import java.util.function.Consumer
import kotlin.math.abs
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
                projection()
                fullProjection()
                cast(helper)
                terrain(helper)
                helper.succeed()
            }
        })
    }

    private fun id(path: String) = Identifier.fromNamespaceAndPath("axiombreaker", path)

    private fun geometry() {
        val eye = Vec3(2.5, 123.5, 5.5)
        val a = Vec3(-.25, .0, 1.0)
        val b = Vec3(.25, .0, 1.0)
        val plane = RiftPlane.between(eye, a, b, 56.0)!!
        val reversed = RiftPlane.between(eye, b, a, 56.0)!!
        check(plane.along.dot(reversed.along) < -.999)
        check(plane.normal.dot(reversed.normal) < -.999)
        check(RiftPlane.between(eye, a, a) == null)
        check(RiftPlane.between(eye, Vec3.ZERO, b) == null)
        check(RiftPlane.between(eye, a, a.reverse()) == null)
        check(RiftPlane.between(eye, a, Vec3(-.24, .0, 1.0)) == null)
        check(RiftPlane.between(eye, Entity.calculateViewVector(0f, 0f),
            Entity.calculateViewVector(0f, 1.25f)) != null)
        val far = RiftPlane.between(eye, a, b, 288.0)!!
        check(far.hits(AABB(BlockPos.containing(eye).offset(119, 0, 200))))
        check(!far.hits(AABB(BlockPos.containing(eye).south(290))))
        check(!far.hits(AABB(BlockPos.containing(eye).north(90))))

        // Compare every cell of a small volume against an independent
        // plane-distance test, including section joins and reversed swipes.
        fun raster(p: RiftPlane): Set<BlockPos> {
            val plan = RiftPlan(p)
            return buildSet {
                for (x in -2..1) for (y in 6..8) for (z in -1..1) {
                    plan.visit(x * 16, y * 16, z * 16) { i, j, k, band ->
                        check(band >= 0 && add(BlockPos(i, j, k))) { "Duplicate at $i/$j/$k" }
                    }
                }
            }
        }
        for ((start, end) in listOf(
            a to b,
            Vec3(0.0, -.6, 1.0) to Vec3(0.0, .4, 1.0),
            Vec3(-.4, -1.0, .0) to Vec3(.4, -1.0, .0),
            Vec3(.0, 1.0, -.4) to Vec3(.0, 1.0, .4),
            Vec3(-1.0, -.6, .2) to Vec3(-1.0, .2, -.3),
            Vec3(.25, .36, -1.0) to Vec3(-.8, -.72, -1.0),
            Entity.calculateViewVector(12f, 35f) to Entity.calculateViewVector(12f, -35f),
            Entity.calculateViewVector(74f, 60f) to Entity.calculateViewVector(33f, -40f)
        )) {
            val blade = RiftPlane.between(eye, start, end, 18.0)!!
            val selected = raster(blade)
            check(selected.isNotEmpty() && selected == raster(RiftPlane.between(eye, end, start, 18.0)!!))
            for (pos in BlockPos.betweenClosed(-16, 105, -13, 20, 141, 23)) {
                val d = Vec3.atCenterOf(pos).subtract(eye)
                val expected = blade.contains(d) && abs(d.dot(blade.normal)) <= RiftPlan.HALF_WIDTH
                check((pos in selected) == expected) { "Wrong cut at $pos for $start / $end" }
            }
        }
        val buffer = FriendlyByteBuf(Unpooled.buffer())
        try {
            for (phase in RiftSignal.Phase.entries) for (terrain in listOf(false, true)) {
                val signal = RiftSignal(34, phase, eye, a, b, 15327, 250, terrain)
                RiftSignal.codec.encode(buffer, signal)
                check(RiftSignal.codec.decode(buffer) == signal)
            }
            for (cancel in listOf(true, false)) {
                val control = RiftControl(15327, cancel)
                RiftControl.codec.encode(buffer, control)
                check(RiftControl.codec.decode(buffer) == control)
            }
            check(!buffer.isReadable)
        } finally {
            buffer.release()
        }
    }

    private fun projection() {
        val preview = RiftPreview(151, longArrayOf(BlockPos(-29_999_000, 100, 0).asLong(),
            BlockPos.ZERO.asLong(), BlockPos(29_999_000, -60, -29_999_000).asLong()))
        val signal = RiftSignal(2, RiftSignal.Phase.CUT, Vec3.ZERO, Vec3(0.0,0.0,1.0),
            Vec3(1.0,0.0,1.0), 12, 544, true, preview)
        val buffer = FriendlyByteBuf(Unpooled.buffer())
        try {
            RiftSignal.codec.encode(buffer, signal)
            val decoded = RiftSignal.codec.decode(buffer)
            check(decoded.copy(preview = null) == signal.copy(preview = null))
            val reconstructed = decoded.preview!!
            check(reconstructed.id == preview.id && reconstructed.air.contentEquals(preview.air))
            check(!buffer.isReadable)

            val rejected = RiftReject(preview.id, preview.air)
            RiftReject.codec.encode(buffer, rejected)
            val cancellation = RiftReject.codec.decode(buffer)
            check(cancellation.id == rejected.id && cancellation.positions.contentEquals(rejected.positions))
            val finish = RiftFinish(preview.id)
            RiftFinish.codec.encode(buffer, finish)
            check(RiftFinish.codec.decode(buffer) == finish)
            check(!buffer.isReadable)

            // Reject malformed lengths before allocation or data access.
            buffer.clear()
            buffer.writeVarLong(preview.id)
            buffer.writeVarInt(Int.MAX_VALUE)
            check(runCatching { RiftReject.codec.decode(buffer) }.isFailure)
            buffer.clear()
            buffer.writeVarLong(preview.id)
            buffer.writeVarInt(0)
            check(runCatching { RiftReject.codec.decode(buffer) }.isFailure)
            buffer.clear()
            buffer.writeVarLong(preview.id)
            RiftPreview.writePositions(buffer, longArrayOf(123L,123L))
            check(runCatching { RiftReject.codec.decode(buffer) }.isFailure)
            buffer.clear()
            buffer.writeVarLong(preview.id)
            buffer.writeVarInt(RiftPlan.MAX_BLOCKS + 1)
            check(runCatching { RiftPreview.read(buffer) }.isFailure)
        } finally {
            buffer.release()
        }
    }

    private fun fullProjection() {
        val air = LongArray(RiftPlan.MAX_BLOCKS) { i ->
            BlockPos((i shr 7) - 512, -21, (i and 127) * 8 - 512).asLong()
        }.apply { sort() }
        val preview = RiftPreview(Long.MAX_VALUE, air)
        val signal = RiftSignal(Int.MAX_VALUE, RiftSignal.Phase.CUT, Vec3(.5, -19.38, -599.5),
            Vec3(-.25, .0, 1.0), Vec3(.25, .0, 1.0), Int.MAX_VALUE, RiftPlane.MAX_REACH, true, preview)
        val buffer = FriendlyByteBuf(Unpooled.buffer(1 shl 20))
        try {
            RiftSignal.codec.encode(buffer, signal)
            val size = buffer.readableBytes()
            // Leave room for the payload identifier and framing as well.
            check(size + 64 < 1 shl 20) { "Full CUT payload exceeded 1 MiB: $size bytes" }
            val decoded = RiftSignal.codec.decode(buffer)
            check(decoded.copy(preview = null) == signal.copy(preview = null))
            val reconstructed = decoded.preview!!
            check(reconstructed.id == preview.id && reconstructed.air.contentEquals(air))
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
        fun snap(yaw: Float, pitch: Float = 0f) {
            player.snapTo(root, yaw, pitch)
            player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(), 16))
            val cp = player.chunkPosition()
            for (x in cp.x() - 2..cp.x() + 2) for (z in cp.z() - 2..cp.z() + 2) level.getChunk(x, z)
        }
        snap(15f)
        val eye = player.eyePosition
        val origin = BlockPos.containing(eye)
        val stone = origin.offset(0, 0, 4)
        val protected = origin.offset(0, 0, 6)
        val bedrock = origin.offset(2, 0, 4)
        val chest = origin.offset(-2, 0, 4)
        val water = origin.offset(4, 0, 4)
        val missed = origin.offset(0, 2, -4)
        val below = origin.offset(0, -1, -4)
        val behind = origin.offset(0, 0, -3)
        val samples = mapOf(stone to Blocks.STONE, protected to Blocks.STONE, bedrock to Blocks.BEDROCK,
            chest to Blocks.CHEST, chest.west() to Blocks.OAK_PLANKS, water to Blocks.WATER,
            missed to Blocks.STONE, below to Blocks.STONE, behind to Blocks.STONE)
        val step = BlockPos(11, 6, 0)
        val original = (samples.keys + samples.keys.map { it.offset(step) }).associateWith(level::getBlockState)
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
            snap(15f)
            check(player.getItemInHand(hand).use(level, player, hand).consumesAction())
            check(player.isUsingItem && player.usedItemHand == hand)
        }
        fun turn() = snap(-15f)
        fun release() {
            turn()
            player.releaseUsingItem()
            check(!player.isUsingItem)
        }
        bus.addListener(LivingEntityUseItemEvent.Stop::class.java, stop)
        bus.addListener(BreakBlockEvent::class.java, veto)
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
            interrupted { player.setChunkTrackingView(ChunkTrackingView.EMPTY) }
            snap(15f)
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
            for ((pos, block) in samples) level.setBlockAndUpdate(pos, block.defaultBlockState())
            vetoed = false
            begin(off)
            release()
            RiftTerrain.advance(level)
            check(level.getBlockState(stone).isAir && vetoed)
            check(level.getEntitiesOfClass(ItemEntity::class.java, AABB(stone).inflate(1.0)).isEmpty())
            for ((pos, block) in samples) {
                if (pos in listOf(stone, chest, chest.west(), water))
                    check(level.getBlockState(pos).isAir) { "Cut left a block at $pos" }
                else check(level.getBlockState(pos).`is`(block)) { "Unexpected terrain change at $pos" }
                check(level.getBlockState(pos.offset(step)).isAir) { "A cut moved material to ${pos.offset(step)}" }
            }
        } finally {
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
    }

    /** A sealed gallery surrounded by solid rock. Neither sky access nor
     * an empty destination is available anywhere along the cut. */
    private fun terrain(helper: GameTestHelper) {
        val level = helper.level
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomGallery]"))
        val stack = ItemStack(BuiltInRegistries.ITEM.getValue(id("rift")))
        val rule = RiftTerrain.enabled.get()
        val originalRule = level.gameRules.get(rule)
        val template = helper.absoluteVec(Vec3(.5, 160.0, .5))
        val root = Vec3(floor(template.x / 16) * 16 + 8.5, template.y, floor(template.z / 16) * 16 + 2.5)
        fun snap(yaw: Float, pitch: Float) {
            player.snapTo(root, yaw, pitch)
            player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(), 16))
        }
        snap(35f, 0f)
        val cp = player.chunkPosition()
        for (x in cp.x - 2..cp.x + 2) for (z in cp.z - 2..cp.z + 2) level.getChunk(x, z)
        val eye = player.eyePosition
        val base = BlockPos.containing(eye)
        val rock = Blocks.DEEPSLATE.defaultBlockState()
        val fixture = buildList {
            for (x in -17..17) for (z in -3..28) for (y in -14..14) {
                if (z < 4 && x in -2..2 && y in -1..2) continue
                add(base.offset(x, y, z))
            }
        }
        check(fixture.all { level.getBlockState(it).isAir }) { "Gallery fixture intersects existing terrain" }
        val sight = RiftSight(player)
        check(fixture.all(sight::valid)) { "Untracked gallery cell: " + fixture.first { !sight.valid(it) }.subtract(base) }
        val bedrock = base.south(12)
        val vetoed = base.south(14)
        val door = base.offset(1, 0, 20)
        val snowLayer = base.offset(-1, 0, 22)
        val protected = setOf(vetoed, door.above(), door, door.below(), snowLayer, snowLayer.below())
        val veto = Consumer<BreakBlockEvent> { event ->
            if (event.player === player && (event.pos == vetoed || event.pos == door.above() || event.pos == snowLayer))
                event.isCanceled = true
        }
        val varied = listOf(Blocks.ICE, Blocks.PACKED_ICE, Blocks.BLUE_ICE, Blocks.FROSTED_ICE,
            Blocks.WATER, Blocks.LAVA, Blocks.POWDER_SNOW, Blocks.SNOW_BLOCK, Blocks.OBSIDIAN,
            Blocks.DIAMOND_ORE, Blocks.GOLD_BLOCK, Blocks.TNT, Blocks.SPONGE, Blocks.SAND,
            Blocks.GRAVEL, Blocks.PISTON, Blocks.CHEST, Blocks.OAK_STAIRS)
        val materials = varied.mapIndexed { i, block ->
            val state = if (block === Blocks.OAK_STAIRS)
                block.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true) else block.defaultBlockState()
            base.offset(if (i % 2 == 0) 3 else -3, 0, 6 + i) to state
        }
        val snow = base.offset(1, 0, 23)
        fun stroke(name: String, yaw: Float, pitch: Float, endYaw: Float, endPitch: Float) {
            snap(yaw, pitch)
            val blade = RiftPlane.between(eye, player.lookAngle, Entity.calculateViewVector(endPitch, endYaw),
                RiftSight.reach(player).toDouble())!!
            val plan = checkNotNull(RiftTerrain.plan(player, blade, stack)) { "No cut in gallery for $name" }
            val preview = checkNotNull(RiftPreview.forViewer(plan, player))
            val expected = fixture.filter { pos ->
                val delta = Vec3.atCenterOf(pos).subtract(eye)
                pos != bedrock && blade.contains(delta) && abs(delta.dot(blade.normal)) <= RiftPlan.HALF_WIDTH
            }
            val actual = preview.air.toSet()
            check(actual.size == preview.air.size && actual.size == expected.size && expected.all { it.asLong() in actual }) {
                "$name preview differs from the blade (${actual.size} projected, ${expected.size} expected)"
            }
            check(bedrock.asLong() !in actual && actual.none { BlockPos.of(it).z < base.z })
            if (name == "horizontal") {
                val viewer = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomViewer]"))
                viewer.setChunkTrackingView(ChunkTrackingView.EMPTY)
                check(RiftPreview.forViewer(plan, viewer) == null)
                viewer.setChunkTrackingView(ChunkTrackingView.of(ChunkPos(cp.x + 3, cp.z), 2))
                val partial = checkNotNull(RiftPreview.forViewer(plan, viewer))
                check(partial.air.size in 1 until preview.air.size &&
                    partial.air.toList() == preview.air.filter { RiftSight.tracked(viewer, BlockPos.of(it)) }) {
                    "Bystander received an incorrect set of chunks"
                }
            }
            val saved = fixture.associateWith(level::getBlockState)
            check(stack.use(level, player, InteractionHand.MAIN_HAND).consumesAction())
            snap(endYaw, endPitch)
            player.releaseUsingItem()
            check(player.cooldowns.isOnCooldown(stack))
            repeat(50) { RiftTerrain.advance(level) }
            for ((pos, before) in saved) {
                val cleared = pos.asLong() in actual && pos !in protected
                val after = level.getBlockState(pos)
                check(if (cleared) after.isAir else after === before) {
                    "$name disagrees with preview at ${pos.subtract(base)}, expected clear=$cleared, got $after"
                }
            }
            if (name == "horizontal") {
                check(materials.all { level.getBlockState(it.first).isAir } && level.getBlockState(snow).isAir)
                check((4..28).all { z ->
                    val p = base.south(z)
                    p == bedrock || p == vetoed || level.getBlockState(p).isAir
                })
                check(level.getBlockState(base.offset(0, -2, 3)) === rock)
                check(preview.air.size > RiftTerrain.PER_TICK) { "Gallery did not exercise multiple batches" }
            }
            println("Rift gallery $name: ${expected.size} blocks, preview and world match")
            player.cooldowns.removeCooldown(player.cooldowns.getCooldownGroup(stack))
            for (pos in fixture) if (level.getBlockState(pos).isAir) level.setBlockAndUpdate(pos, rock)
        }
        NeoForge.EVENT_BUS.addListener(BreakBlockEvent::class.java, veto)
        try {
            level.gameRules.set(rule, true, level.server)
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            player.setItemInHand(InteractionHand.MAIN_HAND, stack)
            for (pos in fixture) level.setBlockAndUpdate(pos, rock)
            level.setBlockAndUpdate(bedrock, Blocks.BEDROCK.defaultBlockState())
            for ((pos, state) in materials) level.setBlockAndUpdate(pos, state)
            val flags = Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE
            level.setBlock(door, Blocks.OAK_DOOR.defaultBlockState(), flags)
            level.setBlock(door.above(), Blocks.OAK_DOOR.defaultBlockState()
                .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), flags)
            level.setBlockAndUpdate(snowLayer, Blocks.SNOW.defaultBlockState())
            check(level.getBlockState(door.above()).`is`(Blocks.OAK_DOOR) &&
                level.getBlockState(snowLayer).`is`(Blocks.SNOW))
            level.setBlockAndUpdate(snow.below(), Blocks.GRASS_BLOCK.defaultBlockState())
            level.setBlockAndUpdate(snow, Blocks.SNOW.defaultBlockState())
            stroke("horizontal", 35f, 0f, -35f, 0f)
            stroke("downward", 35f, 12f, -35f, 12f)
            stroke("rising", -35f, -24f, 35f, -24f)
            stroke("vertical", 0f, -35f, 0f, 35f)
            stroke("diagonal", -25f, -19f, 25f, 21f)
        } finally {
            NeoForge.EVENT_BUS.unregister(veto)
            RiftTerrain.cancel(player)
            player.stopUsingItem()
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY)
            player.cooldowns.removeCooldown(player.cooldowns.getCooldownGroup(stack))
            for (pos in fixture) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
            level.gameRules.set(rule, originalRule, level.server)
        }
    }
}
