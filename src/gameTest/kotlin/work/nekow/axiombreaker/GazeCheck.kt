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
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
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
import work.nekow.particledrawing.math.Vec3 as EffectVec
import java.util.UUID
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.floor

@EventBusSubscriber(modid = "axiombreaker")
object GazeCheck {
    @JvmStatic @SubscribeEvent
    fun register(event: RegisterGameTestsEvent) {
        val name = id("abyssal_gaze")
        val environment = event.registerEnvironment(name)
        val data = TestData(environment, Identifier.withDefaultNamespace("empty"), 500, 0, true)
        event.registerTest(name, object : FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, name), data) {
            override fun run(helper: GameTestHelper) {
                checkPayload()
                checkSky()
                checkCast(helper)
            }
        })
    }

    private fun id(path: String) = Identifier.fromNamespaceAndPath("axiombreaker", path)

    private fun checkPayload() {
        val center = Vec3(2.5, -3.25, 4.75)
        val forward = Vec3(-.6, .0, .8)
        val target = center.add(.125, 1.0625, -.25)
        val plain = Manifestation(center, forward, 3.125, Rite.DECREE, 7_000_000_022L)
        val gaze = plain.copy(rite = Rite.ABYSS, gazeAt = target, casterId = 439)
        val scenes = listOf(plain, plain.copy(rite = Rite.PIXEL), gaze, gaze.copy(dismissed = true))
        val buffer = FriendlyByteBuf(Unpooled.buffer())
        try {
            scenes.forEach { Manifestation.codec.encode(buffer, it) }
            for (scene in scenes) {
                val decoded = Manifestation.codec.decode(buffer)
                check(decoded == scene && decoded.type() == scene.type()) { "Payload changed on round trip: $decoded vs. $scene" }
            }
            check(!buffer.isReadable) { "Manifestation codec left extra bytes" }
            val paths = listOf(
                LiftPath(center), LiftPath(center, target, 895L, 17), LiftPath(center, launch = 10_900L, gazeOwner = 439),
                LiftPath(center, glass = true), LiftPath(center, target, 895L, 17, glass = true),
            )
            paths.forEach { LiftPath.codec.encode(buffer, it) }
            paths.forEach { check(it == LiftPath.codec.decode(buffer)) }
            check(!buffer.isReadable) { "LiftPath codec left extra bytes" }
            for (count in listOf(1, GazeDeaths.BATCH)) {
                for (owner in listOf(-187, GazeDeaths.EDICT_OWNER, 43)) {
                    val deaths = GazeDeaths(owner, 4_294_967_301L, List(count) { java.util.UUID(38L, it.toLong()) })
                    GazeDeaths.codec.encode(buffer, deaths)
                    val received = GazeDeaths.codec.decode(buffer)
                    check(received == deaths && !buffer.isReadable)
                    check(received.erasesCorpse == (owner == 0))
                }
            }
            for (count in listOf(0, GazeDeaths.BATCH + 1)) {
                buffer.writeInt(439).writeLong(895L).writeByte(count)
                check(runCatching { GazeDeaths.codec.decode(buffer) }.exceptionOrNull() is IllegalArgumentException)
            }
        } finally {
            buffer.release()
        }
    }

    private fun checkSky() {
        // A deliberately off-centre mark catches accidental aiming at the scene origin.
        val mark = EffectVec(.125, .81, -.25)
        fun at(t: Double) = GazeMotion(t, mark)
        for (tick in 78..344) {
            check(at(tick.toDouble()).watch == 1.0) { "The watchers stopped staring at t$tick" }
        }
        for (i in 880..1000) {
            val rest = at(i / 10.0)
            check(rest.fissure == .0 && rest.opening == .0) { "The main eye opened during the quiet beat at ${i / 10.0}" }
        }
        check(at(101.0).fissure > .0 && at(125.0).opening in .0..<1.0)
        check(at(150.0).opening == 1.0)
        for (tick in 169..334) {
            val sky = at(tick.toDouble())
            check(sky.groundFocus == 1.0)
            // Conservative bound at the centre, before the socket curves away.
            val lowerLip = sky.pole.y - sky.radius * sky.up.y * sky.opening * 1.03
            check(lowerLip - mark.y > 2.5) { "The eye crowded the silhouette at t$tick" }
        }
        check(at(224.0).groundLight > at(207.0).groundLight && at(254.0).groundLight > at(238.0).groundLight)
        check(at(334.0).radius > at(334.0).pole.distanceTo(mark) * 1.8)
        check(at(380.0).groundLight == .0 && at(380.0).veil == .0)

        for ((index, cut) in listOf(181, 278).withIndex()) {
            val before = at(cut - .01)
            val after = at(cut.toDouble())
            check(at(cut - 1.0).opening == .0 && before.opening == .0 && after.opening == .0)
            check(before.shutter == 1.0 && after.shutter == 1.0 && at(cut + 2.0).opening > .0)
            check(before.tier == index && after.tier == index + 1)
        }
        for (i in 1840..3800) {
            val m = at(i / 10.0)
            val distance = m.pupil.distanceTo(mark)
            check(distance > .0 && m.pupil.add(m.axis.scale(distance)).distanceTo(mark) < 1e-8) {
                "The gaze lost the mark at t${i / 10.0}"
            }
        }
        for (i in 0..2140) check(GazeTiming.immersion(i / 10.0) == .0)
        val firstPull = GazeTiming.immersion(225.0)
        val resisted = GazeTiming.immersion(230.0)
        check(firstPull > resisted && GazeTiming.immersion(250.0) == 1.0) {
            "Immersion did not ease back between the two pulls"
        }
        check(at(214.0).sink == .0 && at(230.0).sink < at(225.0).sink)
        for (i in 2500..3340) check(at(i / 10.0).sink == 1.0)

        check(at(286.0).wide == .0 && at(303.0).wide in .0..<1.0 && at(303.0).wide > .0)
        check(at(320.0).wide == 1.0)
        val largest = at(334.0).radius
        for (i in 0..3800) {
            val t = i / 10.0
            val gaze = at(t)
            check(gaze.radius <= largest) { "The iris exceeded its verdict radius at t$t" }
            if (i in 3200..3340) check(gaze.stare == 1.0) { "The final stare eased early at t$t" }
            if (i in 3200 until 3340) {
                val next = at((i + 1) / 10.0)
                check(gaze.pupil == next.pupil && next.radius > gaze.radius) {
                    "The iris should still grow around its fixed pupil at t$t"
                }
            }
        }
        check(at(365.0).opening == .0 && at(365.0).fissure == .0)
        check(at(380.0).opening == .0 && at(380.0).fissure == .0)
    }

    private fun checkCast(helper: GameTestHelper) {
        val level = helper.level
        val caster = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomGaze]"))
        val main = InteractionHand.MAIN_HAND
        val off = InteractionHand.OFF_HAND
        fun staff(path: String) = ItemStack(BuiltInRegistries.ITEM.getValue(id(path)))
        val abyss = staff("abyssal_gaze")
        val original = staff("hoarfrost")
        val pixel = staff("hoarfrost_pixel")
        val staffs = listOf(abyss, original, pixel)
        check(staffs.none { it.isEmpty } && staffs.map { it.item }.distinct().size == 3)
        check(staffs.map { caster.cooldowns.getCooldownGroup(it) }.distinct().size == 1)
        caster.setItemInHand(main, abyss)
        caster.setItemInHand(off, original)

        // The original test stages targets close to the template and casts from up to 52 blocks higher.
        // At this height the tests may share ticking chunks without sharing targets or a barrier shell.
        val template = helper.absoluteVec(Vec3(.5, 112.0, .5))
        val center = Vec3(floor(template.x / 16) * 16 + 8.5, template.y, floor(template.z / 16) * 16 + 8.5)
        val stance = center.add(.0, .0, -5.0)
        fun spawnCow(at: Vec3) =
            helper.spawnWithNoFreeWill(EntityTypes.COW, helper.relativeVec(at)).apply {
                snapTo(at)
                setNoAi(true)
                setNoGravity(true)
                getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 100.0
                health = 100f
            }

        val near = spawnCow(center)
        val middle = spawnCow(center.add(8.0, .0, .0)).apply { health = 72f }
        val rim = spawnCow(center.add(18.0, .0, .0))
        val outside = spawnCow(center.add(-18.5, .0, .0))
        val high = spawnCow(center.add(.0, 14.5, .0))
        val immune = spawnCow(center.add(-3.0, .0, .0)).apply { setPermanentlyInvulnerable(true) }
        val bystanders = listOf(outside, high, immune)
        val startingHealth = mutableMapOf<LivingEntity, Float>(near to 100f, middle to 72f, rim to 100f)
        val anchors = startingHealth.keys.associateWith { it.position() }.toMutableMap()
        val itemStart = center.add(-4.0, 2.0, .0)
        val item = ItemEntity(level, itemStart.x, itemStart.y, itemStart.z, ItemStack(Items.DIAMOND)).apply {
            setNoGravity(true)
            deltaMovement = Vec3(.05, .0, .0)
        }
        lateinit var itemAnchor: Vec3
        lateinit var itemVelocity: Vec3
        var itemTicks = -1
        val arrow = EntityTypes.ARROW.create(level, EntitySpawnReason.COMMAND)!!
        val arrowStart = center.add(2.0, 4.0, -2.0)
        val arrowVelocity = Vec3(.013, .0, .18)
        val startHealth = caster.health
        val expectedCues = listOf(0 to "abyss_whispers", 100 to "abyss_approach", 244 to "abyss_rend")
        val cues = mutableListOf<Pair<Int, String>>()
        var age = 0
        var cuePosition = center
        lateinit var late: LivingEntity
        val damage = mutableMapOf<Int, MutableList<Float>>()
        val soundListener = Consumer<PlayLevelSoundEvent.AtPosition> { event ->
            val voice = event.sound?.value()?.location() ?: return@Consumer
            if (voice.namespace == "axiombreaker" && event.position.distanceToSqr(cuePosition) < 1e-6) {
                cues.add(age to voice.path)
            }
        }
        val damageListener = Consumer<LivingIncomingDamageEvent> { event ->
            val mob = event.entity
            if (mob in startingHealth || mob in bystanders || mob === caster || (age >= 185 && mob === late)) {
                check(event.source.`is`(DamageTypes.INDIRECT_MAGIC) && event.source.entity === caster)
                damage.getOrPut(mob.id) { mutableListOf() }.add(event.originalAmount)
                // Veto the execution on the core victim and catch any later retry.
                if (mob === near && event.originalAmount == 200f) event.isCanceled = true
            }
        }

        fun observe(action: () -> Unit) {
            damage.clear()
            val bus = NeoForge.EVENT_BUS
            bus.addListener(PlayLevelSoundEvent.AtPosition::class.java, soundListener)
            bus.addListener(LivingIncomingDamageEvent::class.java, damageListener)
            try {
                action()
            } finally {
                bus.unregister(damageListener)
                bus.unregister(soundListener)
            }
        }

        fun use(hand: InteractionHand = main) = caster.getItemInHand(hand).use(level, caster, hand)
        fun interact(target: LivingEntity): InteractionResult {
            val click = PlayerInteractEvent.EntityInteract(caster, main, target, target.position())
            NeoForge.EVENT_BUS.post(click)
            check(click.isCanceled) { "The new staff did not intercept a right-click on an entity" }
            return click.cancellationResult
        }
        fun tick() { NeoForge.EVENT_BUS.post(PlayerTickEvent.Post(caster)) }

        caster.snapTo(stance, 0f, -90f)
        observe { check(use() == InteractionResult.PASS) { "Sky use must return PASS" } }
        check(cues.isEmpty() && staffs.none { caster.cooldowns.isOnCooldown(it) } && !Stasis.held(near))

        val castTick = 3
        helper.runAfterDelay(castTick.toLong()) {
            check(level.addFreshEntity(item))
            caster.snapTo(stance, 0f, 8f)
            check(Targeting.find(caster) === near) { "The test did not aim at the core victim" }
            observe {
                check(interact(near).consumesAction()) { "Right-clicking the core victim must start the cast" }
                check(use() == InteractionResult.FAIL)
                check(use(off) == InteractionResult.FAIL) { "The original staff bypassed the shared cooldown" }
                caster.setItemInHand(off, pixel)
                check(use(off) == InteractionResult.FAIL) { "The pixel staff bypassed the shared cooldown" }
            }
            check(cues == expectedCues.take(1) && damage.isEmpty())
            check(Stasis.held(near) && (listOf(middle, rim, caster, item) + bystanders).none(Stasis::held))
            check(near.position() == center && Stasis.path(near)?.moving == false)
            check(Stasis.path(near)?.gazeOwner == caster.id)
            caster.snapTo(stance, 180f, 0f)
        }

        val other = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomOther]"))
        val secondCenter = center.add(.0, 32.0, .0)
        lateinit var secondTarget: LivingEntity
        lateinit var secondWitness: LivingEntity
        lateinit var otherTarget: LivingEntity
        for (elapsed in 1..380) helper.runAfterDelay((castTick + elapsed).toLong()) {
            age = elapsed
            caster.cooldowns.tick()
            for (staff in staffs) {
                val remaining = (380 - age) / 380f
                check(caster.cooldowns.isOnCooldown(staff) == (age < 380) &&
                    abs(caster.cooldowns.getCooldownPercent(staff, 0f) - remaining) < 1e-6f) {
                    "t$age: swapped staff did not share the 380-tick cooldown"
                }
            }
            // Health changed after capture and even after immersion. Damage
            // must use the living target's value on the tick of the drain.
            if (age == 253) {
                middle.health = 40f
                startingHealth[middle] = middle.health
            }
            // A projectile can enter after the capture window closes.
            if (age == 209) {
                arrow.snapTo(arrowStart)
                arrow.setNoGravity(true)
                arrow.deltaMovement = arrowVelocity
                check(level.addFreshEntity(arrow))
            }
            if (age == 184) {
                val last = spawnCow(center.add(-8.0, .0, .0))
                startingHealth[last] = last.health
                anchors[last] = last.position()
            }
            if (age == 185) late = spawnCow(center.add(-12.0, .0, .0))
            if (age == 78) {
                itemAnchor = item.position()
                itemVelocity = item.deltaMovement
                itemTicks = item.tickCount
                check(itemAnchor != itemStart && itemVelocity != Vec3.ZERO) { "Test item did not move before capture" }
            }
            observe { tick() }
            check(cues == expectedCues.filter { it.first <= age }) { "t$age: unexpected sound sequence $cues" }
            check(caster.health == startHealth && !Stasis.held(caster) && caster.id !in damage)
            if (age in 209..333) check(Stasis.held(arrow) && arrow.position() == arrowStart &&
                arrow.deltaMovement == Vec3.ZERO && arrow.tickCount == 0) { "t$age: arrow broke free" }
            if (age == 334) check(!Stasis.held(arrow) && arrow.deltaMovement == arrowVelocity)
            if (age == 337) check(arrow.z > arrowStart.z && arrow.tickCount > 0)
            val itemHeld = age in 78..333
            check(item.isAlive && Stasis.held(item) == itemHeld) { "t$age: unexpected item anchor" }
            if (itemHeld) {
                val path = checkNotNull(Stasis.path(item))
                check(path.gazeOwner == caster.id && !path.moving && path.from == itemAnchor)
                check(item.position() == itemAnchor && item.deltaMovement == Vec3.ZERO && item.tickCount == itemTicks)
            }
            if (age == 334) check(item.position() == itemAnchor && item.deltaMovement == itemVelocity) {
                "The spectator item did not regain its saved velocity"
            }
            if (age == 338) check(item.position() != itemAnchor && item.tickCount > itemTicks) {
                "The spectator item did not resume ticking"
            }
            for (mob in bystanders) {
                check(!Stasis.held(mob) && mob.health == 100f && mob.id !in damage) { "t$age: affected bystander $mob" }
            }

            for ((mob, initialHealth) in startingHealth) {
                val held = (mob === near || age >= 78) && age < 334
                check(Stasis.held(mob) == held) { "t$age: unexpected anchor for $mob" }
                if (age < 334) {
                    check(mob.position() == anchors.getValue(mob)) { "t$age: moved $mob from its starting point" }
                    if (held) {
                        val path = checkNotNull(Stasis.path(mob))
                        check(!path.moving && path.gazeOwner == caster.id && mob.deltaMovement == Vec3.ZERO)
                    }
                }
                val drain = (initialHealth * .99).toFloat()
                val expectedHit = when (age) {
                    254 -> listOf(drain)
                    334 -> listOf(2f * mob.maxHealth)
                    else -> emptyList()
                }
                val hits = damage[mob.id].orEmpty()
                check(hits.size == expectedHit.size && hits.zip(expectedHit).all { (actual, expected) ->
                    abs(actual - expected) < 1e-4f
                }) { "t$age: expected $expectedHit for $mob, got $hits" }
                val expectedHealth = when {
                    age < 254 -> initialHealth
                    age < 334 || mob === near -> initialHealth - drain
                    else -> 0f
                }
                check(abs(mob.health - expectedHealth) < 1e-4f) {
                    "t$age: expected $expectedHealth HP for $mob, got ${mob.health}"
                }
            }
            if (age >= 185) {
                check(!Stasis.held(late) && late.health == 100f && late.id !in damage) {
                    "t$age: a late arrival was caught or hurt"
                }
            }
            // GameTest does not order independent callbacks for the same tick.
            // Recast here, immediately after checking the final cooldown tick.
            if (age == 380) {
                cuePosition = secondCenter
                cues.clear()
                age = 0
                secondTarget = spawnCow(secondCenter)
                secondWitness = spawnCow(secondCenter.add(5.0, .0, .0))
                caster.snapTo(stance.add(.0, 32.0, .0), 0f, 8f)
                observe { check(use().consumesAction()) { "The new staff did not unlock at the end of cooldown" } }
                check(cues == expectedCues.take(1))
                check(Stasis.held(secondTarget) && !Stasis.held(secondWitness))
                // Two overlapping gazes must never remove each other's anchors.
                otherTarget = spawnCow(secondCenter.add(-4.0, .0, .0))
                other.snapTo(otherTarget.position().add(.0, .0, -5.0), 0f, 8f)
                other.setItemInHand(main, staff("abyssal_gaze"))
                check(other.mainHandItem.use(level, other, main).consumesAction() && Stasis.held(otherTarget))
            }
        }
        val interrupted = EntityTypes.ARROW.create(level, EntitySpawnReason.COMMAND)!!
        val cancelCastTick = castTick + 380
        for (elapsed in 1..81) helper.runAfterDelay((cancelCastTick + elapsed).toLong()) {
            age = elapsed
            if (age == 78) {
                interrupted.snapTo(secondCenter.add(.0, 4.0, .0))
                interrupted.deltaMovement = arrowVelocity
                check(level.addFreshEntity(interrupted))
            }
            tick()
            NeoForge.EVENT_BUS.post(PlayerTickEvent.Post(other))
            if (age == 78) {
                check(Stasis.held(secondTarget) && Stasis.held(secondWitness) && Stasis.held(otherTarget))
                check(Stasis.path(secondTarget)?.gazeOwner == caster.id && Stasis.path(secondWitness)?.gazeOwner == caster.id)
                check(Stasis.path(otherTarget)?.gazeOwner == other.id)
                check(Stasis.path(interrupted)?.gazeOwner == caster.id)
                NeoForge.EVENT_BUS.post(PlayerEvent.PlayerLoggedOutEvent(caster))
                check(!Stasis.held(interrupted) && interrupted.deltaMovement == arrowVelocity)
                interrupted.discard()
                check(!Stasis.held(secondTarget) && !Stasis.held(secondWitness)) { "Logout left a gaze anchor behind" }
                check(Stasis.held(otherTarget)) { "The first gaze released a different caster's target" }
                NeoForge.EVENT_BUS.post(PlayerEvent.PlayerLoggedOutEvent(other))
                check(!Stasis.held(otherTarget))
                check(secondTarget.position() == secondCenter && secondWitness.position() == secondCenter.add(5.0, .0, .0))
            }
            if (age == 81) {
                check(!Stasis.held(secondTarget) && !Stasis.held(secondWitness))
                check(secondTarget.health == 100f && secondWitness.health == 100f)
                (startingHealth.keys + bystanders + listOf(late, secondTarget, secondWitness, otherTarget, item, arrow)).forEach { it.discard() }
                other.cooldowns.removeCooldown(other.cooldowns.getCooldownGroup(other.mainHandItem))
                other.setItemInHand(main, ItemStack.EMPTY)
                caster.cooldowns.removeCooldown(caster.cooldowns.getCooldownGroup(abyss))
                caster.setItemInHand(main, ItemStack.EMPTY)
                caster.setItemInHand(off, ItemStack.EMPTY)
                helper.succeed()
            }
        }
    }
}
