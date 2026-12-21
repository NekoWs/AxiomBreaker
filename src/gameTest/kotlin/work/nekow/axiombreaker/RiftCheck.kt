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
import net.minecraft.server.level.ChunkTrackingView
import net.minecraft.tags.FluidTags
import net.minecraft.world.Container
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
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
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
import work.nekow.axiombreaker.rift.RiftCliff
import work.nekow.axiombreaker.rift.RiftFault
import work.nekow.axiombreaker.rift.RiftMove
import work.nekow.axiombreaker.rift.RiftPlane
import work.nekow.axiombreaker.rift.RiftPreview
import work.nekow.axiombreaker.rift.RiftReject
import work.nekow.axiombreaker.rift.RiftFinish
import work.nekow.axiombreaker.rift.RiftPlan
import work.nekow.axiombreaker.rift.RiftSight
import work.nekow.axiombreaker.rift.RiftSignal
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
                projection()
                fullProjection()
                cast(helper)
                terrain(helper)
                cliff(helper)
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
        check(SlipPlane(plane).step == BlockPos(11, 6, 0))
        check(SlipPlane(reversed).step == BlockPos(-11, 6, 0))
        check(SlipPlane(plane).normal.dot(SlipPlane(reversed).normal) > .999)
        check(SlipPlane(plane).includes(BlockPos.containing(eye).offset(0, 96, 10)))
        check(!SlipPlane(plane).includes(BlockPos.containing(eye).offset(0, 97, 10)))
        check(SlipPlane(plane).includes(BlockPos.containing(eye).offset(0, -96, 10)))
        check(!SlipPlane(plane).includes(BlockPos.containing(eye).offset(0, -97, 10)))
        check(SlipPlane(plane).stepAt(BlockPos.containing(eye).south(4)) == BlockPos(11, 6, 0))
        check(SlipPlane(plane).stepAt(BlockPos.containing(eye).south(4).below()) == BlockPos(-11, -6, 0))
        check(RiftPlane.between(eye, a, a) == null)
        check(RiftPlane.between(eye, Vec3.ZERO, b) == null)
        check(RiftPlane.between(eye, a, a.reverse()) == null)
        check(RiftPlane.between(eye, a, Vec3(-.24, .0, 1.0)) == null)
        check(RiftPlane.between(eye, Entity.calculateViewVector(0f, 0f),
            Entity.calculateViewVector(0f, 1.25f)) != null)
        fun cells(p: RiftPlane): Set<BlockPos> {
            val positions = mutableSetOf<BlockPos>()
            RiftTerrain.visit(p) { pos -> check(positions.add(pos)) }
            return positions
        }
        val sampled = cells(plane)
        check(sampled == cells(reversed) && sampled.all { it.y == 123 })
        check(eye.add(.0, .0, 5.0).let(BlockPos::containing) in sampled)
        check(eye.add(.0, .0, -5.0).let(BlockPos::containing) !in sampled)
        // Use the game's actual trigonometry, and a standing player's eye
        // height offset from the block centre. Both outer edges are inclusive.
        val horizontal = RiftPlane.between(eye.add(.0, .12, .0), Entity.calculateViewVector(0f, -10f),
            Entity.calculateViewVector(0f, 10f), 56.0)!!
        val expected = buildSet {
            for (z in 1..56) for (x in -56..56) {
                if (x * x + z * z <= 56 * 56 && kotlin.math.abs(x) <= z * 3.75)
                    add(BlockPos.containing(eye).offset(x, 0, z))
            }
        }
        check(cells(horizontal) == expected)
        val far = RiftPlane.between(eye, a, b, 288.0)!!
        check(far.hits(AABB(BlockPos.containing(eye).offset(119, 0, 200))))
        check(!far.hits(AABB(BlockPos.containing(eye).south(290))))
        check(!far.hits(AABB(BlockPos.containing(eye).north(90))))
        RiftFault.trace(far, { _, _ -> 121 }) { _, _ -> error("A level stroke dug into the flat floor") }
        val pitched = RiftPlane.between(eye, Vec3(-.25, -.38, 1.0), Vec3(.25, -.38, 1.0))!!
        val incision = mutableMapOf<BlockPos, Int>()
        RiftFault.trace(pitched, { _, z -> if (z == 11) 146 else 121 }) { pos, depth ->
            check(incision.put(pos, depth) == null && depth in 1..16)
            check(pos.y == 121) { "A side column jumped from the ground onto a roof" }
        }
        check(incision.size >= 60 && incision.values.max() >= 10)
        val vertical = RiftPlane.between(eye, Vec3(.0, -.25, 1.0), Vec3(.0, .25, 1.0), 56.0)!!
        check(cells(vertical).all { it.x == 2 })
        check(SlipPlane(vertical).step == BlockPos(6, 11, 0))
        val diagonal = Vec3(.26, -.34, 1.0)
        val tilted = RiftPlane.between(eye, a, diagonal, 56.0)!!
        val slip = SlipPlane(tilted)
        check(kotlin.math.abs(Vec3.atLowerCornerOf(slip.step).dot(slip.normal) - 6.0) <= .87)
        val sloped = cells(tilted)
        check(sloped.isNotEmpty() && sloped == cells(RiftPlane.between(eye, diagonal, a, 56.0)!!))
        fun scarp(blade: RiftPlane, terrain: (Int, Int) -> Int?): Map<BlockPos, IntRange> {
            val shape = mutableMapOf<BlockPos, IntRange>()
            val active = RiftCliff.trace(blade, terrain) { column ->
                val pos = column.surface
                check(column.bottom <= column.top && column.top <= pos.y)
                check(pos.distToCenterSqr(eye) >= 9.0 && shape.put(pos, column.bottom..column.top) == null)
            }
            check(active == shape.isNotEmpty())
            return shape
        }
        for (blade in listOf(horizontal, vertical))
            check(scarp(blade) { _, _ -> 121 }.isEmpty())
        fun swipe(start: Float, end: Float, yaw: Float = 35f) = RiftPlane.between(eye,
            Entity.calculateViewVector(start, yaw), Entity.calculateViewVector(end, -yaw), 128.0)!!
        for (blade in listOf(swipe(-8f, 8f), swipe(8f, -8f), swipe(-3f, 20f),
            swipe(-1f, 2f), swipe(4f, 4f, 75f))) {
            check(scarp(blade) { _, _ -> 121 }.isEmpty()) { "A level or cross-horizon sweep dug a cliff" }
        }
        val shallow = scarp(swipe(12f, 12f)) { _, _ -> 121 }
        check(shallow == scarp(swipe(12f, 12f, -35f)) { _, _ -> 121 })
        val steep = scarp(swipe(58f, 58f)) { _, _ -> 121 }
        fun travel(shape: Map<BlockPos, IntRange>): Double {
            val section = shape.filterKeys { it.x == 2 }
            val rows = (0..38).map { depth ->
                val row = section.filterValues { 121 - depth in it }.keys.map { it.z }.sorted()
                check(row.size >= 4 && row.last() - row.first() + 1 == row.size) { "Broken fissure at $depth: $row" }
                row.first()..row.last()
            }
            check(rows.zipWithNext().all { (a, b) -> b.first in a && b.last >= a.last }) {
                "Disconnected or reversed fissure: $rows"
            }
            return rows.last().average() - rows.first().average()
        }
        check(travel(shallow) > 50 && travel(steep) in 12.0..28.0) {
            "The fissure should advance farther at a shallow pitch"
        }
        check(scarp(tilted) { _, _ -> null }.isEmpty())
        val hill = { x: Int, z: Int -> if (z >= 5) 126 + x / 5 else 121 }
        val uphill = scarp(tilted, hill)
        check(uphill.size > 160 && uphill.values.minOf { it.first } < 100)
        check(uphill == scarp(RiftPlane.between(eye, diagonal, a, 56.0)!!, hill)) {
            "The reverse diagonal stroke selected a different hillside"
        }
        for (pos in sloped) {
            val delta = Vec3.atCenterOf(pos).subtract(eye)
            check(tilted.contains(delta) && kotlin.math.abs(delta.dot(tilted.normal)) <= .50001)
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
        val head = BlockPos(-30_000, 132, 244)
        val step = BlockPos(11, 6, 0)
        val row = listOf(Blocks.STONE, Blocks.STONE, Blocks.GRANITE, Blocks.GRANITE).mapIndexed { i, block ->
            RiftTerrain.Part(head.offset(-step.x * i, -step.y * i, -step.z * i), block.defaultBlockState())
        }
        val forward = mutableListOf<Long>()
        val air = mutableListOf<Long>()
        RiftPreview.rowChanges(row, step, { forward.add(it) }, { air.add(it) })
        check(forward == listOf(head.offset(step).asLong(), row[1].pos.asLong()))
        check(air == listOf(row.last().pos.asLong()))
        // Even unchanged middle cells are required to admit the entire
        // chain. A viewer denied any one of them never sees its preview.
        check(RiftPreview.visibleRow(row, step) { true })
        for (hidden in row.map { it.pos } + head.offset(step))
            check(!RiftPreview.visibleRow(row, step) { it != hidden })

        val backward = longArrayOf(BlockPos(29_999_000, -60, -29_999_000).asLong())
        val preview = RiftPreview(151, forward.sorted().toLongArray(), backward, air.toLongArray())
        val signal = RiftSignal(2, RiftSignal.Phase.CUT, Vec3.ZERO, Vec3(0.0,0.0,1.0),
            Vec3(1.0,0.0,1.0), 12, 544, true, preview)
        val buffer = FriendlyByteBuf(Unpooled.buffer())
        try {
            RiftSignal.codec.encode(buffer, signal)
            val decoded = RiftSignal.codec.decode(buffer)
            check(decoded.copy(preview = null) == signal.copy(preview = null))
            val reconstructed = decoded.preview!!
            check(reconstructed.id == preview.id && reconstructed.forward.contentEquals(preview.forward) &&
                reconstructed.backward.contentEquals(preview.backward) && reconstructed.air.contentEquals(preview.air))
            check(!buffer.isReadable)

            val rejected = RiftReject(preview.id, (forward + air + backward.toList()).sorted().toLongArray())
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
        // Saturate both independent plan bounds using real BlockPos packing.
        // The dense grid spans x=0 and negative z, while the 64 reserved
        // central x columns contain two far-apart z positions each. Those
        // sparse columns explicitly exercise four-byte VarLong deltas.
        val forward = LongArray(RiftPlan.MAX_BLOCKS / 2)
        val backward = LongArray(RiftPlan.MAX_BLOCKS - forward.size)
        val air = LongArray(RiftPlan.MAX_BLOCKS + RiftPlan.MAX_EXCAVATION)
        var tail = 0
        fun source(index: Int, count: Int, y: Int): BlockPos {
            val sparse = index - (count - 128)
            if (sparse >= 0)
                return BlockPos(-32 + sparse / 2, y, if (sparse % 2 == 0) -590 else -60)
            val column = index / 96
            val x = if (column < 256) column - 288 else column - 224
            return BlockPos(x, y, -520 + 4 * (index % 96))
        }
        for (i in forward.indices) {
            val pos = source(i, forward.size, -20)
            forward[i] = pos.offset(11, 6, 0).asLong()
            air[tail++] = pos.asLong()
        }
        for (i in backward.indices) {
            val pos = source(i, backward.size, -21)
            backward[i] = pos.offset(-11, -6, 0).asLong()
            air[tail++] = pos.asLong()
        }
        // 256 x columns, eight z rows, sixteen y layers per fault.
        for (i in 0 until RiftPlan.MAX_EXCAVATION)
            air[tail++] = BlockPos(-288 + i / 128, -30 - i % 16, -520 + i / 16 % 8).asLong()
        check(tail == air.size)

        fun sortedUniqueWithSparseDelta(positions: LongArray) {
            positions.sort()
            var fourByte = false
            for (i in 1 until positions.size) {
                check(positions[i] > positions[i - 1])
                val delta = positions[i] - positions[i - 1]
                if (delta in (1L shl 21) until (1L shl 28)) fourByte = true
            }
            check(fourByte) { "Full projection did not exercise four-byte coordinate deltas" }
        }
        sortedUniqueWithSparseDelta(forward)
        sortedUniqueWithSparseDelta(backward)
        sortedUniqueWithSparseDelta(air)

        val preview = RiftPreview(Long.MAX_VALUE, forward, backward, air)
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
            check(reconstructed.id == preview.id && reconstructed.forward.contentEquals(forward) &&
                reconstructed.backward.contentEquals(backward) && reconstructed.air.contentEquals(air))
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
        val landing = stone.offset(step)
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
        val original = (samples.keys + samples.keys.map { it.offset(step) } + stone.above() +
            wall.keys + wall.keys.map { it.offset(step) } + strip.subtract(step) + strip.offset(step))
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
                val row = positions.map { RiftTerrain.Part(it, level.getBlockState(it)) }
                val target = positions.first().offset(step)
                job.rows.add(row)
                val preview = RiftPreview.forViewer(job, player) ?: error("Visible rollback row was not projected")
                job.rows.removeLast()
                val changes = (preview.forward + preview.backward + preview.air).toSet()
                check(target.asLong() in changes && row.last().pos.asLong() in changes)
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
            check(level.getBlockState(landing).`is`(Blocks.STONE) && level.getBlockState(protected.offset(step)).isAir)
            check(level.getEntitiesOfClass(ItemEntity::class.java, AABB(stone).inflate(1.0)).isEmpty())
            check(vetoed)
            for ((pos, block) in samples) {
                if (pos in listOf(stone, chest, chest.west(), water))
                    check(level.getBlockState(pos).isAir) { "Cut left a block at $pos" }
                else check(level.getBlockState(pos).`is`(block)) { "Unexpected terrain change at $pos" }
            }
            check(level.getBlockState(chest.offset(step)).isAir) { "Chest was copied" }
            check(level.getBlockState(chest.west().offset(step)).`is`(Blocks.OAK_PLANKS)) { "Planks failed to move" }
            check(level.getBlockState(water.offset(step)).isAir) { "Water was copied" }
            level.setBlockAndUpdate(landing, Blocks.AIR.defaultBlockState())
            clearCooldown()
            for ((pos, state) in wall) level.setBlockAndUpdate(pos, state)
            level.setBlockAndUpdate(strip.subtract(step), Blocks.GRANITE.defaultBlockState())
            denyOverlap = true
            checkRollback(6, strip, strip.subtract(step))
            denyOverlap = false
            level.setBlockAndUpdate(strip.subtract(step), Blocks.AIR.defaultBlockState())
            begin(off)
            release()
            RiftTerrain.advance(level)
            for (pos in wall.keys + wall.keys.map { it.offset(step) }) {
                val expected = wall[pos.subtract(step)] ?: Blocks.AIR.defaultBlockState()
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
    }

    /** Isolated high-altitude fixtures exercise both bank movement and
     * downward terrain cutting through the actual item release. */
    private fun terrain(helper: GameTestHelper) {
        val level = helper.level
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomFault]"))
        val stack = ItemStack(BuiltInRegistries.ITEM.getValue(id("rift")))
        val rule = RiftTerrain.enabled.get()
        val originalRule = level.gameRules.get(rule)
        val template = helper.absoluteVec(Vec3(.5, 145.0, .5))
        val root = Vec3(floor(template.x / 16) * 16 + 8.5, template.y, floor(template.z / 16) * 16 + 2.5)
        fun snap(yaw: Float, pitch: Float) {
            player.snapTo(root, yaw, pitch)
            player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(), 16))
        }
        fun strike(yaw: Float, pitch: Float, endYaw: Float, endPitch: Float) {
            player.cooldowns.removeCooldown(player.cooldowns.getCooldownGroup(stack))
            snap(yaw, pitch)
            check(stack.use(level, player, InteractionHand.MAIN_HAND).consumesAction())
            snap(endYaw, endPitch)
            player.releaseUsingItem()
            check(!player.isUsingItem && player.cooldowns.isOnCooldown(stack))
            repeat(32) { RiftTerrain.advance(level) }
        }

        snap(15f, 0f)
        val cp = player.chunkPosition()
        for (x in cp.x - 2..cp.x + 2) for (z in cp.z - 2..cp.z + 3) level.getChunk(x, z)
        val origin = BlockPos.containing(player.eyePosition)
        val step = BlockPos(11, 6, 0)
        val ice = listOf(Blocks.ICE, Blocks.PACKED_ICE, Blocks.BLUE_ICE, Blocks.FROSTED_ICE)
        val box = origin.offset(-4, 0, 19)
        val door = origin.offset(0, 0, 22)
        val wetSlab = origin.offset(1, 0, 17)
        val fluid = origin.offset(4, 0, 17)
        val mixed = buildMap {
            val chest = Blocks.CHEST.defaultBlockState()
            put(box, chest.setValue(BlockStateProperties.CHEST_TYPE, ChestType.LEFT))
            put(box.east(), chest.setValue(BlockStateProperties.CHEST_TYPE, ChestType.RIGHT))
            put(wetSlab, Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true))
            for (dy in -3..3) put(fluid.above(dy), Blocks.WATER.defaultBlockState()
                .setValue(BlockStateProperties.LEVEL, dy + 3))
            put(origin.offset(-2, 0, 14), Blocks.TNT.defaultBlockState())
            put(door.below(), Blocks.BEDROCK.defaultBlockState())
            put(door, Blocks.OAK_DOOR.defaultBlockState())
            put(door.above(), Blocks.OAK_DOOR.defaultBlockState()
                .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER))
        }
        val wall = buildMap {
            for (x in -2..2) for (y in -4..5) put(origin.offset(x, y, 12),
                if (y < 0) Blocks.GRANITE.defaultBlockState() else Blocks.BRICKS.defaultBlockState())
            // Each type of ice must move with both banks of the same cut.
            for ((i, block) in ice.withIndex()) {
                put(origin.offset(i - 2, 0, 20), block.defaultBlockState())
                put(origin.offset(1 - i, -1, 20), block.defaultBlockState())
            }
            // Roof and marker intentionally do not touch the wall.
            for (x in -3..3) put(origin.offset(x, 9, 12), Blocks.QUARTZ_BLOCK.defaultBlockState())
            put(origin.offset(0, 12, 12), Blocks.DIAMOND_BLOCK.defaultBlockState())
        }
        val destinations = wall.mapKeys { (pos, _) ->
            if (pos.y < origin.y) pos.subtract(step) else pos.offset(step)
        }
        val snowOne = origin.offset(-3, 1, 8)
        // This lower bank's cover sits on the other side of the cut.
        // It must follow its support, rather than choosing its own bank.
        val snowDeep = origin.offset(3, -1, 10)
        val snowVeto = origin.offset(-3, 0, 14)
        val plantBase = origin.offset(0, 1, 16)
        val plantVeto = origin.offset(3, 1, 18)
        val loose = origin.offset(-2, 0, 6)
        val snowBlock = origin.offset(2, -1, 12)
        val pinned = origin.offset(3, 0, 7)
        val submerged = origin.offset(-2, 0, 10)
        val snowy = Blocks.GRASS_BLOCK.defaultBlockState().setValue(BlockStateProperties.SNOWY, true)
        fun snow(layers: Int) = Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, layers)
        val surfaceWall = mapOf(
            snowOne.below() to Blocks.STONE.defaultBlockState(), snowOne to snowy, snowOne.above() to snow(1),
            snowDeep.below() to Blocks.STONE.defaultBlockState(), snowDeep to snowy, snowDeep.above() to snow(5),
            snowVeto to snowy, snowVeto.above() to snow(3),
            plantBase.below() to Blocks.STONE.defaultBlockState(), plantBase to Blocks.DIRT.defaultBlockState(),
            plantBase.above() to Blocks.SHORT_GRASS.defaultBlockState(),
            plantVeto to Blocks.DIRT.defaultBlockState(), plantVeto.above() to Blocks.SHORT_GRASS.defaultBlockState(),
            loose to Blocks.STONE.defaultBlockState(), loose.above() to Blocks.GRAVEL.defaultBlockState(),
            loose.above(2) to Blocks.SAND.defaultBlockState(),
            loose.above(3) to Blocks.WATER.defaultBlockState(),
            snowBlock to snowy, snowBlock.above() to Blocks.SNOW_BLOCK.defaultBlockState(),
            pinned to Blocks.BRICKS.defaultBlockState(), pinned.offset(step) to Blocks.BEDROCK.defaultBlockState(),
            submerged to Blocks.STONE.defaultBlockState(), submerged.above() to Blocks.WATER.defaultBlockState(),
            submerged.offset(step) to Blocks.WATER.defaultBlockState(),
        )
        val snowVetoPos = snowVeto.above()
        val base = BlockPos.containing(root).below()
        val bedrock = base.offset(0, -4, 12)
        val denied = base.offset(0, -3, 16)
        val ore = base.offset(0, -2, 20)
        val storage = base.offset(0, -1, 24)
        val ground = buildMap {
            for (x in -5..5) for (z in -2..30) for (dy in 0..16)
                put(base.offset(x, -dy, z), Blocks.STONE.defaultBlockState())
            put(bedrock, Blocks.BEDROCK.defaultBlockState())
            put(ore, Blocks.DIAMOND_ORE.defaultBlockState())
            put(storage, Blocks.GOLD_BLOCK.defaultBlockState())
        }
        val drySnowOne = base.offset(0, 0, 8)
        val drySnowDeep = base.offset(0, 0, 10)
        val fullSnow = base.offset(0, 0, 11)
        val powderSnow = base.offset(0, 0, 13)
        val lava = base.offset(0, 1, 22)
        val submergedOre = base.offset(0, -3, 25)
        val submergedBedrock = base.offset(0, -3, 27)
        val barrier = base.offset(0, 0, 25)
        val obsidian = base.offset(0, -2, 18)
        val submergedDenied = base.offset(0, -3, 28)
        val underwaterGround = buildMap {
            for (y in 1..24) for (x in -2..2)
                put(base.offset(x, y, 14), Blocks.STONE.defaultBlockState())
            put(drySnowOne, snowy)
            put(drySnowOne.above(), snow(1))
            put(drySnowDeep, snowy)
            put(drySnowDeep.above(), snow(5))
            put(fullSnow, snowy)
            put(fullSnow.above(), Blocks.SNOW_BLOCK.defaultBlockState())
            put(powderSnow, snowy)
            put(powderSnow.above(), Blocks.POWDER_SNOW.defaultBlockState())
            put(lava, Blocks.LAVA.defaultBlockState())
            put(submergedOre, Blocks.DIAMOND_ORE.defaultBlockState())
            put(submergedBedrock, Blocks.BEDROCK.defaultBlockState())
            for (x in -2..2) for (z in 25..27) {
                put(base.offset(x, 0, z), Blocks.DIRT.defaultBlockState())
                put(base.offset(x, 1, z), Blocks.WATER.defaultBlockState())
            }
            for (x in -2..2) for (z in 28..30)
                for (dy in 1..3) put(base.offset(x, dy, z), Blocks.WATER.defaultBlockState())
            put(barrier, Blocks.BEDROCK.defaultBlockState())
            put(obsidian, Blocks.OBSIDIAN.defaultBlockState())
            put(base.offset(0, 1, 26), Blocks.SEAGRASS.defaultBlockState())
        }
        val waterSources = underwaterGround.filterValues { it.fluidState.`is`(FluidTags.WATER) && it.fluidState.isSource }.keys
        check(waterSources.size == 60) { "Both depths of the river fixture must contain source water" }
        val groundExpected = ground + underwaterGround
        // Four kinds of ice, both exposed and buried, and ice shelves
        // interleaved with water over a mixture of open and protected beds.
        val shelf = base.offset(0, 0, 15)
        val thin = base.offset(0, 0, 21)
        val bridge = base.offset(0, 0, 22)
        val aquifer = base.offset(0, -2, 23)
        val frozenGround = buildMap {
            putAll(ground)
            for ((i, block) in ice.withIndex()) {
                val surface = base.offset(0, 0, 5 + i)
                put(surface, block.defaultBlockState())
                put(surface.below(2), block.defaultBlockState())
                put(base.offset(0, -i, 11), block.defaultBlockState())
                val river = base.offset(0, 0, 17 + i)
                put(river, block.defaultBlockState())
                put(river.below(), Blocks.WATER.defaultBlockState())
                put(river.below(2), Blocks.DIRT.defaultBlockState())
            }
            put(base.offset(0, 1, 19), snow(1))
            put(thin, Blocks.BLUE_ICE.defaultBlockState())
            put(thin.below(), Blocks.AIR.defaultBlockState())
            put(bridge.below(), Blocks.AIR.defaultBlockState())
            put(shelf, Blocks.ICE.defaultBlockState())
            put(shelf.below(), Blocks.WATER.defaultBlockState())
            put(shelf.below(2), Blocks.PACKED_ICE.defaultBlockState())
            for (dy in 3..6) put(shelf.below(dy), Blocks.WATER.defaultBlockState())
            put(aquifer.above(), Blocks.PACKED_ICE.defaultBlockState())
            put(aquifer, Blocks.WATER.defaultBlockState())
            put(submergedDenied.above(3), Blocks.ICE.defaultBlockState())
            for (dy in 0..2) put(submergedDenied.above(dy), Blocks.WATER.defaultBlockState())
            put(denied, Blocks.BLUE_ICE.defaultBlockState())
            put(submergedOre, Blocks.DIAMOND_ORE.defaultBlockState())
            for (stop in listOf(bedrock, denied, storage, submergedOre))
                put(stop.above(), Blocks.PACKED_ICE.defaultBlockState())
            put(base.offset(0, 0, 29), Blocks.ICE.defaultBlockState())
            for (dy in 1..16) put(base.offset(0, -dy, 29), Blocks.WATER.defaultBlockState())
        }
        val roof = buildSet { for (z in -1..30) for (x in -4..4) add(base.offset(x, 18, z)) }
        val groundPlane = SlipPlane(RiftPlane.between(player.eyePosition,
            Entity.calculateViewVector(24f, 0f), Entity.calculateViewVector(-8f, 0f))!!)
        val region = (wall.keys + destinations.keys + surfaceWall.keys + surfaceWall.keys.map { it.offset(step) } +
            surfaceWall.keys.map { it.subtract(step) } + groundExpected.keys + groundExpected.keys.map { it.offset(groundPlane.step) } +
            groundExpected.keys.map { it.offset(groundPlane.opposite) } + roof + frozenGround.keys +
            mixed.keys + mixed.keys.map { it.offset(step) } + mixed.keys.map { it.subtract(step) })
            .associateWith(level::getBlockState)
        check(region.values.all { it.isAir }) { "Fault fixture intersects existing terrain" }

        fun reset() {
            RiftTerrain.cancel(player)
            for ((pos, state) in region) if (level.getBlockState(pos) !== state) level.setBlockAndUpdate(pos, state)
        }
        var vetoed = false
        var snowVetoed = false
        var plantVetoed = false
        var submergedVetoed = false
        var doorVetoed = false
        val veto = Consumer<BreakBlockEvent> { event ->
            if (event.player === player && event.pos == door) { doorVetoed = true; event.isCanceled = true }
            if (event.player === player && event.pos == snowVetoPos) { snowVetoed = true; event.isCanceled = true }
            if (event.player === player && event.pos == plantVeto) { plantVetoed = true; event.isCanceled = true }
            if (event.player === player && event.pos == submergedDenied) { submergedVetoed = true; event.isCanceled = true }
            if (event.player === player && event.pos == denied) {
                vetoed = true
                event.isCanceled = true
            }
        }
        NeoForge.EVENT_BUS.addListener(BreakBlockEvent::class.java, veto)
        try {
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            player.setItemInHand(InteractionHand.MAIN_HAND, stack)
            level.gameRules.set(rule, true, level.server)
            for ((pos, state) in wall) level.setBlockAndUpdate(pos, state)
            strike(15f, 0f, -15f, 0f)
            check(wall.keys.all { level.getBlockState(it).isAir }) { "Some floating wall blocks stayed behind" }
            check(destinations.all { (pos, state) -> level.getBlockState(pos) === state }) {
                "Floating lower/upper bank or detached roof did not arrive at its translated position"
            }
            reset()

            for ((pos, state) in mixed) level.setBlockAndUpdate(pos, state)
            check(mixed.all { (pos, state) -> level.getBlockState(pos) === state }) { "Bad mixed cut setup" }
            (level.getBlockEntity(box) as Container).setItem(0, ItemStack(Items.DIAMOND, 3))
            (level.getBlockEntity(box.east()) as Container).setItem(0, ItemStack(Items.EMERALD, 2))
            val cross = RiftPlane.between(player.eyePosition,
                Entity.calculateViewVector(0f, 15f), Entity.calculateViewVector(0f, -15f))!!
            val planned = checkNotNull(RiftTerrain.plan(player, cross, stack))
            val cut = checkNotNull(RiftPreview.forViewer(planned, player))
            val packet = FriendlyByteBuf(Unpooled.buffer())
            try {
                cut.write(packet)
                val decoded = RiftPreview.read(packet)
                val all = decoded.air + decoded.forward + decoded.backward
                check(all.size == all.toSet().size && mixed.keys.filter { it != door.below() && it != door.above() }
                    .all { decoded.air.binarySearch(it.asLong()) >= 0 }) { "Incomplete or conflicting cut preview" }
            } finally {
                packet.release()
            }
            strike(15f, 0f, -15f, 0f)
            for (pos in mixed.keys.filter { it.z != door.z }) {
                check(level.getBlockState(pos).isAir && level.getBlockState(pos.offset(step)).isAir &&
                    level.getBlockState(pos.subtract(step)).isAir) { "Fixture or liquid remained or was cloned at $pos" }
            }
            check(doorVetoed && (0..1).all { level.getBlockState(door.above(it)).`is`(Blocks.OAK_DOOR) })
            val loot = level.getEntitiesOfClass(ItemEntity::class.java, AABB(box).inflate(2.0))
            check(loot.filter { it.item.`is`(Items.DIAMOND) }.sumOf { it.item.count } == 3 &&
                loot.filter { it.item.`is`(Items.EMERALD) }.sumOf { it.item.count } == 2) {
                "A double chest lost or duplicated its contents"
            }
            loot.forEach { it.discard() }
            reset()
            for ((pos, state) in surfaceWall) level.setBlockAndUpdate(pos, state)
            // Check setup as well as results, since neighbour updates set
            // the snowy state of the grass block before the spell runs.
            check(surfaceWall.all { (pos, state) -> level.getBlockState(pos) === state })
            strike(15f, 0f, -15f, 0f)
            for ((support, shift, layers) in listOf(Triple(snowOne, step, 1), Triple(snowDeep, BlockPos.ZERO.subtract(step), 5))) {
                for (pos in listOf(support.below(), support, support.above()))
                    check(level.getBlockState(pos).isAir) { "Snow-covered wall left a floating source at $pos" }
                val target = support.offset(shift)
                check(level.getBlockState(target) === snowy &&
                    level.getBlockState(target.above()) === snow(layers) &&
                    level.getBlockState(target.below()).`is`(Blocks.STONE)) {
                    "Snow cover or snowy support did not follow its bank to $target"
                }
            }
            check(snowVetoed && level.getBlockState(snowVeto) === snowy &&
                level.getBlockState(snowVeto.above()) === snow(3) &&
                level.getBlockState(snowVeto.offset(step)).isAir &&
                level.getBlockState(snowVeto.above().offset(step)).isAir) {
                "Rejecting the cover must keep the whole snow-covered support in place"
            }
            check(level.getBlockState(snowBlock).isAir && level.getBlockState(snowBlock.above()).isAir &&
                level.getBlockState(snowBlock.subtract(step)) === snowy &&
                level.getBlockState(snowBlock.above().subtract(step)).`is`(Blocks.SNOW_BLOCK)) {
                "A full snow block split from its snowy support"
            }
            val plantDestination = plantBase.offset(step)
            check(level.getBlockState(plantBase).isAir && level.getBlockState(plantBase.above()).isAir &&
                level.getBlockState(plantDestination).`is`(Blocks.DIRT) &&
                level.getBlockState(plantDestination.below()).`is`(Blocks.STONE)) {
                "A grass-covered soil block or its supporting bank was stranded"
            }
            val relocatedPlant = level.getBlockState(plantDestination.above())
            check(relocatedPlant.isAir || relocatedPlant.`is`(Blocks.SHORT_GRASS) &&
                relocatedPlant.canSurvive(level, plantDestination.above()))
            check(plantVetoed && level.getBlockState(plantVeto).`is`(Blocks.DIRT) &&
                level.getBlockState(plantVeto.above()).`is`(Blocks.SHORT_GRASS)) {
                "Rejecting the soil must preserve its plant"
            }
            for (y in 0..2) {
                val p = loose.above(y)
                check(level.getBlockState(p).isAir && level.getBlockState(p.offset(step)) === surfaceWall[p]) {
                    "The bank did not carry its gravel and sand together"
                }
            }
            check(level.getBlockState(loose.above(3)).isAir && level.getBlockState(loose.above(3).offset(step)).isAir) {
                "The moving sand retained or transported its water cap"
            }
            check(level.getBlockState(pinned).isAir && level.getBlockState(pinned.offset(step)).`is`(Blocks.BEDROCK)) {
                "Blocked bank left a stub in the opening or destroyed the obstruction"
            }
            check(level.getBlockState(submerged).isAir && level.getBlockState(submerged.above()).isAir &&
                level.getBlockState(submerged.offset(step)).`is`(Blocks.STONE) &&
                level.getBlockState(submerged.offset(step).above()).isAir) {
                "A water-covered wall stayed behind or copied its source water"
            }
            reset()
            for ((pos, state) in ground) level.setBlockAndUpdate(pos, state)
            // A cave ceiling is in the vertical fan. Ground erosion must
            // follow the local floor underneath, not the height map above it.
            for (pos in roof) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState())
            val sight = RiftSight(player)
            check(sight.valid(submergedDenied)) { "River fixture outside the tracked area" }
            var sections = 0
            RiftFault.trace(groundPlane.cut, sight::surface) { pos, _ ->
                check(pos.y == base.y) { "Ground fault jumped up onto the cave roof" }
                sections++
            }
            check(sections > 80)
            for (pos in roof) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
            for ((pos, state) in underwaterGround) level.setBlockAndUpdate(pos, state)
            check(groundExpected.all { (pos, state) -> level.getBlockState(pos) === state })
            level.gameRules.set(rule, false, level.server)
            strike(0f, 24f, 0f, -8f)
            check(!vetoed && !submergedVetoed && groundExpected.all { (pos, state) -> level.getBlockState(pos) === state }) {
                "Disabled terrain rule still carved a fault"
            }

            level.gameRules.set(rule, true, level.server)
            strike(0f, 24f, 0f, -8f)
            check(level.getBlockState(base).`is`(Blocks.STONE)) { "Fault carved beneath the caster" }
            check(vetoed)
            for (stop in listOf(bedrock, denied)) {
                check(level.getBlockState(stop.above()).isAir) { "Fault did not reach $stop" }
                check(level.getBlockState(stop) === ground[stop] && level.getBlockState(stop.below()).`is`(Blocks.STONE)) {
                    "Fault pierced a protected layer at $stop"
                }
            }
            for (pos in listOf(ore, storage, obsidian)) check(level.getBlockState(pos).isAir) { "Breakable material remained at $pos" }
            check((8..24).all { z -> level.getBlockState(base.offset(0, 0, z)).isAir }) {
                "The vertical stroke did not produce a continuous forward trench"
            }
            check((1..24).all { level.getBlockState(base.offset(0, it, 14)).isAir }) {
                "The raised ridge left a pillar in the cut"
            }
            for (snowBase in listOf(drySnowOne, drySnowDeep, fullSnow, powderSnow)) {
                check((0..3).all { level.getBlockState(snowBase.below(it)).isAir } &&
                    level.getBlockState(snowBase.above()).isAir) {
                    "Incomplete cut through ${groundExpected[snowBase.above()]} at $snowBase: " +
                        (-1..3).map { level.getBlockState(snowBase.below(it)) }
                }
            }
            check(level.getBlockState(base.offset(0, 1, 26)).isAir) { "Seagrass stayed over the fault" }
            for (z in listOf(26, 29)) {
                val bed = base.offset(0, 0, z)
                for (dy in 0..3) {
                    val state = level.getBlockState(bed.below(dy))
                    check(state.isAir) {
                        "The submerged riverbed did not open down through its solid layers at $bed"
                    }
                }
            }
            check(submergedVetoed) { "No break event reached the protected submerged substrate" }
            for (stop in listOf(barrier, submergedBedrock, submergedDenied)) {
                val above = level.getBlockState(stop.above())
                check(above.isAir) { "Fault did not reach the submerged protective layer at $stop" }
                check(level.getBlockState(stop) === groundExpected[stop] && level.getBlockState(stop.below()).`is`(Blocks.STONE)) {
                    "The fault pierced a protected underwater layer at $stop"
                }
            }
            for (pos in waterSources) for (shift in listOf(groundPlane.step, groundPlane.opposite)) {
                val destination = pos.offset(shift)
                val fluid = level.getBlockState(destination).fluidState
                check(destination in waterSources || !fluid.`is`(FluidTags.WATER) || !fluid.isSource) {
                    "A water source was copied as movable terrain to $destination"
                }
            }
            check(level.getBlockState(submergedOre) === groundExpected[submergedOre]) { "Cut passed through bedrock" }
            check((0..2).all { level.getBlockState(lava.below(it)).isAir }) { "Lava or its bed remained" }
            check((5..10).any { z -> level.getBlockState(base.offset(0, -9, z)).isAir }) { "The fault was too shallow" }
            check(level.getBlockState(base.offset(-5, 0, 20)).`is`(Blocks.STONE)) { "The fault widened beyond the cut" }
            reset()

            for ((pos, state) in frozenGround) level.setBlockAndUpdate(pos, state)
            check(frozenGround.all { (pos, state) -> level.getBlockState(pos) === state })
            vetoed = false
            submergedVetoed = false
            level.gameRules.set(rule, false, level.server)
            strike(0f, 24f, 0f, -8f)
            check(!vetoed && !submergedVetoed && frozenGround.all { (pos, state) -> level.getBlockState(pos) === state })
            level.gameRules.set(rule, true, level.server)
            val plan = checkNotNull(RiftTerrain.plan(player, groundPlane.cut, stack))
            val preview = checkNotNull(RiftPreview.forViewer(plan, player))
            check((1 until preview.air.size).all { preview.air[it - 1] < preview.air[it] })
            check((0..7).all { preview.air.binarySearch(shelf.below(it).asLong()) >= 0 }) {
                "The impact preview did not open both ice shelves and their riverbed"
            }
            strike(0f, 24f, 0f, -8f)
            fun open(pos: BlockPos) = level.getBlockState(pos).isAir
            for (z in 5..8) check((0..3).all { open(base.offset(0, -it, z)) }) {
                "Surface or buried ice remained at z=$z"
            }
            for (z in 17..20) check((-1..3).all { open(base.offset(0, -it, z)) }) {
                "Frozen river did not open through its bed at z=$z"
            }
            check((0..4).all { open(base.offset(0, -it, 11)) }) { "Mixed ice layers remained" }
            check((0..7).all { level.getBlockState(shelf.below(it)).isAir }) { "A second ice shelf stopped the cut" }
            check(open(thin) && level.getBlockState(thin.below(2)).`is`(Blocks.STONE)) { "Thin ice above a cavity" }
            check(open(bridge) && level.getBlockState(bridge.below(2)).`is`(Blocks.STONE)) { "Thin stone floor was not cut or the fault crossed air" }
            check((-1..1).all { open(aquifer.above(it)) }) { "Fault failed to cut through the aquifer" }
            check(submergedVetoed && (1..3).all { open(submergedDenied.above(it)) } &&
                (-2..0).all { level.getBlockState(submergedDenied.above(it)) === frozenGround[submergedDenied.above(it)] }) {
                "Fault failed to clear the water above the rejected block or pierced it"
            }
            check(open(base.offset(0, 0, 29))) { "Ice over deep water remained intact" }
            check(vetoed)
            for (stop in listOf(bedrock, denied)) {
                check(open(stop.above()) && level.getBlockState(stop) === frozenGround[stop] &&
                    level.getBlockState(stop.below()).`is`(Blocks.STONE)) {
                    "A frozen fault bypassed or failed to reach a protected layer at $stop"
                }
            }
            check(open(storage) && open(submergedOre)) { "A breakable ore or storage block survived the frozen fault" }
            reset()
            for ((pos, state) in frozenGround) level.setBlockAndUpdate(pos, state)
            strike(15f, 14f, -15f, 14f)
            check(open(base.offset(0, 0, 6)) && open(base.offset(0, -2, 6))) {
                "A downward horizontal stroke did not cut through the packed ice"
            }
        } finally {
            NeoForge.EVENT_BUS.unregister(veto)
            player.stopUsingItem()
            reset()
            player.cooldowns.removeCooldown(player.cooldowns.getCooldownGroup(stack))
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY)
            level.gameRules.set(rule, originalRule, level.server)
        }
    }

    private fun cliff(helper: GameTestHelper) {
        val level = helper.level
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomCliff]"))
        val stack = ItemStack(BuiltInRegistries.ITEM.getValue(id("rift")))
        val rule = RiftTerrain.enabled.get()
        val originalRule = level.gameRules.get(rule)
        val template = helper.absoluteVec(Vec3(.5, 220.0, .5))
        val root = Vec3(floor(template.x / 16) * 16 + 8.5, template.y, floor(template.z / 16) * 16 + 2.5)
        fun snap(yaw: Float) {
            player.snapTo(root, yaw, 12f)
            player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(), 16))
        }
        snap(36f)
        val cp = player.chunkPosition()
        for (x in cp.x - 2..cp.x + 2) for (z in cp.z - 2..cp.z + 3) level.getChunk(x, z)
        val base = BlockPos.containing(root).below()
        // Only the first 29 blocks of this fixture are block-ticking.
        // The longer descent is checked without a chunk boundary in geometry().
        val terrain = buildMap {
            for (x in -12..12) for (z in -2..28) {
                val surface = if (x in 4..8 && z in 9..15) 1 else 0
                for (y in -44..surface) put(base.offset(x, y, z),
                    (if (y == surface) Blocks.SNOW_BLOCK else Blocks.STONE).defaultBlockState())
            }
            for (x in -8..-5) for (z in 11..13) {
                put(base.offset(x, 0, z), Blocks.GRASS_BLOCK.defaultBlockState().setValue(BlockStateProperties.SNOWY, true))
                put(base.offset(x, 1, z), Blocks.SNOW.defaultBlockState())
            }
            put(base.offset(9, -5, 13), Blocks.BEDROCK.defaultBlockState())
            put(base.offset(11, -3, 27), Blocks.BEDROCK.defaultBlockState())
            put(base.offset(-9, 10, 12), Blocks.BRICKS.defaultBlockState())
            // A small masonry building over the expected incision.
            for (x in -3..3) for (z in 12..16) for (y in 1..4) {
                if (x == -3 || x == 3 || z == 12 || z == 16 || y == 4)
                    put(base.offset(x, y, z), Blocks.BRICKS.defaultBlockState())
            }
        }
        check(terrain.keys.all { level.getBlockState(it).isAir }) { "Cliff fixture intersects existing terrain" }
        try {
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            player.setItemInHand(InteractionHand.MAIN_HAND, stack)
            level.gameRules.set(rule, true, level.server)
            for ((pos, state) in terrain) if (pos.y <= base.y) level.setBlockAndUpdate(pos, state)
            val diagonal = RiftPlane.between(player.eyePosition,
                Entity.calculateViewVector(-3f, 35f), Entity.calculateViewVector(20f, -35f))!!
            val graze = checkNotNull(RiftTerrain.plan(player, diagonal, stack)) { "Diagonal missed bare ground" }
            check(!graze.cliff && graze.rows.isEmpty() &&
                graze.faults.any { it.first().pos.y < base.y && it.last().pos.y <= base.y - 12 } &&
                graze.faults.all { it.last().pos.y > base.y - 16 }) { "Grazing slash should enter on a shallow diagonal" }
            val mouth = graze.faults.first { it.first().pos.y == base.y }.first().pos
            val highRoof = mouth.above(40)
            check(level.getBlockState(highRoof).isAir)
            try {
                level.setBlockAndUpdate(highRoof, Blocks.BRICKS.defaultBlockState())
                val under = checkNotNull(RiftTerrain.plan(player, diagonal, stack))
                val preview = checkNotNull(RiftPreview.forViewer(under, player))
                check(mouth.asLong() in preview.air && highRoof.asLong() !in preview.air) {
                    "A grazing cut jumped up to a detached roof"
                }
            } finally {
                level.setBlockAndUpdate(highRoof, Blocks.AIR.defaultBlockState())
            }
            for ((pos, state) in terrain) if (pos.y > base.y) level.setBlockAndUpdate(pos, state)
            val sight = RiftSight(player)
            check(terrain.keys.all(sight::valid)) {
                "Cliff fixture outside the tracked area: " + terrain.keys.first { !sight.valid(it) }.subtract(base)
            }

            val plane = RiftPlane.between(player.eyePosition,
                Entity.calculateViewVector(12f, 36f), Entity.calculateViewVector(12f, -36f))!!
            val nearWall = (1..11).map { base.offset(0, it, 5) }
            check(nearWall.all { level.getBlockState(it).isAir }) { "Steep cut fixture overlaps terrain" }
            try {
                for (pos in nearWall) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState())
                val plunge = RiftPlane.between(player.eyePosition,
                    Entity.calculateViewVector(85f, 36f), Entity.calculateViewVector(85f, -36f))!!
                val steep = checkNotNull(RiftTerrain.plan(player, plunge, stack))
                val preview = checkNotNull(RiftPreview.forViewer(steep, player))
                check(steep.cliff && nearWall.all {
                    it.asLong() in preview.air && it.offset(steep.plane.stepAt(it)).asLong() in preview.forward
                }) { "A steep ground sweep detached a ridge from its base" }
            } finally {
                for (pos in nearWall) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
            }
            val ridge = buildList {
                for (x in -4..3) for (z in 8..11) for (y in 1..11) add(base.offset(x, y, z))
            }
            check(ridge.all { level.getBlockState(it).isAir }) { "Ridge fixture overlaps terrain" }
            try {
                for (pos in ridge) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState())
                val mixed = checkNotNull(RiftTerrain.plan(player, plane, stack))
                val both = checkNotNull(RiftPreview.forViewer(mixed, player))
                val crest = base.offset(0, 9, 10)
                val destination = crest.offset(mixed.plane.stepAt(crest))
                check(crest.asLong() in both.air && destination.asLong() in both.forward) { "No ridge displacement" }
                check(base.offset(0, 0, 10).asLong() !in both.air &&
                    base.offset(-9, -10, 28).asLong() in both.air) { "Failed to separate the ridge from the plain" }
                val edits = both.air + both.forward + both.backward
                check(edits.toSet().size == edits.size) { "Overlapping ground and ridge edits" }
                val arrivals = (both.forward + both.backward).map { BlockPos.of(it) }
                check(arrivals.all { level.getBlockState(it).isAir }) { "Unexpected ridge landing" }
                try {
                    RiftTerrain.submit(level, mixed, true)
                    repeat(64) { RiftTerrain.advance(level) }
                    check(!mixed.busy && both.air.all { level.getBlockState(BlockPos.of(it)).isAir } &&
                        arrivals.all { level.getBlockState(it).`is`(Blocks.STONE) }) { "Mixed preview and cut differed" }
                    println("Rift mixed: ${arrivals.size} ridge arrivals, ${both.air.size} clearances")
                } finally {
                    RiftTerrain.cancel(player)
                    for (pos in arrivals) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
                    for ((pos, state) in terrain) level.setBlockAndUpdate(pos, state)
                }
            } finally {
                for (pos in ridge) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
            }
            val plan = checkNotNull(RiftTerrain.plan(player, plane, stack))
            val preview = checkNotNull(RiftPreview.forViewer(plan, player))
            check(preview.forward.isEmpty() && preview.backward.isEmpty()) { "Cliff preview translated terrain" }
            val removed = preview.air.toSet()
            check(plan.cliff && removed.size == preview.air.size && removed.size <= RiftPlan.MAX_CLIFF)
            check((0..4).all { base.offset(9, -it, 13).asLong() in removed } &&
                (5..44).none { base.offset(9, -it, 13).asLong() in removed }) { "Cliff passed through bedrock" }
            check((-8..-5).all { base.offset(it, 1, 12).asLong() in removed })
            check(base.offset(-9, 10, 12).asLong() in removed && base.offset(-9, -3, 12).asLong() in removed) {
                "A floating roof shielded the ground"
            }

            check((0..44).none { base.offset(11, -it, 27).asLong() in removed } &&
                base.offset(10, -10, 27).asLong() in removed) { "Buried fissure bypassed a bedrock cap" }
            check(stack.use(level, player, InteractionHand.MAIN_HAND).consumesAction())
            snap(-36f)
            player.releaseUsingItem()
            check(!player.isUsingItem && player.cooldowns.isOnCooldown(stack))
            repeat(64) { RiftTerrain.advance(level) }
            for ((pos, state) in terrain) {
                val expected = if (pos.asLong() in removed) Blocks.AIR.defaultBlockState() else state
                check(level.getBlockState(pos) === expected) { "Cliff preview disagrees with the committed cut at $pos" }
            }
            for (pos in preview.air) check(level.getBlockState(BlockPos.of(pos)).isAir)

            var minWidth = Int.MAX_VALUE
            var minTravel = Int.MAX_VALUE
            for (x in -10..10) {
                fun opening(depth: Int): List<Int> = (1..28).filter {
                    level.getBlockState(base.offset(x, -depth, it)).isAir
                }
                val opened = opening(0)
                check(opened.size >= 8 && opened.last() - opened.first() + 1 == opened.size) {
                    "Interrupted or narrow cliff at x=$x: $opened"
                }
                val deep = opening(11)
                check(deep.size >= 4 && deep.last() - deep.first() + 1 == deep.size) { "Broken lower cut: $deep" }
                check(deep.takeLast(4).all { z -> !level.getBlockState(base.offset(x, 0, z)).isAir } &&
                    opened.take(8).all { z -> !level.getBlockState(base.offset(x, -11, z)).isAir }) {
                    "The cut still goes straight down or removes the far bank"
                }
                minTravel = minOf(minTravel, deep.first() - opened.first())
                minWidth = minOf(minWidth, opened.size)
            }
            println("Rift incline: ${removed.size} cells, minimum width $minWidth, forward travel at depth 11 >= $minTravel")
            check(minTravel >= 15)
            check(terrain.filterKeys { it.z <= base.z || it.z == base.z + 28 && it.y == base.y }
                .all { (pos, state) -> level.getBlockState(pos) === state }) {
                "Cliff damaged the far side or ground beneath the caster"
            }
        } finally {
            RiftTerrain.cancel(player)
            player.stopUsingItem()
            for (pos in terrain.keys) if (!level.getBlockState(pos).isAir)
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
            player.cooldowns.removeCooldown(player.cooldowns.getCooldownGroup(stack))
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY)
            level.gameRules.set(rule, originalRule, level.server)
        }
    }
}
