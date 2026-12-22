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
import net.minecraft.util.RandomSource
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
import net.minecraft.world.level.material.Fluids
import net.minecraft.core.Direction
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
import work.nekow.axiombreaker.rift.RiftSight
import java.util.UUID
import java.util.function.Consumer
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.roundToInt

@EventBusSubscriber(modid = "axiombreaker")
object GraspCheck {
    private fun id(path: String) = Identifier.fromNamespaceAndPath("axiombreaker", path)

    @JvmStatic @SubscribeEvent
    fun register(event: RegisterGameTestsEvent) {
        val name = id("grasp")
        val environment = event.registerEnvironment(name)
        val data = TestData(environment, Identifier.withDefaultNamespace("empty"), 110, 0, true)
        event.registerTest(name, object : FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, name), data) {
            override fun run(helper: GameTestHelper) {
                try {
                    protocol()
                    orbit()
                    terrain(helper)
                } catch (e: IllegalStateException) {
                    error("${e.message} @ ${e.stackTrace.firstOrNull()}")
                }
                // Vanilla only ticks the innermost 3×3 test chunks. Add the
                // test's own tickets and let their status propagate first.
                val at = BlockPos.containing(helper.absoluteVec(Vec3(.5,.0,.5)))
                val added = mutableListOf<Pair<Int, Int>>()
                for (x in -2..2) for (z in -2..2) {
                    val cx = (at.x shr 4) + x
                    val cz = (at.z shr 4) + z
                    if (helper.level.setChunkForced(cx, cz, true)) added.add(cx to cz)
                }
                helper.runAfterDelay(6) {
                    try {
                        mountain(helper)
                        water(helper)
                    } catch (e: IllegalStateException) {
                        error("${e.message} @ ${e.stackTrace.firstOrNull()}")
                    } finally {
                        for ((x, z) in added) helper.level.setChunkForced(x, z, false)
                    }
                }
            }
        })
    }

    private fun orbit() {
        val motion = GraspMotion(0L, true)
        fun audio(now: Long, active: Boolean? = null) {
            motion.mix(now) { charge, hum ->
                check(kotlin.math.abs(charge * charge + hum * hum - 1.0) < 1e-9)
                when (active) {
                    true -> check(charge == 1.0 && hum == .0)
                    false -> check(charge == .0 && hum == 1.0)
                    null -> check(charge > .0 && hum > .0)
                }
            }
        }
        audio(0, true)
        check(motion.relativeDrift(4, motion.drift(200)) == .0)
        motion.transition(false, 500)
        audio(500, true)
        audio(675)
        check(motion.weight(500) == 1.0 && motion.weight(675) == .5)
        val midway = motion.drift(675)
        check(midway > .0)
        // Reverse during the camera ease, then pause again before it finishes.
        motion.transition(true, 675)
        audio(675)
        check(motion.weight(675) == .5 && motion.drift(675) == midway)
        val focus = motion.weight(805)
        check(focus == .75)
        motion.transition(false, 805)
        audio(805)
        audio(5000, false)
        check(motion.weight(805) == focus && motion.weight(1155) == .0)
        val coast = motion.drift(5000)
        check(coast > motion.drift(4000) && motion.relativeDrift(4, coast) == coast)
        motion.transition(true, 5000)
        audio(5000, false)
        audio(5130)
        audio(5260, true)
        check(motion.drift(5000) == coast && motion.weight(5000) == .0)
        check(motion.weight(5260) == 1.0 && motion.speed(5260) == .0)
        val stopped = motion.drift(5260)
        check(kotlin.math.abs(motion.drift(6200) - stopped) < 1e-9)
        check(stopped > coast && motion.relativeDrift(42, stopped) == .0)
    }

    private fun protocol() {
        val owner = UUID.randomUUID()
        val anchor = BlockPos(-140, 84, 94)
        val cells = LongArray(Grasp.CAPACITY) { i ->
            // Alternate extremes: three-byte worst-case deltas in both directions.
            val index = if (i % 2 == 0) i / 2 else Grasp.CAPACITY - 1 - i / 2
            val p = Grasp.position(anchor, index)
            check(Grasp.inside(anchor, p) && Grasp.index(anchor, p) == index)
            p.asLong()
        }
        val buf = FriendlyByteBuf(Unpooled.buffer())
        try {
            for (phase in GraspSignal.Phase.entries) {
                val signal = GraspSignal(owner, phase, anchor, Grasp.RISE, cells.size, cells,
                    if (phase == GraspSignal.Phase.LIFT) 22f else 0f,
                    if (phase == GraspSignal.Phase.LIFT) 21.0 else .0,
                    if (phase == GraspSignal.Phase.CHARGE) 17 else 0,
                    if (phase == GraspSignal.Phase.CHARGE) Vec3(1.0, 2.0, -8.0) else Vec3.ZERO,
                    if (phase == GraspSignal.Phase.CHARGE) cells.size / 2 else cells.size)
                GraspSignal.codec.encode(buf, signal)
                check(buf.readableBytes() < 1_048_576)
                val decoded = GraspSignal.codec.decode(buf)
                check(decoded.copy(positions = signal.positions) == signal)
                check(decoded.positions.contentEquals(signal.positions) && !buf.isReadable)
            }
            val frozen = GraspSignal(owner, GraspSignal.Phase.PAUSED, anchor, 48, 1, longArrayOf(),
                ticks = 53, focus = Vec3.atCenterOf(anchor), target = 1, spent = 1,
                shards = listOf(GraspShard(anchor, Blocks.GOLD_BLOCK.defaultBlockState())))
            GraspSignal.codec.encode(buf, frozen)
            check(GraspSignal.codec.decode(buf).copy(positions = frozen.positions) == frozen && !buf.isReadable)
            val pause = GraspControl(7, false, true)
            GraspControl.codec.encode(buf, pause)
            check(GraspControl.codec.decode(buf) == pause)
            val shot = GraspShot(owner, Vec3(.5,84.0,94.5), Vec3(9.0,62.0,23.0), 1, true, 9876543210L)
            GraspShot.codec.encode(buf, shot)
            check(GraspShot.codec.decode(buf) == shot && !buf.isReadable)
            for (late in 0L..5L) {
                val receipt = shot.startedAt + late
                val timing = shot.timing(receipt)
                check(timing.age(2.0) == 2.0)
                check(timing.tickAt(shot.duration) == shot.detonationTick(receipt) - 1)
                check(timing.age(timing.visualTicks.toDouble()) == shot.duration.toDouble())
                check(timing.age(timing.visualTicks + 7.5) == shot.duration + 7.5)
                check(timing.tickAt(shot.flight) in receipt + 3 until timing.tickAt(shot.duration))
            }
            // Skip the first whole tick of contact as a slow frame would.
            // The impact is still presented once, including across a pause.
            val regular = shot.timing(shot.startedAt - 1)
            val flash = GraspExposure(regular)
            val hit = shot.flight.toDouble()
            val burst = shot.duration.toDouble()
            check(flash.age(hit - .1, hit - .1).isInfinite())
            check(flash.age(hit + 1.5, hit + 1.5) == .0)
            repeat(2) { check(flash.age(hit + 1.75, hit + 1.75) == .25) }
            check(flash.age(burst - .5, burst - .5).isInfinite())
            check(flash.age(burst + 1.0, burst + 1.0) == .0)
            check(flash.age(burst + 4.5, burst + 4.5).isInfinite())
            val late = shot.timing(shot.startedAt + shot.duration)
            val merged = GraspExposure(late)
            check(regular.separateContact && !late.separateContact)
            for (remaining in 3..shot.duration) {
                val clock = shot.timing(shot.startedAt + shot.duration - remaining - 1)
                check(clock.visualTicks == remaining && clock.separateContact == (remaining >= 8))
            }
            check(merged.age(2.25, hit).isInfinite())
            check(merged.age(3.0, late.age(3.0)) == .0)
            // Several sections, including negative coordinates, sparse
            // words, full slices, and one protected cell in the middle.
            val area = BlockPos.betweenClosed(BlockPos(-1, -1, -1), BlockPos(15, 15, 15)).map { it.immutable() }
            val deniedCell = BlockPos(11, 8, 12)
            val opened = mutableSetOf<BlockPos>()
            val cuts = GraspHeat.collect(area) { it != deniedCell }
            check(cuts.size == 8)
            for (cut in cuts) {
                GraspHeat.codec.encode(buf, cut)
                check(buf.readableBytes() in 24..536)
                val decoded = GraspHeat.codec.decode(buf)
                check(decoded.section == cut.section && decoded.removed == cut.removed && !buf.isReadable)
                val base = net.minecraft.core.SectionPos.of(decoded.section).origin()
                decoded.removed.stream().forEach { idx ->
                    opened.add(base.offset(idx and 15, idx shr 8, (idx shr 4) and 15))
                }
            }
            check(opened == area.toSet() - deniedCell)
            for (cancel in listOf(false,true)) {
                val control = GraspControl(23, cancel)
                GraspControl.codec.encode(buf, control)
                check(GraspControl.codec.decode(buf) == control)
            }
            val denied = GraspDenied(23)
            GraspDenied.codec.encode(buf, denied)
            check(GraspDenied.codec.decode(buf) == denied && !buf.isReadable)
            val ready = GraspReady(owner, 217)
            GraspReady.codec.encode(buf, ready)
            check(GraspReady.codec.decode(buf) == ready && !buf.isReadable)
            for (radius in Grasp.radii) for (share in Grasp.shares) {
                val scale = GraspScale(radius, share)
                GraspScale.codec.encode(buf, scale)
                check(GraspScale.codec.decode(buf) == scale && !buf.isReadable)
            }
        } finally {
            buf.release()
        }

        val mark = GraspMark(anchor, 14, 9, linkedMapOf(
            anchor to Blocks.STONE.defaultBlockState(), anchor.below() to Blocks.IRON_ORE.defaultBlockState()))
        val encoded = GraspMark.codec.encodeStart(JsonOps.INSTANCE, mark).getOrThrow()
        val decoded = GraspMark.codec.parse(JsonOps.INSTANCE, encoded).getOrThrow()
        check(decoded.anchor == mark.anchor && decoded.lift == mark.lift &&
            decoded.total == mark.total && decoded.cells == mark.cells)
        val stone = net.minecraft.world.level.block.state.BlockState.CODEC.encodeStart(
            JsonOps.INSTANCE, Blocks.STONE.defaultBlockState()).getOrThrow()
        val old = com.google.gson.JsonParser.parseString(
            """{"anchor":[-140,84,94],"lift":14,"total":1,"blocks":[{"pos":[-140,84,94],"state":$stone}]}""")
        val legacy = GraspMark.codec.parse(JsonOps.INSTANCE, old).getOrThrow()
        check(legacy.radius == 4 && legacy.cells[anchor]?.block === Blocks.STONE)
        val oldWide = GraspMark(anchor, 14, 2, linkedMapOf(
            anchor.offset(32, -64, 32) to Blocks.STONE.defaultBlockState(),
            anchor.offset(-32, 0, -32) to Blocks.STONE.defaultBlockState()), 32)
        val oldWideJson = GraspMark.codec.encodeStart(JsonOps.INSTANCE, oldWide).getOrThrow().asJsonObject
        oldWideJson.remove("edge") // The old compact format contained radius but no edge.
        val oldWideDecoded = GraspMark.codec.parse(JsonOps.INSTANCE, oldWideJson).getOrThrow()
        check(oldWideDecoded.edge == 65 && oldWideDecoded.cells == oldWide.cells)
        val volume = 32 * 32 * 32
        check(Grasp.converted(2, volume, volume) == 0 && Grasp.converted(8, volume, volume) in 2 until volume)
        check(Grasp.converted(46, volume, volume) == volume)
        check(Grasp.edge(16) == 32 && Grasp.radii.last() == 16)
        check(GraspExcavation.contains(0.0, 0.0, 0.0, 16.0))
        val rim = (0 until 64).map {
            val a = it * Math.PI / 32.0
            GraspExcavation.contains(14.4 * kotlin.math.cos(a), 0.0, 14.4 * kotlin.math.sin(a), 16.0)
        }
        check(rim.any { it } && rim.any { !it })
        check(Grasp.converted(Grasp.DRAW, volume, volume) == volume && Grasp.converted(Grasp.DRAW, volume, 17) == 17)
        check((0..Grasp.DRAW).map { Grasp.converted(it, volume, volume) }.zipWithNext().all { (a,b) -> a <= b })
        check(Grasp.blastRadius(1) == 8.0 && Grasp.blastRadius(volume) == 32.0)
        check(Grasp.power(1) == .24 && Grasp.power(volume) == 1.0)
        GraspPullCheck.run()
        val lower = Blocks.OAK_DOOR.defaultBlockState()
        val door = mapOf(anchor to lower, anchor.above() to
            lower.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER))
        val order = Grasp.order(anchor, door)
        check(Grasp.quota(0, order, door) == 2)
        check(Grasp.completePair(0, order, door) == 0)
        check(Grasp.completePair(1, order, door) == 2)
        check(Grasp.portion(2, 2, order, door) == 0 && Grasp.portion(46, 2, order, door) == 2)
        val clustered = (0..63).associate {
            anchor.offset(it % 8 - 4, -3, it / 8 - 4) to Blocks.STONE.defaultBlockState()
        }.toMutableMap()
        val base = anchor.offset(-1, -1, 0)
        clustered[base.below()] = Blocks.STONE.defaultBlockState()
        clustered[base] = lower
        clustered[base.above()] = door.getValue(anchor.above())
        val grouped = Grasp.order(anchor, clustered, eye = Vec3.atLowerCornerOf(anchor.above(30)))
        check(grouped.size == clustered.size && grouped.toSet() == clustered.keys)
        check(grouped.indexOf(base.above()) == grouped.indexOf(base) + 1)
        check(Grasp.shares.none { Grasp.quota(it, grouped, clustered) == grouped.indexOf(base.above()) })
    }

    /** The sparse fixture exercises the full footprint, depth, maximum
     * displacement, packet, and return shot without slowing down normal CI.
     * Set AXIOM_GRASP_DENSE=1 to fill and move all 32,768 blocks, or
     * water to put a lake and a waterlogged shelf across the top. */
    private fun mountain(helper: GameTestHelper) {
        val level = helper.level
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomMountain]"))
        val hand = InteractionHand.MAIN_HAND
        val staff = ItemStack(BuiltInRegistries.ITEM.getValue(id("grasp")))
        val rule = GraspTerrain.enabled.get()
        val oldRule = level.gameRules.get(rule)
        val data = GraspData.get(level)
        val root = helper.absoluteVec(Vec3(.5, .0, .5))
        val a = BlockPos(floor(root.x / 16).toInt() * 16 + 8, level.maxY - Grasp.RISE - 3,
            floor(root.z / 16).toInt() * 16 + 8)
        val stone = Blocks.STONE.defaultBlockState()
        val air = Blocks.AIR.defaultBlockState()
        val mode = System.getenv("AXIOM_GRASP_DENSE")
        val dense = mode == "1" || mode == "water"
        val wet = mode == "water"
        val water = Blocks.WATER.defaultBlockState()
        val shelf = Blocks.STONE_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true)
        fun material(p: BlockPos) = when {
            !wet -> stone
            p.y > a.y - 12 -> water
            p.y == a.y - 12 -> shelf
            else -> stone
        }
        val points = BlockPos.betweenClosed(a.offset(-16,-31,-16), a.offset(15,0,15))
            .asSequence().filter { dense || it.y == a.y || it == a.below(31) }.map { it.immutable() }.toList()
        val positions = points.flatMap { listOf(it, it.above(128)) }
        val focus = Vec3.atCenterOf(a)
        val vetoAt = a.east(12)
        var protect = false
        var rebuild = false
        val veto = Consumer<BreakBlockEvent> {
            if (protect && it.player === player && it.pos == vetoAt) it.isCanceled = true
            if (rebuild && it.player === player && it.pos == a) {
                rebuild = false
                level.setBlockAndUpdate(a.east(), air)
                level.setBlockAndUpdate(a.east(), stone)
            }
        }
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
        player.setItemInHand(hand,staff)
        player.snapTo(focus.add(.0, 9.0, .0), .0f, 90f)
        player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(),16))
        val cp = player.chunkPosition()
        for (x in cp.x()-2..cp.x()+2) for (z in cp.z()-2..cp.z()+2) level.getChunk(x,z)
        check(positions.all { level.getBlockState(it).isAir }) { "Occupied mountain test space at $a" }
        level.gameRules.set(rule,true,level.server)
        NeoForge.EVENT_BUS.addListener(BreakBlockEvent::class.java, veto)
        try {
            GraspStaff.scale(player, 16, 100)
            for (p in points) level.setBlock(p, material(p), 2 or 16)
            val surface = if (wet) a.below(12) else a
            val target = checkNotNull(GraspStrike.aim(player, emptySet()) { true })
            check(target.block == surface)
            check(GraspStrike.aim(player, emptySet()) { it != surface } == null)
            val behind = checkNotNull(GraspStrike.aim(player, setOf(surface)) { true })
            val nextSurface = if (dense) surface.below() else a.below(31)
            check(behind.block == nextSurface)
            val t0 = System.nanoTime()
            check(staff.use(level,player,hand).consumesAction() && player.isUsingItem) {
                val sight = RiftSight(player)
                val chunks = (-2..2).flatMap { x -> (-2..2).map { z -> a.offset(x*16,0,z*16) } }
                "Cannot select 32 at $a, hit=${Grasp.ray(player, Grasp.RANGE).blockPos}, unavailable=" +
                    chunks.filterNot(sight::valid).map { level.getChunkAt(it).fullStatus }
            }
            val t1 = System.nanoTime()
            player.xRot = -70f
            player.releaseUsingItem()
            val t2 = System.nanoTime()
            val mark = checkNotNull(data[player.uuid]) { "Maximum lift failed at $a" }
            check(mark.anchor == a.above(128) && mark.cells.size == points.size && mark.radius == 16 && mark.edge == 32)
            check(points.all { level.getBlockState(it).isAir && level.getBlockState(it.above(128)) === material(it) })
            val ops = net.minecraft.nbt.NbtOps.INSTANCE
            val saved = GraspMark.codec.encodeStart(ops, mark).getOrThrow()
            val loaded = GraspMark.codec.parse(ops, saved).getOrThrow()
            check(loaded.radius == 16 && loaded.edge == 32 && loaded.lift == 128 && loaded.cells == mark.cells)
            val held = GraspGrip(player, hand, staff, RiftSight(player), mark, .0)
            check(staff.use(level,player,hand).consumesAction() && player.isUsingItem)
            LivingEntity::class.java.getDeclaredField("useItemRemaining").apply { isAccessible = true }
                .setInt(player, Grasp.HOLD - Grasp.DRAW)
            player.xRot = -90f
            check(GraspStrike.aim(player, emptySet()) { true }?.block == a.above(97))
            val sky = checkNotNull(GraspStrike.aim(held))
            check(sky.block == null && kotlin.math.abs(sky.end.distanceTo(player.eyePosition) - Grasp.REACH) < .001)
            val t3 = System.nanoTime()
            player.releaseUsingItem()
            val t4 = System.nanoTime()
            check(data[player.uuid] == null && positions.all { level.getBlockState(it).isAir })
            GraspExcavation.advance(level, level.gameTime + 30L)
            val heap = java.lang.management.ManagementFactory.getMemoryPoolMXBeans()
                .filter { it.type == java.lang.management.MemoryType.HEAP }.sumOf { it.peakUsage.used } shr 20
            println("AXIOM_GRASP cells=${points.size} wet=$wet selectMs=${(t1-t0)/1e6} liftMs=${(t2-t1)/1e6} consumeMs=${(t4-t3)/1e6} heapPoolPeaksMiB=$heap")

            // A shot must not collect a same-state rebuild between the throw
            // and implosion, even for a single unit with no section queue.
            val single = GraspShot(player.uuid, focus.add(.0, 30.0, .0), focus, 1, true)
            val due = level.gameTime + Grasp.flight(single.core, focus) + Grasp.IMPLODE
            level.setBlockAndUpdate(a, stone)
            level.setBlockAndUpdate(a.east(), stone)
            GraspExcavation.submit(held, focus, 16.0, single)
            level.setBlockAndUpdate(a.east(), air)
            level.setBlockAndUpdate(a.east(), stone)
            GraspExcavation.advance(level, due - 1)
            check(level.getBlockState(a) === stone)
            GraspExcavation.advance(level, due)
            check(level.getBlockState(a).isAir && level.getBlockState(a.east()) === stone)
            GraspExcavation.submit(held, focus, 16.0, single)
            level.gameRules.set(rule, false, level.server)
            GraspExcavation.advance(level, due)
            level.gameRules.set(rule, true, level.server)
            GraspExcavation.advance(level, due + 1)
            check(level.getBlockState(a.east()) === stone)
            level.setBlockAndUpdate(a.east(), air)
            protect = true
            for (p in listOf(a, vetoAt, a.west(24))) level.setBlockAndUpdate(p, stone)
            GraspExcavation.submit(held, focus, 19.0)
            level.setBlockAndUpdate(a.west(), stone)
            repeat(75) { GraspExcavation.advance(level) }
            check(level.getBlockState(a).isAir && level.getBlockState(a.west()) === stone &&
                level.getBlockState(vetoAt) === stone &&
                level.getBlockState(a.west(24)) === stone)
            level.setBlockAndUpdate(a, stone)
            level.setBlockAndUpdate(a.east(), stone)
            rebuild = true
            GraspExcavation.submit(held, focus, 19.0)
            repeat(75) { GraspExcavation.advance(level) }
            check(!rebuild && level.getBlockState(a.east()) === stone && level.getBlockState(a) === stone)
            GraspExcavation.submit(held, focus, 19.0)
            level.gameRules.set(rule,false,level.server)
            GraspExcavation.advance(level)
            level.gameRules.set(rule,true,level.server)
            repeat(8) { GraspExcavation.advance(level) }
            check(level.getBlockState(a) === stone)
            if (System.getenv("AXIOM_GRASP_CRATER") == "1") {
                protect = false
                for (p in listOf(a, a.east(), a.west(), vetoAt, a.west(24))) level.setBlockAndUpdate(p, air)
                GraspCraterCheck.run(held, focus)
            }
        } finally {
            NeoForge.EVENT_BUS.unregister(veto)
            player.stopUsingItem()
            GraspStaff.cancel(player)
            data[player.uuid] = null
            player.setItemInHand(hand,ItemStack.EMPTY)
            for (p in positions) if (!level.getBlockState(p).isAir) level.setBlock(p, air, 2 or 16)
            level.gameRules.set(rule,oldRule,level.server)
        }
    }

    /** Use actual server fluid ticks: suspended water must neither spread nor
     * lose its level, while a neighbouring unmarked source falls normally. */
    private fun water(helper: GameTestHelper) {
        val level = helper.level
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[GraspWater]"))
        val hand = InteractionHand.MAIN_HAND
        val staff = ItemStack(BuiltInRegistries.ITEM.getValue(id("grasp")))
        val rule = GraspTerrain.enabled.get()
        val oldRule = level.gameRules.get(rule)
        val data = GraspData.get(level)
        val root = BlockPos.containing(helper.absoluteVec(Vec3(.5, .0, .5)))
        val a = BlockPos((root.x and -16) + 8, level.maxY - 50, (root.z and -16) + 8)
        val height = 14
        val above = a.above(height)
        val water = Blocks.WATER.defaultBlockState()
        val air = Blocks.AIR.defaultBlockState()
        val slab = Blocks.STONE_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true)
        val current = water.setValue(BlockStateProperties.LEVEL, 4)
        val lily = a.north(3)
        val mined = a.offset(-3, 0, 3)
        val samples = linkedMapOf(
            a to water, a.below() to water, a.below(2) to water,
            a.east(3) to slab, a.west(3) to current, mined to slab,
            lily to water, lily.above() to Blocks.LILY_PAD.defaultBlockState(),
            a.south(3).below() to Blocks.STONE.defaultBlockState(), a.south(3) to Blocks.SEAGRASS.defaultBlockState()
        )
        val control = above.east(6)
        val region = BlockPos.betweenClosed(a.offset(-5,-5,-5), above.offset(7,2,5))
        check(region.all { level.getBlockState(it).isAir })
        var deny = true
        var refused = false
        val protect = Consumer<BreakBlockEvent> {
            if (it.player === player && it.pos == above.east(3) && deny) {
                refused = true
                it.isCanceled = true
            }
        }
        fun finish() {
            NeoForge.EVENT_BUS.unregister(protect)
            player.stopUsingItem()
            GraspStaff.cancel(player)
            data[player.uuid] = null
            player.setItemInHand(hand, ItemStack.EMPTY)
            for (p in region) if (!level.getBlockState(p).isAir) level.setBlock(p, air, 2 or 16)
            level.gameRules.set(rule, oldRule, level.server)
        }
        fun stage(action: () -> Unit) {
            try {
                action()
            } catch (e: Throwable) {
                finish()
                error("Water: ${e.message} @ ${e.stackTrace.firstOrNull()}")
            }
        }
        NeoForge.EVENT_BUS.addListener(BreakBlockEvent::class.java, protect)
        stage {
            level.gameRules.set(rule, true, level.server)
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            player.setItemInHand(hand, staff)
            player.snapTo(Vec3.atCenterOf(a).add(.0, 24.0, .0), 0f, 90f)
            player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(), 16))
            GraspStaff.scale(player, 4)
            for ((p, state) in samples) level.setBlock(p, state, 2 or 16)
            check(Grasp.ray(player, Grasp.RANGE, fluid = true).blockPos == a)
            check(Grasp.ray(player, Grasp.REACH).blockPos != a)
            val (selection, lever) = checkNotNull(GraspTerrain.select(player, RiftSight(player), data, 4))
            check(staff.use(level, player, hand).consumesAction())
            var lo = -90f
            var hi = 90f
            repeat(24) {
                val mid = (lo + hi) / 2
                if (Grasp.height(90f, mid, lever, selection.lift, selection.clearance, Grasp.view(player.eyePosition, selection)) > height) lo = mid else hi = mid
            }
            player.xRot = hi
            player.releaseUsingItem()
            val mark = checkNotNull(data[player.uuid])
            check(mark.anchor == above && mark.cells == samples.mapKeys { it.key.above(height) })
            check(!GraspTerrain.excavatable(player, above, water) && !GraspTerrain.excavatable(player, above.east(3), slab))
            for (block in listOf(Blocks.KELP, Blocks.KELP_PLANT, Blocks.KELP, Blocks.WATER)) {
                level.setBlock(above, block.defaultBlockState(), 2 or 16)
                check(data.marked(above) && mark.cells[above] === level.getBlockState(above))
            }
            check(level.destroyBlock(mined.above(height), false))
            check(mark.cells[mined.above(height)] === water)
            samples[mined] = water
            check(samples.keys.all { level.getBlockState(it).isAir })
            val ops = net.minecraft.nbt.NbtOps.INSTANCE
            val saved = GraspMark.codec.encodeStart(ops, mark).getOrThrow()
            data[player.uuid] = GraspMark.codec.parse(ops, saved).getOrThrow()
            val order = Grasp.order(above, mark.cells, level)
            check(order.indexOf(lily.above(height + 1)) < order.indexOf(lily.above(height)))
            GraspStaff.scale(player, 4, 0)
            check(staff.use(level, player, hand).consumesAction())
            LivingEntity::class.java.getDeclaredField("useItemRemaining").apply { isAccessible = true }
                .setInt(player, Grasp.HOLD - Grasp.DRAW)
            player.xRot = -90f
            player.releaseUsingItem()
            GraspExcavation.advance(level, level.gameTime + 30L)
            GraspStaff.scale(player, 4, 100)
            check(data[player.uuid]?.cells?.size == samples.size - 1 && level.getBlockState(above.below(2)).isAir)
            repeat(12) { player.cooldowns.tick() }
            player.isShiftKeyDown = true
            check(staff.use(level, player, hand) == InteractionResult.FAIL && refused)
            for ((p, state) in checkNotNull(data[player.uuid]).cells) {
                if (Grasp.hasWater(state)) level.scheduleTick(p, state.fluidState.type, 1)
            }
            level.setBlockAndUpdate(control, water)
        }
        helper.runAfterDelay(7) {
            stage {
                check(!level.getFluidState(control.below()).isEmpty) { "Unmarked water did not flow" }
                for ((p, state) in samples) if (p != a.below(2)) {
                    check(level.getBlockState(p.above(height)) === state) { "Water changed at $p" }
                }
                check(listOf(above.below(2), above.east(), above.east(2), above.east(3).below(),
                    above.west(3).below(), above.south(3).east(), mined.above(height - 1)).all { level.getBlockState(it).isAir })
                deny = false
                check(staff.use(level, player, hand).consumesAction() && data[player.uuid] == null)
            }
        }
        helper.runAfterDelay(14) {
            stage {
                check(!level.getFluidState(above.below(2)).isEmpty) { "Source did not resume" }
                check(level.getBlockState(above.west(3)) !== current) { "Current did not resume" }
                check(!level.getFluidState(above.east(2)).isEmpty) { "Waterlogged slab did not resume" }
            }
            finish()
            lava(helper)
        }
    }

    /** Lava remains real terrain, including flowing and falling states. It
     * cannot spread, decay, ignite or solidify until its binding is released. */
    private fun lava(helper: GameTestHelper) {
        val level = helper.level
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[GraspLava]"))
        val hand = InteractionHand.MAIN_HAND
        val staff = ItemStack(BuiltInRegistries.ITEM.getValue(id("grasp")))
        val rule = GraspTerrain.enabled.get()
        val oldRule = level.gameRules.get(rule)
        val data = GraspData.get(level)
        val root = BlockPos.containing(helper.absoluteVec(Vec3(.5, .0, .5)))
        val a = BlockPos((root.x and -16) + 8, level.maxY - 50, (root.z and -16) + 8)
        val above = a.above(14)
        val source = Blocks.LAVA.defaultBlockState()
        val flowing = source.setValue(BlockStateProperties.LEVEL, 4)
        val falling = source.setValue(BlockStateProperties.LEVEL, 8)
        val stone = Blocks.STONE.defaultBlockState()
        val air = Blocks.AIR.defaultBlockState()
        val samples = linkedMapOf(a to source, a.below() to source, a.below(2) to source,
            a.east(4) to source, a.west(3) to flowing, a.south(3) to falling,
            a.north(3) to source, a.south(3).below() to stone)
        val control = above.west(6)
        val contact = above.east(5)
        val contactLava = contact.west()
        val freeSource = above.north(3)
        val placed = samples.mapKeys { it.key.above(14) }
        val region = BlockPos.betweenClosed(a.offset(-7, -5, -5), above.offset(7, 4, 5))
        val delay = source.fluidState.type.getTickDelay(level).toLong()
        var remaining = placed.keys.toSet()
        var toConvert = emptyList<BlockPos>()
        check(region.all { level.getBlockState(it).isAir })
        fun finish() {
            player.stopUsingItem()
            GraspStaff.cancel(player)
            data[player.uuid] = null
            player.setItemInHand(hand, ItemStack.EMPTY)
            for (p in region) if (!level.getBlockState(p).isAir) level.setBlock(p, air, 2 or 16)
            level.gameRules.set(rule, oldRule, level.server)
        }
        fun stage(action: () -> Unit) {
            try {
                action()
            } catch (e: Throwable) {
                finish()
                error("Lava: ${e.message} @ ${e.stackTrace.firstOrNull()}")
            }
        }
        fun hold(ticks: Int) {
            LivingEntity::class.java.getDeclaredField("useItemRemaining").apply { isAccessible = true }
                .setInt(player, Grasp.HOLD - ticks)
        }
        stage {
            level.gameRules.set(rule, true, level.server)
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL)
            player.setItemInHand(hand, staff)
            player.snapTo(Vec3.atCenterOf(a).add(.0, 24.0, .0), 0f, 90f)
            player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(), 16))
            GraspStaff.scale(player, 4)
            for ((p, state) in samples) level.setBlock(p, state, 2 or 16)
            check(Grasp.ray(player, Grasp.RANGE, fluid = true).blockPos == a)
            check(Grasp.ray(player, Grasp.REACH).blockPos != a)
            val (selection, lever) = checkNotNull(GraspTerrain.select(player, RiftSight(player), data, 4))
            check(selection.cells == samples)
            check(staff.use(level, player, hand).consumesAction())
            // Put water beside the destination only after selecting the source.
            // It must be unable to solidify lava even during lift publication.
            for (p in listOf(contact.below(), contact.east(), contact.north(), contact.south()))
                level.setBlock(p, stone, 2 or 16)
            level.setBlock(contact, Blocks.WATER.defaultBlockState(), 2 or 16)
            var lo = -90f
            var hi = 90f
            repeat(24) {
                val mid = (lo + hi) / 2
                if (Grasp.height(90f, mid, lever, selection.lift, selection.clearance,
                        Grasp.view(player.eyePosition, selection)) > 14) lo = mid else hi = mid
            }
            player.xRot = hi
            player.releaseUsingItem()
            val mark = checkNotNull(data[player.uuid])
            check(mark.anchor == above && mark.cells == placed)
            check(samples.keys.all { level.getBlockState(it).isAir })
            check(placed.all { (p, state) -> level.getBlockState(p) === state })
            check(!GraspTerrain.excavatable(player, above, source))
            check(!level.getFluidState(contactLava).canBeReplacedWith(level, contactLava, Fluids.WATER, Direction.DOWN))

            // Exercise random ticks independently of scheduled liquid flow.
            val wood = freeSource.west()
            level.setBlock(wood, Blocks.OAK_PLANKS.defaultBlockState(), 2 or 16)
            val random = RandomSource.create(517L)
            repeat(128) { source.fluidState.randomTick(level, freeSource, random) }
            check(level.getBlockState(wood.above()).isAir)
            level.setBlock(wood, air, 2 or 16)

            toConvert = Grasp.order(above, mark.cells, level, player.eyePosition).take(2)
            check(toConvert.all { Grasp.hasLiftableFluid(mark.cells.getValue(it)) })
            GraspStaff.scale(player, 4, 25)
            check(staff.use(level, player, hand).consumesAction())
            hold(6)
            player.releaseUsingItem()
            val paused = checkNotNull(data[player.uuid])
            check(paused.charge?.spent == 1 && paused.charge?.target == 2)
            remaining = placed.keys - toConvert.first()
            check(paused.cells.keys == remaining && level.getBlockState(toConvert.first()).isAir)
            val ops = net.minecraft.nbt.NbtOps.INSTANCE
            val saved = GraspMark.codec.encodeStart(ops, paused).getOrThrow()
            data[player.uuid] = GraspMark.codec.parse(ops, saved).getOrThrow()
            for ((p, state) in paused.cells) {
                if (Grasp.hasLiftableFluid(state)) level.scheduleTick(p, state.fluidState.type, 1)
            }
            level.setBlockAndUpdate(control, source)
        }
        helper.runAfterDelay(delay + 2) {
            stage {
                check(!level.getFluidState(control.below()).isEmpty) { "Unmarked lava did not flow" }
                check(remaining.all { level.getBlockState(it) === placed[it] })
                check(level.getBlockState(freeSource.below()).isAir && level.getBlockState(above.west(3).below()).isAir)
                check(level.getBlockState(toConvert.first()).isAir)
                check(data[player.uuid]?.charge?.spent == 1)
                check(staff.use(level, player, hand).consumesAction())
                hold(Grasp.DRAW)
                player.xRot = -90f
                player.releaseUsingItem()
                GraspExcavation.advance(level, level.gameTime + 30L)
                remaining = placed.keys - toConvert.toSet()
                val mark = checkNotNull(data[player.uuid])
                check(mark.charge == null && mark.cells.keys == remaining)
                check(toConvert.all { level.getBlockState(it).isAir })
                check(remaining.all { level.getBlockState(it) === placed[it] })
                repeat(12) { player.cooldowns.tick() }
                player.isShiftKeyDown = true
                check(staff.use(level, player, hand).consumesAction() && data[player.uuid] == null)
                check(level.getBlockState(contactLava).block === Blocks.OBSIDIAN) { "Lava contact did not resume" }
            }
        }
        helper.runAfterDelay(2 * delay + 4) {
            stage {
                check(!level.getFluidState(freeSource.below()).isEmpty) { "Source lava did not resume" }
                check(level.getBlockState(above.west(3)) !== flowing) { "Flowing lava did not resume" }
            }
            finish()
            helper.succeed()
        }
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
        val stalk = ground.offset(3, 1, 2)
        val flower = ground.offset(-3, 2, 2)
        val rim = listOf(ground, stalk.below(), stalk, stalk.above(), flower.below(), flower)
        val original = (possible + chest + cactus + cactus.below() + rim).associateWith(level::getBlockState)
        check(original.values.all { it.isAir })
        val initialPitch = Math.toDegrees(atan(6.0/21.0)).toFloat()
        var liftLever = 21.0
        lateinit var liftView: GraspView
        var liftDepth = 9
        var liftLimit = Grasp.RISE
        fun pitch(height: Int): Float {
            var low = -90f
            var high = initialPitch
            repeat(23) {
                val current = (low + high) / 2
                if (Grasp.height(initialPitch, current, liftLever, liftLimit, liftDepth, liftView) > height) low = current else high = current
            }
            return high
        }
        fun aim(yaw: Float, pitch: Float) {
            player.snapTo(eye.subtract(.0,player.eyeHeight.toDouble(),.0),yaw,pitch)
        }
        val remaining = LivingEntity::class.java.getDeclaredField("useItemRemaining").apply { isAccessible = true }
        fun hold(ticks: Int) {
            check(player.isUsingItem)
            remaining.setInt(player, Grasp.HOLD - ticks)
        }
        fun begin(select: Boolean = true) {
            if (select) {
                aim(0f,initialPitch)
                val (mark, lever) = checkNotNull(GraspTerrain.select(player, RiftSight(player), data, 4))
                liftView = Grasp.view(player.eyePosition, mark)
                liftLever = lever
                liftDepth = mark.clearance
                liftLimit = mark.lift
            }
            check(staff.use(level,player,hand).consumesAction() && player.isUsingItem)
        }
        fun release(settle: Boolean = true) {
            player.releaseUsingItem()
            check(!player.isUsingItem)
            if (settle) {
                GraspExcavation.advance(level, level.gameTime + 30L)
            }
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
            GraspStaff.scale(player, 4, 100)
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
            GraspStaff.scale(player, 4)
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
                GraspStaff.scale(other, 4)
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
            val consumed = Grasp.quota(50, expectedOrder, lifted.cells)
            check(consumed in 2 until lifted.total)
            check(expectedOrder.zipWithNext().all { (a,b) -> a.y <= b.y })
            // Interrupting a preview has no material cost or cooldown.
            begin(false)
            hold(39)
            player.stopUsingItem()
            placed(14)
            check(!player.cooldowns.isOnCooldown(staff))
            GraspStaff.scale(player, 4, 50)
            fun pausedAt(ticks: Int): GraspCharge {
                val mark = checkNotNull(data[player.uuid])
                val charge = checkNotNull(mark.charge)
                val n = Grasp.converted(ticks, consumed, consumed)
                check(charge.ticks == ticks && charge.target == consumed && charge.spent == n)
                check(mark.cells.keys.toList() == expectedOrder.drop(n))
                check(expectedOrder.take(n).all { level.getBlockState(it).isAir && !data.marked(it) })
                check(mark.cells.all { (p, state) -> level.getBlockState(p) === state && data.marked(p) })
                check(!player.cooldowns.isOnCooldown(staff))
                return charge
            }
            begin(false)
            hold(20)
            release()
            val paused = pausedAt(20)
            check(paused.spent in 1 until consumed)
            val ops = net.minecraft.nbt.NbtOps.INSTANCE
            fun reload() {
                val mark = checkNotNull(data[player.uuid])
                val copy = GraspMark.codec.parse(ops, GraspMark.codec.encodeStart(ops, mark).getOrThrow()).getOrThrow()
                check(copy.charge == mark.charge && copy.cells.keys.toList() == mark.cells.keys.toList())
                data[player.uuid] = copy
            }
            reload()
            // The portion is locked until this star is thrown. Neither time
            // nor pointing away can advance or reorder a paused conversion.
            GraspStaff.scale(player, 4, 100)
            aim(180f,-15f)
            repeat(50) { GraspStaff.tick(player) }
            check(pausedAt(20) == paused)
            begin(false)
            hold(9)
            release()
            val advanced = pausedAt(29)
            check(advanced.spent > paused.spent && advanced.shards == paused.shards && advanced.focus == paused.focus)
            breakVeto = expectedOrder[consumed - 1]
            broke = false
            begin(false)
            hold(Grasp.DRAW)
            aim(180f,-15f)
            release()
            check(broke)
            check(pausedAt(29) == advanced)
            check(!player.cooldowns.isOnCooldown(staff))
            breakVeto = null
            begin(false)
            hold(Grasp.DRAW - 29)
            aim(180f,-15f)
            release()
            val partial = checkNotNull(data[player.uuid])
            check(partial.cells.keys == expectedOrder.drop(consumed).toSet())
            check(expectedOrder.take(consumed).all { level.getBlockState(it).isAir })
            check(partial.cells.all { (p,s) -> level.getBlockState(p) === s })
            val survivor = partial.cells.toMap()
            cooldown()
            GraspStaff.scale(player, 4, 100)
            begin(false)
            hold(Grasp.DRAW)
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
            GraspStaff.control(player, GraspControl(120, false))
            hold(Grasp.DRAW)
            GraspStaff.control(player, GraspControl(120, false, true))
            release()
            check(one.cells.isEmpty() && one.charge?.spent == 1 && one.charge?.ticks == Grasp.DRAW - 1)
            check(level.getBlockState(anchor.above(14)).isAir && !data.marked(anchor.above(14)))
            reload()
            // A saved star with no remaining blocks must survive reloading.
            // A new block in the vacated volume is unrelated to this star.
            level.setBlockAndUpdate(anchor.above(14), Blocks.GOLD_BLOCK.defaultBlockState())
            begin(false)
            GraspStaff.control(player, GraspControl(121, false))
            GraspStaff.control(player, GraspControl(120, false, true))
            hold(1)
            aim(180f,-15f)
            release()
            check(data[player.uuid] == null && level.getBlockState(anchor.above(14)).block === Blocks.GOLD_BLOCK)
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
                    hold(Grasp.DRAW)
                    aim(180f, 0f)
                    release(settle = false)
                    check(target.isAlive && target.health == hp)
                    GraspExcavation.advance(level, level.gameTime + Grasp.IMPLODE)
                    check(target.isAlive && target.health == hp)
                    GraspExcavation.advance(level, level.gameTime + 30L)
                    check(hp > 0 && !target.isAlive) { "Unexpected one-block damage: ${hp - target.health}" }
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
            hold(Grasp.DRAW)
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
            hold(Grasp.DRAW)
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
            hold(Grasp.DRAW)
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
            check(Grasp.order(lifted.anchor, data[player.uuid]!!.cells).last() == shiftedLeaf)
            begin(false)
            level.setBlockAndUpdate(shiftedLeaf, leaves.setValue(BlockStateProperties.DISTANCE, 2))
            check(data.marked(shiftedLeaf))
            hold(Grasp.DRAW)
            aim(180f,-15f)
            release()
            check(level.getBlockState(shiftedLeaf).isAir && data[player.uuid] == null)
            cooldown()

            reset(single = true)
            level.setBlockAndUpdate(anchor, Blocks.GRASS_BLOCK.defaultBlockState())
            level.setBlockAndUpdate(anchor.above(), Blocks.DANDELION.defaultBlockState())
            begin()
            aim(0f, pitch(14))
            release()
            val turf = anchor.above(14)
            check(data[player.uuid]?.cells?.size == 2)
            GraspStaff.scale(player, 4, 0)
            begin(false)
            hold(Grasp.DRAW)
            aim(180f,-15f)
            release()
            check(level.getBlockState(turf.above()).isAir && data[player.uuid]?.cells?.keys == setOf(turf))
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
