package work.nekow.axiombreaker

import com.mojang.authlib.GameProfile
import io.netty.buffer.Unpooled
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
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.common.util.FakePlayerFactory
import net.neoforged.neoforge.event.PlayLevelSoundEvent
import net.neoforged.neoforge.event.RegisterGameTestsEvent
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import net.neoforged.neoforge.event.tick.PlayerTickEvent
import work.nekow.axiombreaker.glass.EclipseMotion
import work.nekow.axiombreaker.glass.PrismMotion
import java.util.UUID
import java.util.function.Consumer
import kotlin.math.floor

@EventBusSubscriber(modid = "axiombreaker")
object GlassCheck {
    @JvmStatic @SubscribeEvent
    fun register(event: RegisterGameTestsEvent) {
        val name = id("ninefold_glass")
        val environment = event.registerEnvironment(name)
        val data = TestData(environment, Identifier.withDefaultNamespace("empty"), 420, 0, true)
        event.registerTest(name, object : FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, name), data) {
            override fun run(helper: GameTestHelper) {
                checkPayload()
                checkMotion()
                checkBlades()
                checkReassembly()
                checkFracture()
                checkCasts(helper)
            }
        })
    }

    private fun id(path: String) = Identifier.fromNamespaceAndPath("axiombreaker", path)

    private fun checkPayload() {
        val rites = listOf(Rite.DECREE, Rite.PIXEL, Rite.ABYSS, Rite.GLASS, Rite.GLASS_PIXEL, Rite.STARFIRE)
        val center = Vec3(2.5, -3.25, 4.75)
        val forward = Vec3(-.6, .0, .8)
        val scenes = rites.map { rite ->
            val plain = Manifestation(center, forward, 3.125, startedAt = 7_000_000_022L)
            if (rite == Rite.ABYSS) plain.copy(rite = rite, gazeAt = center.add(.125, 1.0625, -.25), casterId = 439)
            else plain.copy(rite = rite)
        }
        val buffer = FriendlyByteBuf(Unpooled.buffer())
        try {
            for ((tag, scene) in scenes.withIndex()) {
                val start = buffer.writerIndex()
                Manifestation.codec.encode(buffer, scene)
                // Center, forward and rise occupy the first seven doubles.
                check(buffer.getUnsignedByte(start + 7 * Double.SIZE_BYTES).toInt() == tag)
            }
            for (scene in scenes) {
                val decoded = Manifestation.codec.decode(buffer)
                check(decoded == scene && decoded.type() == scene.type()) { "Payload changed on round trip: $decoded vs. $scene" }
                check(decoded.rite.glass == (scene.rite in listOf(Rite.GLASS, Rite.GLASS_PIXEL)))
                check(decoded.pixel == (scene.rite in listOf(Rite.PIXEL, Rite.GLASS_PIXEL)))
                check(decoded.rite.pixel == decoded.pixel)
            }
            check(!buffer.isReadable) { "Manifestation codec left extra bytes" }
        } finally {
            buffer.release()
        }
    }

    private fun checkMotion() {
        val first = EclipseMotion(SpellTiming.CUT.toDouble())
        val second = EclipseMotion(SpellTiming.FOLD.toDouble())
        val last = EclipseMotion(SpellTiming.CLOSE.toDouble())
        check(first.cutHit == 1.0 && first.fissure == 1.0 && first.foldHit == .0)
        check(second.foldHit == 1.0 && second.petals == 1.0 && second.cutHit == .0)
        check(last.flash == 1.0 && last.remaining == .0 && last.foldHit == .0)
        val ready = EclipseMotion(SpellTiming.CUT - 4.0)
        check(ready.lock == 1.0 && ready.cutFront > .0 && first.cutFront < .0 && first.cutTail > .0)
        check(EclipseMotion(SpellTiming.FOLD - 5.0).thrust == .0)
        check(second.thrust == 1.0 && EclipseMotion(SpellTiming.FOLD + 8.0).thrust == .0)
        fun star(offset: Double) = EclipseMotion(SpellTiming.CLOSE + offset)
        check(star(-6.0).descent == .0 && star(-2.0).remaining == .0)
        check(star(-1.0).descent == 1.0 && star(-1.0).groundStrike < 1.0)
        check(last.groundStrike == 1.0 && SpellTiming.waveRadius(.0) == 1.5)
        for (step in -24..0) {
            val motion = star(step / 4.0)
            check(motion.groundStrike == .0 || motion.descent == 1.0)
            check((motion.groundStrike == 1.0) == (motion.close == .0))
        }
        check(star(-4.0).starSpan == .0 && star(-2.0).starSpan in 1.0..last.starSpan)
        check(last.starSpan >= 100.0 && star(5.0).starSpan == last.starSpan)
        check(star(10.0).starSpan in 1.0..last.starSpan && star(17.0).starSpan == .0)
        check(star(17.0).starCore > .0 && star(20.0).starCore == .0)
        for (offset in listOf(-1.0, -.5, .0, .5, 1.0)) {
            val slash = EclipseMotion(SpellTiming.CUT + offset)
            val fold = EclipseMotion(SpellTiming.FOLD + offset)
            check(slash.cutHit > .94 && slash.sweep > .94)
            check(fold.foldHit > .94 && fold.thrust > .94)
            check(star(offset).flash > .94)
        }
    }

    private fun checkBlades() {
        val focus = Vec3(.0, 12.4, .0)
        fun frame(age: Double) = PrismMotion(age, focus.y, 1.0)
        val passes = (0..8).map(PrismMotion::hitAt).sorted()
        check(passes == listOf(121.0, 122.55, 124.0, 125.37, 126.65, 127.85, 129.0, 130.08, 131.1))
        for (i in 0..8) {
            fun blade(age: Double) = frame(age).Petal(i)
            val held = blade(115.0)
            val direction = held.tip.subtract(focus).normalize()
            fun along(p: Vec3) = p.subtract(focus).dot(direction)
            check(held.tip == blade(118.0).tip && held.tail == blade(118.0).tail)
            check(along(held.tail) > along(held.tip) && along(held.tip) > along(blade(105.0).tip))
            val impact = PrismMotion.hitAt(i)
            check(blade(impact).tip.distanceTo(focus) < 1e-8)
            val incoming = along(blade(impact - .01).tip) / .01
            val outgoing = -along(blade(impact + .01).tip) / .01
            check(incoming > 4 && kotlin.math.abs(outgoing - incoming) < .04) {
                "Pane $i stalled or jumped at contact ($incoming to $outgoing)"
            }
            for (step in -3..5) {
                val at = impact + step / 3.0
                check(along(blade(at).tip) - along(blade(at + 1.0 / 3).tip) > .65) {
                    "Pane $i lost forward progress at $at"
                }
            }
            val exit = blade(impact + 2.15)
            check(along(exit.tip) < along(exit.tail) && along(exit.tail) < -1.5) { "Early turn on pane $i" }
            val rebuilt = blade(impact + PrismMotion.REFORM)
            check(rebuilt.reversed && rebuilt.axis.dot(held.axis) < -.66 && along(rebuilt.tip) < -1) {
                "Pane $i did not reform facing the target"
            }
            val clamp = blade(143.7)
            // The return crosses in a different plane from the outward pass.
            val closing = clamp.tip.subtract(clamp.tail).normalize()
            check(clamp.tip.subtract(focus).dot(closing) > 4.0) { "Short clamp on pane $i" }
            check(clamp.tail.subtract(focus).dot(closing) < .9) { "Overrun on pane $i" }
            check(clamp.tip.distanceTo(blade(144.12).tip) < 1e-8)
            check(blade(147.95).tail.distanceTo(blade(148.0).tail) > .05)
            // The incoming and rebuilt poses are continuous while intact.
            // checkReassembly follows individual vertices between the two.
            for (tick in 105 * 3..SpellTiming.CLOSE * 3) {
                val age = tick / 3.0
                val pose = blade(age)
                val prev = blade(age - 1.0 / 3)
                if (pose.separating || prev.separating) continue
                check(pose.axis.dot(prev.axis) > .90) { "Snap turn on pane $i at $age" }
                val limit = if (pose.reversed) 4.6 else 2.6
                check(pose.tip.distanceTo(prev.tip) < limit) { "Jump on pane $i at $age" }
                if (age >= 118) check(PrismMotion(age, focus.y, .14).Petal(i).tip.distanceTo(pose.tip) < 1e-8)
                check(pose.tip.y > 0 && pose.tail.y > 0) { "Under floor $i at $age" }
                check(pose.tip.distanceTo(pose.tail) > 3.5) { "Short pane $i at $age" }
                if (age >= 115) {
                    val span = pose.at(.72, 1.0).subtract(pose.at(.72, -1.0))
                    val shaft = pose.tip.subtract(pose.tail)
                    // Project the widest section perpendicular to the visible
                    // spine. Even the fast cuts must keep a readable glass face.
                    val width = kotlin.math.abs(span.x * shaft.y - span.y * shaft.x) /
                        kotlin.math.hypot(shaft.x, shaft.y)
                    check(width > 1.42) { "Edge-on pane $i at tick $age: $width" }
                }
            }
        }
        fun shear(a: Int, b: Int, at: Double) {
            val hit = frame(at)
            val tip = hit.Petal(a).tip
            val shaft = tip.subtract(hit.Petal(a).tail)
            val normal = Vec3(-shaft.y, shaft.x, .0).normalize()
            fun side(age: Double, index: Int) = frame(age).Petal(index).tip.subtract(focus).dot(normal)
            check(hit.Petal(a).axis.dot(hit.Petal(b).axis) < -.99)
            check(side(at, a) * side(at, b) < -.8) { "Insufficient clearance on panes $a/$b" }
            for (i in listOf(a, b)) {
                val edge = hit.Petal(i)
                check(side(at - 1.9, i) * side(at, i) < -1) { "Pane $i did not shear across the seam" }
                val before = frame(at - .5).Petal(i).tip
                val after = frame(at + 2).Petal(i).tip
                check(edge.tip.distanceTo(before) > 3.1) { "Soft cut on pane $i" }
                check(edge.tip.distanceTo(frame(at + .45).Petal(i).tip) < .35) { "Lost bite on pane $i" }
                // After the bite the blade must follow through, never reset to its waiting pose.
                check(after.subtract(edge.tip).dot(edge.tip.subtract(before)) > 2) { "Pane $i reversed on the seam" }
            }
        }
        shear(0, 2, 137.6)
        shear(7, 5, 138.03)
        shear(3, 6, 141.0)
        shear(1, 8, 141.43)
        val pin = frame(143.7).Petal(4)
        check(pin.tip.y - frame(143.2).Petal(4).tip.y > 3.2)
        check(pin.tip.y > focus.y + 5 && pin.tail.y < focus.y - 1)
        for (i in 0..8) if (i != 4) {
            val jaw = frame(143.7).Petal(i)
            val compressed = frame(146.8).Petal(i)
            check(compressed.tip.distanceTo(focus) < .6 * jaw.tip.distanceTo(focus))
        }
    }

    private fun checkReassembly() {
        val faces = PrismMotion.faces
        check(faces.size == 32)
        for (i in 0..8) {
            fun passage(elapsed: Double): PrismMotion.Passage {
                val frame = PrismMotion(PrismMotion.hitAt(i) + elapsed, 12.4, 1.0)
                return frame.Passage(frame.Petal(i, reversed = false))
            }
            val contact = passage(.0)
            val departing = passage(.83)
            val scattered = passage(2.92)
            val gathering = passage(5.33)
            val locked = passage(PrismMotion.REFORM)
            check(departing.piece(0).free > .2 && departing.piece(31).free == .0)
            check(gathering.piece(0).free > .0 && gathering.piece(31).free == .0)
            check(faces.indices.all { scattered.piece(it).free > .7 })
            val aim = contact.incoming.tip.subtract(contact.incoming.tail).normalize()
            val positions = faces.indices.map { scattered.piece(it).triangle.center }
            check(positions.all { it.subtract(contact.incoming.tip).dot(aim) > 1.0 })
            check(positions.count { it.distanceTo(scattered.piece(0).triangle.center) > 2 } >= 12)
            for ((k, face) in faces.withIndex()) {
                check(contact.piece(k).triangle == face.triangle(contact.source))
                check(locked.piece(k).triangle == face.triangle(locked.receiver.nodes()))
            }
            var previous = contact
            for (step in 1..75) {
                val t = step / 12.0
                val now = passage(t)
                for (k in faces.indices) {
                    val tri = now.piece(k).triangle
                    val prev = previous.piece(k).triangle
                    check(tri.b.subtract(tri.a).cross(tri.c.subtract(tri.a)).lengthSqr() > 1e-8) {
                        "Collapsed facet $i/$k at $t"
                    }
                    check(minOf(tri.a.y, tri.b.y, tri.c.y) > 0) { "Buried facet $i/$k at $t" }
                    val stepSize = maxOf(prev.a.distanceTo(tri.a), prev.b.distanceTo(tri.b), prev.c.distanceTo(tri.c))
                    check(stepSize < .86) { "Facet $i/$k jumped $stepSize at $t" }
                }
                previous = now
            }
        }
    }

    private fun checkFracture() {
        val floor = object : GroundSurface {
            override fun peak(radius: Double) = 3.0
            override fun floorAt(local: Vec3, radius: Double, bottom: Double, feather: Double) =
                if (local.x < -5) bottom else if (local.z < -1) 3.0 else .0
        }
        val release = SpellTiming.CLOSE.toDouble()
        val start = PrismMotion(release, 15.4, 1.0)
        val before = PrismMotion(release - .05, 15.4, .14)
        val flights = start.flights(floor)
        check(flights.size == 9 * 32)
        check(flights.count { it.last } == 1 && flights.any { !it.supported })
        check(flights.single { it.last }.landing == Vec3(.0, 3.065, -3.2))
        check(flights.filter { it.contact > 184 }.single().contact == 187.0)
        check((0..8).map { start.Petal(it).angle }.distinct().size == 9)
        fun close(a: Vec3, b: Vec3) = check(a.distanceTo(b) < 1e-8) { "$a != $b" }
        for (flight in flights) {
            val face = PrismMotion.faces[flight.face]
            val original = face.triangle(start.Petal(flight.petal).nodes())
            val previous = face.triangle(before.Petal(flight.petal).nodes())
            val first = flight.triangle(release)
            val next = flight.triangle(release + .0001)
            close(original.a, first.a)
            close(original.b, first.b)
            close(original.c, first.c)
            check(first.b.subtract(first.a).cross(first.c.subtract(first.a)).lengthSqr() > 1e-9)
            val incoming = original.a.subtract(previous.a).scale(20.0)
            val outgoing = next.a.subtract(first.a).scale(10000.0)
            check(incoming.distanceTo(outgoing) < .002) { "Lost momentum on $face" }
            close(flight.position(flight.contact), flight.landing)
            check(flight.strength(release) == 1.0 && flight.strength(flight.contact) == .0)
            check(flight.contact < SpellTiming.END)
        }
    }

    private fun checkCasts(helper: GameTestHelper) {
        val caster = FakePlayerFactory.get(helper.level, GameProfile(UUID.randomUUID(), "[AxiomGlass]"))
        val main = InteractionHand.MAIN_HAND
        val off = InteractionHand.OFF_HAND
        fun staff(path: String) = ItemStack(BuiltInRegistries.ITEM.getValue(id(path)))
        val glass = staff("ninefold_glass")
        val pixel = staff("ninefold_glass_pixel")
        val staffs = listOf(glass, pixel, staff("hoarfrost"), staff("hoarfrost_pixel"), staff("abyssal_gaze"), staff("starfire_maelstrom"))
        check(staffs.none { it.isEmpty } && staffs.map { it.item }.distinct().size == staffs.size)
        val cooldownGroup = caster.cooldowns.getCooldownGroup(glass)
        check(cooldownGroup == id("hoarfrost") && staffs.all { caster.cooldowns.getCooldownGroup(it) == cooldownGroup })
        caster.setItemInHand(main, glass)
        caster.setItemInHand(off, pixel)

        // Keep both targets in the template's ticking chunk, above the other test stages.
        val template = helper.absoluteVec(Vec3(.5, 180.0, .5))
        val center = Vec3(floor(template.x / 16) * 16 + 8.5, template.y, floor(template.z / 16) * 16 + 8.5)
        val bus = NeoForge.EVENT_BUS
        val expectedCues = listOf(0 to "glass_edict", 14 to "glass_horizon", 54 to "glass_gaze",
            106 to "glass_sentence", 148 to "glass_silence")
        val expectedHits = listOf(106 to 30f, 124 to 60f, 148 to 200f)

        fun cast(hand: InteractionHand, startTick: Long, done: () -> Unit) {
            lateinit var target: LivingEntity
            val cues = mutableListOf<Pair<Int, String>>()
            val hits = mutableListOf<Pair<Int, Float>>()
            var age = 0
            var capturedAt = 0
            val hear = Consumer<PlayLevelSoundEvent.AtPosition> { event ->
                val sound = event.sound?.value()?.location() ?: return@Consumer
                if (sound.namespace == "axiombreaker" && event.position.x == center.x &&
                    event.position.z == center.z && event.position.y in center.y..center.y + 40.0) {
                    cues.add(age to sound.path)
                }
            }
            val hit = Consumer<LivingIncomingDamageEvent> { event ->
                if (event.entity === target) {
                    check(event.source.`is`(DamageTypes.INDIRECT_MAGIC) && event.source.entity === caster)
                    hits.add(age to event.originalAmount)
                }
            }

            fun observe(action: () -> Unit) {
                bus.addListener(PlayLevelSoundEvent.AtPosition::class.java, hear)
                bus.addListener(LivingIncomingDamageEvent::class.java, hit)
                try {
                    action()
                } finally {
                    bus.unregister(hit)
                    bus.unregister(hear)
                }
            }

            fun cleanupCast() {
                bus.post(PlayerEvent.PlayerLoggedOutEvent(caster))
                caster.cooldowns.removeCooldown(cooldownGroup)
                target.discard()
            }

            fun at(tick: Long, action: () -> Unit) {
                helper.runAtTickTime(tick) {
                    try {
                        action()
                    } catch (error: Exception) {
                        cleanupCast()
                        throw error
                    }
                }
            }

            fun use(which: InteractionHand) = caster.getItemInHand(which).use(helper.level, caster, which)
            helper.runAtTickTime(startTick - 3) {
                target = helper.spawnWithNoFreeWill(EntityTypes.COW, helper.relativeVec(center)).apply {
                    snapTo(center)
                    setNoAi(true)
                    setNoGravity(true)
                    getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 100.0
                    health = 100f
                }
            }

            at(startTick) {
                check(target.tickCount > 0) { "Glass target is outside ticking chunks" }
                capturedAt = target.tickCount
                caster.snapTo(center.add(.0, .0, -5.0), 0f, 8f)
                check(Targeting.find(caster) === target) { "Glass staff could not aim at the target" }
                observe {
                    val result = if (hand == main) {
                        val click = PlayerInteractEvent.EntityInteract(caster, hand, target, target.position())
                        bus.post(click)
                        check(click.isCanceled) { "Glass staff did not intercept entity interaction" }
                        click.cancellationResult
                    } else use(hand)
                    check(result.consumesAction()) { "Glass cast failed from $hand" }
                    check(staffs.all(caster.cooldowns::isOnCooldown)) { "Glass cast did not cool down all staffs" }
                    check(use(if (hand == main) off else main) == InteractionResult.FAIL) { "Swapping glass staffs bypassed cooldown" }
                }
                check(cues == expectedCues.take(1) && hits.isEmpty()) { "Unexpected glass cast start: $cues, $hits" }
                check(Stasis.held(target) && Stasis.path(target)?.glass == true && !Stasis.held(caster))
                caster.snapTo(center.add(.0, .0, -5.0), 180f, 0f)
            }

            for (elapsed in 1..192) at(startTick + elapsed) {
                age = elapsed
                caster.cooldowns.tick()
                observe { bus.post(PlayerTickEvent.Post(caster)) }
                check(staffs.all { caster.cooldowns.isOnCooldown(it) == (age < 192) }) { "Glass cooldown diverged at t$age" }
                check(cues == expectedCues.filter { it.first <= age }) { "Unexpected glass cues from $hand at t$age: $cues" }
                check(hits == expectedHits.filter { it.first <= age }) { "Unexpected glass damage from $hand at t$age: $hits" }
                if (age < SpellTiming.CLOSE) {
                    check(Stasis.held(target) && target.tickCount == capturedAt) { "Glass target ticked in stasis at t$age" }
                    check(Stasis.path(target)?.glass == true) { "Glass stasis marker was lost at t$age" }
                    if (age == SpellTiming.FIRST_TRANSFER) check(target.y > center.y + 10)
                } else if (age == SpellTiming.CLOSE) {
                    check(!Stasis.held(target) && !target.isAlive) { "Glass target survived or remained in stasis after closure" }
                }
                if (age == 192) {
                    cleanupCast()
                    done()
                }
            }
        }

        cast(main, 3) {}
        cast(off, 199) {
            caster.setItemInHand(main, ItemStack.EMPTY)
            caster.setItemInHand(off, ItemStack.EMPTY)
            helper.succeed()
        }
    }
}
