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
        check(first.rimPulse == 1.0 && first.rimTravel > .0)
        check(EclipseMotion(SpellTiming.CUT + 10.0).rimPulse == .0)
        fun strike(offset: Double) = EclipseMotion(SpellTiming.CLOSE + offset)
        check(strike(-6.0).charge > .8 && strike(-2.5).remaining == .0)
        check(strike(-2.5).column == .0 && strike(-1.0).column == 1.0)
        check(last.groundStrike == 1.0 && last.column == 1.0 && SpellTiming.waveRadius(.0) == 1.5)
        check(last.echo == .0 && strike(3.0).echo == 1.0 && strike(18.0).echo == .0)
        check(strike(7.0).column == .0)
        // Axial travel begins at the suspended target, irrespective of the
        // terrain height. No section of the descent can connect to the sky.
        for (height in listOf(.24, 3.24, 17.24)) {
            val focus = Vec3(.0, height + 12.16, .0)
            val floor = Vec3(.0, height, .0)
            var previous = focus
            for (step in -96..0) {
                val motion = strike(step / 12.0)
                val front = motion.front(focus, floor)
                check(front.x == .0 && front.z == .0 && front.y <= previous.y && front.y >= height - 1e-8)
                if (motion.column == .0) check(front == focus)
                check((motion.groundStrike == 1.0) == (motion.close == .0))
                previous = front
            }
            check(previous.distanceTo(floor) < 1e-8)
        }
        for (offset in listOf(-1.0, -.5, .0, .5, 1.0)) {
            val slash = EclipseMotion(SpellTiming.CUT + offset)
            val fold = EclipseMotion(SpellTiming.FOLD + offset)
            check(slash.cutHit > .94 && slash.sweep > .94)
            check(fold.foldHit > .94 && fold.thrust > .94)
            check(strike(offset).flash > .94)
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
            // Once contact begins the render path follows separate facets.
            for (tick in 105 * 3..(impact * 3).toInt()) {
                val age = tick / 3.0
                val pose = blade(age)
                val prev = blade(age - 1.0 / 3)
                check(!pose.separating)
                check(pose.axis.dot(prev.axis) > .90) { "Snap turn on pane $i at $age" }
                check(pose.tip.distanceTo(prev.tip) < 2.6) { "Jump on pane $i at $age" }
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
    }

    private fun checkFracture() {
        val faces = PrismMotion.faces
        check(faces.size == 32)
        for (i in 0..8) {
            fun passage(elapsed: Double): PrismMotion.Passage {
                val frame = PrismMotion(PrismMotion.hitAt(i) + elapsed, 12.4, 1.0)
                return frame.Passage(frame.Petal(i))
            }
            val contact = passage(.0)
            val departing = passage(.83)
            val scattered = passage(3.8)
            val aim = contact.incoming.tip.subtract(contact.incoming.tail).normalize()
            check(departing.piece(0).free > .2 && departing.piece(31).free == .0)
            val positions = faces.indices.map { scattered.piece(it).triangle.center }
            check(positions.all { it.subtract(contact.incoming.tip).dot(aim) > 1.0 })
            check(positions.count { it.distanceTo(positions.first()) > 2 } >= 12)
            for ((k, face) in faces.withIndex()) {
                check(contact.piece(k).triangle == face.triangle(contact.source))
                check(scattered.piece(k).free == 1.0)
            }
            var previous = contact
            for (step in 1..(PrismMotion.FADED * 12).toInt()) {
                val t = step / 12.0
                val now = passage(t)
                check(now.incoming.separating)
                for (k in faces.indices) {
                    val piece = now.piece(k)
                    val prior = previous.piece(k)
                    check(piece.power in .0..prior.power && piece.free >= prior.free)
                    if (t == PrismMotion.FADED) check(piece.power == .0)
                    if (piece.power < .006) continue
                    val tri = piece.triangle
                    val prev = prior.triangle
                    if (piece.power > .1) {
                        check(tri.b.subtract(tri.a).cross(tri.c.subtract(tri.a)).lengthSqr() > 1e-9)
                    }
                    if (t >= 3.0) check(tri.center.distanceTo(contact.incoming.tip) > 2.0)
                    check(minOf(tri.a.y, tri.b.y, tri.c.y) > 0) { "Buried facet $i/$k at $t" }
                    val stepSize = maxOf(prev.a.distanceTo(tri.a), prev.b.distanceTo(tri.b), prev.c.distanceTo(tri.c))
                    check(stepSize < .86) { "Facet $i/$k jumped $stepSize at $t" }
                }
                previous = now
            }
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
