package work.nekow.axiombreaker

import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.gametest.framework.FunctionGameTestInstance
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.gametest.framework.TestData
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase
import net.minecraft.world.entity.monster.cubemob.AbstractCubeMob
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.common.util.FakePlayerFactory
import net.neoforged.neoforge.event.PlayLevelSoundEvent
import net.neoforged.neoforge.event.RegisterGameTestsEvent
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent
import net.neoforged.neoforge.event.entity.living.MobSplitEvent
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import net.neoforged.neoforge.event.tick.PlayerTickEvent
import work.nekow.axiombreaker.mixin.WitherBar
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.floor

@EventBusSubscriber(modid = "axiombreaker")
object SpellCheck {
    private class SunShadow : SpellMesh {
        val centers = mutableListOf<Vec3>()
        val spans = mutableListOf<Double>()

        override fun panel(first: Vec3, second: Vec3, third: Vec3, fourth: Vec3, tint: Int, end: Int) {
            centers.add(first.add(second).add(third).add(fourth).scale(.25))
            spans.add(first.distanceToSqr(third))
            spans.add(second.distanceToSqr(fourth))
        }

        fun bank(side: Int): Vec3 {
            val half = centers.size / 2
            val start = if (side > 0) 0 else half
            return centers.subList(start, start + half).reduce(Vec3::add).scale(1.0 / half)
        }
    }

    private fun checkSkyCut() {
        fun motion(offset: Double) = EclipseMotion(SpellTiming.CUT + offset)
        val sweep = (-23..7).map { motion(it * .25).skyFront }
        check(sweep.first() > SolarEclipse.RADIUS && sweep.last() < -SolarEclipse.RADIUS)
        check(sweep.zipWithNext().all { (a, b) -> a > b })
        check(motion(-2.0).skyFront == .0 && motion(-.5).separation == .0)

        // Sample the actual shadow mesh. Both banks must keep moving while
        // fading, and neither diagonal of any fragment may contract.
        fun shadow(age: Double) = SunShadow().also { SolarEclipse(age).shadow(it) }
        val intact = shadow(SpellTiming.CUT - 1.0)
        check(intact.spans.isNotEmpty())
        var last = intact
        var opacity = 1.0
        for (step in 0 until 2 * (SpellTiming.FOLD - SpellTiming.CUT)) {
            val age = SpellTiming.CUT + step * .5
            val current = shadow(age)
            check(current.spans.size == intact.spans.size)
            check(current.spans.indices.all { abs(current.spans[it] - intact.spans[it]) < 1e-6 })
            for (side in -1..1 step 2) {
                val shift = current.bank(side).subtract(last.bank(side))
                check(shift.x * side > .0 && shift.y * side > .0) { "Eclipse reversed at $age" }
            }
            val alpha = SolarEclipse(age).opacity
            check(alpha > .0 && alpha <= opacity)
            if (age > SpellTiming.CUT + 5) check(alpha < opacity)
            opacity = alpha
            last = current
        }
        check(opacity < .01 && Rite.DECREE.eclipse(SpellTiming.FOLD.toDouble()) == null)
    }

    private fun checkWingFold() {
        fun motion(offset: Double) = EclipseMotion(SpellTiming.FOLD + offset)
        val closing = motion(-9.0)
        val wrapped = motion(-2.0)
        val impact = motion(.0)
        val swallowed = motion(6.0)
        check(closing.voidRadius == .0 && wrapped.rimLight < .05 && impact.rimLight > .5)
        val crests = mutableListOf<Vec3>()
        for (side in -1..1 step 2) {
            fun turn(wing: Int) = WingFold(closing, wing, side, .5).turn
            check(turn(2) > turn(0) && turn(0) > turn(1) && turn(1) > .0)
            for (wing in 0..2) {
                // All six sectors cover the body before the rim lights up.
                // The ends then sink first, leaving the ridges in the wake.
                for (i in 0..8) {
                    val u = i / 8.0
                    val shell = WingFold(wrapped, wing, side, u)
                    check(shell.turn == 1.0 && shell.at(.0).z > .0 && shell.at(1.0).z < .0)
                    val spent = WingFold(swallowed, wing, side, u)
                    for (j in 0..12) {
                        val v = j / 12.0
                        check(shell.at(v).length() > wrapped.voidRadius)
                        check(spent.at(v).length() < swallowed.voidRadius)
                    }
                }
                val feather = WingFold(impact, wing, side, .5)
                val crest = feather.at(.5)
                check(feather.at(1.0).length() < impact.voidRadius && crest.length() > impact.voidRadius)
                val direction = crest.normalize()
                check(abs(direction.z) < 1e-6 && crests.all { it.dot(direction) <= .500001 })
                crests.add(direction)
            }
        }
    }

    @JvmStatic @SubscribeEvent
    fun register(event: RegisterGameTestsEvent) {
        val name = Identifier.fromNamespaceAndPath("axiombreaker", "edict")
        val environment = event.registerEnvironment(name)
        val timeout = Integer.getInteger("axiombreaker.spellCheck.timeout", 820)
        val data = TestData(environment, Identifier.withDefaultNamespace("empty"), timeout, 0, true)
        event.registerTest(name, object : FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, name), data) {
            override fun run(helper: GameTestHelper) {
                checkSkyCut()
                checkWingFold()
                val first = EclipseMotion(SpellTiming.CUT.toDouble())
                val second = EclipseMotion(SpellTiming.FOLD.toDouble())
                val last = EclipseMotion(SpellTiming.CLOSE.toDouble())
                check(first.cutHit == 1.0 && first.sun == 1.0 && first.foldHit == .0)
                check(second.foldHit == 1.0 && second.clasp == 1.0 && second.cutHit == .0)
                check(second.sun == .0 && second.voidRadius > 6.0 && second.consume == .0)
                check(last.flash == 1.0 && last.scar == 1.0 && last.foldHit == .0)
                val ready = EclipseMotion(SpellTiming.CUT - 4.0)
                check(ready.sweep == .0 && ready.cutFront > .0 && first.cutFront < .0 && first.cutTail > .0)
                check(EclipseMotion(SpellTiming.FOLD - 5.0).clasp == .0)
                fun star(offset: Double) = EclipseMotion(SpellTiming.CLOSE + offset)
                check(star(-13.0).consume == 1.0 && star(-13.0).compression == .0)
                for (step in -52 until -20) {
                    val now = star(step / 4.0)
                    val next = star((step + 1) / 4.0)
                    check(next.compression > now.compression && next.voidRadius < now.voidRadius)
                }
                for (step in -20..-11) {
                    val quiet = star(step / 4.0)
                    check(quiet.still == 1.0 && quiet.voidRadius == .0 && quiet.compression == 1.0)
                    check(quiet.descent == .0 && quiet.blaze == .0 && quiet.scar == .0)
                }
                check(star(-1.0).descent == 1.0 && star(-1.0).groundStrike < 1.0)
                check(last.groundStrike == 1.0 && SpellTiming.waveRadius(.0) == 1.5)
                for (step in -24..0) {
                    val m = star(step / 4.0)
                    check(m.groundStrike == .0 || m.descent == 1.0)
                    check((m.groundStrike == 1.0) == (m.close == .0))
                }
                check(star(9.0).blaze == .0 && star(9.0).scar > .0 && star(16.0).scar == .0)
                for (eye in listOf(Vec3(.0, -11.0, -30.0), Vec3(25.0, 2.0, -1.0), Vec3(.0, 9.0, .0))) {
                    val rim = UmbraRim(eye, second.voidRadius)
                    for (step in 0..32) {
                        val p = rim.at(step * Math.PI / 16)
                        check(abs(p.length() - second.voidRadius) < 1e-6)
                        check(abs(p.dot(eye.subtract(p))) < 1e-6) { "Detached rim at $eye" }
                    }
                }
                for (offset in listOf(-1.0, -.5, .0, .5, 1.0)) {
                    val slash = EclipseMotion(SpellTiming.CUT + offset)
                    val fold = EclipseMotion(SpellTiming.FOLD + offset)
                    check(slash.cutHit > .94 && slash.sweep > .94)
                    check(fold.foldHit > .94 && fold.clasp > .94)
                    check(EclipseMotion(SpellTiming.CLOSE + offset).flash > .94)
                }
                val caster = FakePlayerFactory.getMinecraft(helper.level)
                val hand = InteractionHand.MAIN_HAND
                fun staff(name: String) = ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.fromNamespaceAndPath("axiombreaker", name)))
                val stack = staff("hoarfrost")
                val pixel = staff("hoarfrost_pixel")
                check(!pixel.isEmpty && !stack.isEmpty && stack.item !== pixel.item)
                check(caster.cooldowns.getCooldownGroup(stack) == caster.cooldowns.getCooldownGroup(pixel))
                caster.setItemInHand(hand, stack)
                caster.setItemInHand(InteractionHand.OFF_HAND, pixel)

                // The runner encloses the template in barriers. The chunk-aligned
                // stage can overlap that shell at any X/Z, so build above it.
                val floorY = helper.relativeBounds.maxY.toInt() + 1
                val template = helper.absoluteVec(Vec3(.5, floorY + 1.0, .5))
                val offsetX = 7 - (floor(template.x).toInt() and 15)
                val offsetZ = 4 - (floor(template.z).toInt() and 15)
                val origin = template.add(offsetX.toDouble(), 0.0, offsetZ.toDouble())
                for (x in -7..8) for (z in -4..11) helper.setBlock(x + offsetX, floorY, z + offsetZ, Blocks.STONE)

                fun spawnCow(position: Vec3) =
                    helper.spawnWithNoFreeWill(EntityTypes.COW, helper.relativeVec(position)).apply {
                        snapTo(position)
                        setNoAi(true)
                        setNoGravity(true)
                        getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 600.0
                        health = 600f
                    }

                val center = origin.add(0.0, 0.0, 4.0)
                // A shelf on one side lifts the performance above the usual hit
                // volume. Unrelated entities at the same altitude must be spared.
                helper.setBlock(offsetX - 4, floorY + 5, offsetZ + 4, Blocks.STONE)
                helper.setBlock(offsetX + 2, floorY + 1, offsetZ + 4, Blocks.STONE_SLAB)
                val aim = Vec3(0.0, 0.0, 1.0)
                val ground = GroundProfile(helper.level, Manifestation(center, aim))
                val inside = ground.peak(1.49)
                val outside = ground.peak(1.51)
                check(inside == 0.0 && outside == .5) {
                    "Ground profile must use the actual slab edge and half-block height at $center, got $inside and $outside"
                }
                val scene = Manifestation.aboveGround(center, aim, ground)
                check(scene.rise >= 5.0 && scene.feetY > 14.0) { "Missing terrain lift: $scene" }
                val seal = SealFloor(ground, scene.rise)
                check(seal.heightAt(-4.0, .0) == .0 && seal.heightAt(2.0, .0) == .5) {
                    "A high shelf must not bend the floor, but the half slab must remain"
                }
                val stones = Monoliths(ground)
                for (step in SpellTiming.CUT * 4..SpellTiming.CLOSE * 4) {
                    val age = step / 4.0
                    check(stones.minimumGroundClearance(age) >= .059) { "Stone clipped terrain at $age" }
                }
                checkSpikeFloor()
                val edgePosition = center.add(7.0, 0.0, -6.0)
                val destination = center.add(0.0, scene.feetY, 0.0)
                val stoppedItem = ItemEntity(helper.level, center.x - 2, center.y + 2, center.z, ItemStack(Items.DIAMOND))
                val itemStart = stoppedItem.position()
                val itemMotion = Vec3(.035, .0, .0)
                val arrow = EntityTypes.ARROW.create(helper.level, EntitySpawnReason.COMMAND)!!
                val arrowStart = center.add(1.0, 3.0, -2.0)
                arrow.snapTo(arrowStart)
                val arrowMotion = Vec3(.0, .0, .15)
                val primary = spawnCow(center)
                val edge = spawnCow(center.add(7.0, 0.0, 1.5)).apply {
                    getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 200.0
                    health = 200f
                }
                val high = spawnCow(center.add(0.0, 16.0, 0.0))
                val farther = spawnCow(center.add(0.0, 0.0, 3.0))
                val targets = listOf(primary, edge)
                val initialTicks = mutableMapOf<Int, Int>()
                val transferredAt = mutableMapOf<Int, Int>()
                val transit = mutableMapOf<Int, MutableSet<Vec3>>()
                lateinit var late: LivingEntity
                lateinit var lastArrival: LivingEntity
                val casterHealth = caster.health
                val waveTicks = mutableMapOf<Int, Int>()
                val expectedCues = listOf(0 to "edict", 14 to "horizon", 54 to "gaze", 106 to "sentence", 148 to "silence")
                var age = 0
                val cues = mutableListOf<Pair<Int, String>>()
                val damage = mutableMapOf<Int, MutableList<Float>>()
                val hear = Consumer<PlayLevelSoundEvent.AtPosition> { event ->
                    val id = event.sound?.value()?.location() ?: return@Consumer
                    if (id.namespace == "axiombreaker") cues.add(age to id.path)
                }
                val hit = Consumer<LivingIncomingDamageEvent> { event ->
                    if (event.entity in targets || event.entity === high || event.entity === caster ||
                        (age >= 147 && event.entity === late)) {
                        check(event.source.`is`(DamageTypes.INDIRECT_MAGIC) && event.source.entity === caster) {
                            "t$age: unexpected damage source ${event.source}"
                        }
                        damage.getOrPut(event.entity.id) { mutableListOf() }.add(event.originalAmount)
                        // Keep one survivor to exercise descent and damage cancellation.
                        if (event.entity === primary && age == 148) event.isCanceled = true
                    }
                }

                fun observe(action: () -> Unit) {
                    damage.clear()
                    NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtPosition::class.java, hear)
                    NeoForge.EVENT_BUS.addListener(LivingIncomingDamageEvent::class.java, hit)
                    try {
                        action()
                    } finally {
                        NeoForge.EVENT_BUS.unregister(hit)
                        NeoForge.EVENT_BUS.unregister(hear)
                    }
                }

                fun use(which: InteractionHand = hand) = caster.getItemInHand(which).use(helper.level, caster, which)
                fun interact(which: InteractionHand): InteractionResult {
                    val event = PlayerInteractEvent.EntityInteract(caster, which, primary, primary.position())
                    NeoForge.EVENT_BUS.post(event)
                    check(event.isCanceled) { "Staff did not intercept interaction with a living entity" }
                    return event.cancellationResult
                }
                fun tick() { NeoForge.EVENT_BUS.post(PlayerTickEvent.Post(caster)) }

                caster.snapTo(origin, 0f, -90f)
                observe { check(use() == InteractionResult.PASS) { "Sky use must return PASS" } }
                observe { check(use(InteractionHand.OFF_HAND) == InteractionResult.PASS) }
                check(cues.isEmpty() && !caster.cooldowns.isOnCooldown(stack)) { "Sky use started a cast" }

                val castTick = 3
                helper.runAfterDelay(castTick.toLong()) {
                    check((targets + high + farther).all { it.tickCount > 0 }) { "Cows must be in a ticking chunk" }
                    caster.snapTo(origin, 0f, 8f)
                    stoppedItem.deltaMovement = itemMotion
                    arrow.deltaMovement = arrowMotion
                    helper.level.addFreshEntity(stoppedItem)
                    helper.level.addFreshEntity(arrow)
                    for (entity in targets + stoppedItem + arrow) initialTicks[entity.id] = entity.tickCount
                    observe {
                        check(interact(hand).consumesAction()) { "Right-clicking a cow must cast" }
                        check(!use().consumesAction()) { "A second use during cooldown must fail" }
                        check(interact(InteractionHand.OFF_HAND) == InteractionResult.FAIL) { "Swapping staffs bypassed cooldown" }
                    }
                    check(cues == expectedCues.take(1) && damage.isEmpty()) { "Unexpected cast start: $cues, $damage" }
                    check(caster.cooldowns.isOnCooldown(stack)) { "Cast did not start cooldown" }
                    check(targets.all { it.health == it.maxHealth && Stasis.held(it) })
                    check(Stasis.held(stoppedItem) && Stasis.held(arrow) && !Stasis.held(caster))
                    farther.discard()
                    caster.snapTo(origin, 180f, 0f)
                }

                for (elapsed in 1..192) helper.runAfterDelay((castTick + elapsed).toLong()) {
                    age = elapsed
                    caster.cooldowns.tick()
                    check(caster.cooldowns.isOnCooldown(stack) == (age < 192)) { "t$age: expected a 192-tick cooldown" }
                    check(caster.cooldowns.isOnCooldown(pixel) == (age < 192)) { "t$age: pixel cooldown diverged" }
                    if (age == 84) lastArrival = spawnCow(edgePosition)
                    if (age == 117) edge.getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 180.0
                    if (age == 147) late = spawnCow(edgePosition)
                    if (age == 106 || age == 124) primary.deltaMovement = Vec3(.0, -.3, .5)
                    observe {
                        if (age == 1) {
                            check(abs(caster.cooldowns.getCooldownPercent(stack, 0f) - 191f / 192f) < 1e-6f) {
                                "Initial cooldown must be 192 ticks"
                            }
                            val cooldownGroup = caster.cooldowns.getCooldownGroup(stack)
                            caster.cooldowns.removeCooldown(cooldownGroup)
                            caster.snapTo(origin, 0f, 8f)
                            check(!use().consumesAction()) { "Active spell allowed reentry without a cooldown" }
                            check(!use(InteractionHand.OFF_HAND).consumesAction()) { "Pixel staff overlapped a live cast" }
                            caster.cooldowns.addCooldown(stack, 191)
                            caster.snapTo(origin, 180f, 0f)
                        }
                        tick()
                    }
                    check(cues == expectedCues.filter { it.first <= age }) { "t$age: unexpected sound sequence $cues" }
                    check(caster.health == casterHealth && caster.id !in damage) { "t$age: caster took damage" }
                    check(high.health == 600f && high.id !in damage && !Stasis.held(high)) {
                        "t$age: spell reached a cow 16 blocks above the landing point"
                    }
                    if (age < 148) {
                        for (entity in targets + stoppedItem + arrow) {
                            check(Stasis.held(entity) && entity.tickCount == initialTicks[entity.id]) {
                                "t$age: ticking while frozen: $entity, ${entity.tickCount} vs ${initialTicks[entity.id]}"
                            }
                        }
                        check(stoppedItem.position() == itemStart && arrow.position() == arrowStart)
                        for (cow in targets) {
                            val before = if (cow === primary) center else center.add(7.0, 0.0, 1.5)
                            val arrived = cow.position().distanceToSqr(destination) < 1e-8
                            if (arrived) transferredAt.putIfAbsent(cow.id, age)
                            val path = checkNotNull(Stasis.path(cow))
                            if (path.moving) {
                                check(path.from == before && path.to == destination && cow.id !in transferredAt) { "t$age: unexpected lift $path, arrived=$arrived" }
                                val t = (helper.level.gameTime - path.launch).toDouble()
                                check(cow.position() == path.at(t)) {
                                    "t$age: target escaped lift at $t: ${cow.position()}"
                                }
                                if (t in 1.0..6.0) check(cow.x == before.x && cow.z == before.z && cow.y > before.y)
                                check(cow.y <= destination.y)
                                if (cow.position() != before && !arrived)
                                    transit.getOrPut(cow.id) { mutableSetOf() }.add(cow.position())
                            } else check(arrived || (cow.id !in transferredAt && cow.position() == before)) { "t$age: unexpected resting position ${cow.position()}" }

                            check(cow.deltaMovement == Vec3.ZERO) { "t$age: unexpected captive velocity ${cow.deltaMovement} at ${cow.position()}" }
                        }
                    }
                    if (age == 90) check(Stasis.path(lastArrival)?.duration == 12 && lastArrival.y > edgePosition.y)
                    if (age == 96) {
                        check(lastArrival.position() == destination)
                        lastArrival.discard()
                    }
                    if (age == 100) {
                        check(targets.all { (transit[it.id]?.size ?: 0) >= 22 }) { "Missing continuous lift $transit" }
                        check(transferredAt[primary.id] == SpellTiming.FIRST_TRANSFER &&
                            transferredAt.getValue(edge.id) in (SpellTiming.FIRST_TRANSFER + 1)..SpellTiming.LAST_TRANSFER) {
                            "Bad transport order $transferredAt"
                        }
                    }
                    if (age == 148) {
                        check((targets + stoppedItem + arrow).none(Stasis::held))
                        check(stoppedItem.deltaMovement == itemMotion && arrow.deltaMovement == arrowMotion)
                    }
                    if (age == 152) {
                        check(stoppedItem.position() != itemStart && arrow.position() != arrowStart)
                        stoppedItem.discard()
                        arrow.discard()
                    }
                    if (age == 164) check(primary.deltaMovement.y < -.1) { "A surviving mob must be lowered" }

                    for (cow in targets) {
                        val amounts = damage[cow.id].orEmpty()
                        val protected = cow === primary
                        val expected = when {
                            age == 106 -> listOf(if (protected) 180f else 60f)
                            age == 124 -> listOf(if (protected) 360f else 108f)
                            age in 148..168 && amounts.isNotEmpty() -> {
                                check(waveTicks.put(cow.id, age) == null) { "t$age: repeated wave hit on cow ${cow.id}" }
                                listOf(if (protected) 1200f else 360f)
                            }
                            else -> emptyList()
                        }
                        check(amounts == expected) { "t$age: cow ${cow.id} expected hits $expected, got $amounts" }
                        val expectedHealth = when {
                            age < 106 -> if (protected) 600f else 200f
                            age < 124 -> if (protected) 420f else 140f
                            protected -> 60f
                            age < 148 -> 32f
                            else -> 0f
                        }
                        check(abs(cow.health - expectedHealth) < .001f) {
                            "t$age: cow ${cow.id} expected $expectedHealth HP, got ${cow.health}"
                        }
                    }
                    if (age == 148) {
                        check(targets.all { waveTicks[it.id] == age }) { "All captives must be struck on closure" }
                        check(late.health == 600f) { "Outer wave reached late arrival too early" }
                    }
                    if (age >= 148 && late.id in damage) {
                        check(damage[late.id] == listOf(1200f) && waveTicks.put(late.id, age) == null)
                    }
                    if (age == 168) check(!late.isAlive && late.id in waveTicks) { "Late arrival should take one wave hit" }
                }

                val blockCastTick = castTick + 193
                helper.runAfterDelay(blockCastTick.toLong()) {
                    (targets + high + late).forEach { it.discard() }
                    helper.setBlock(offsetX, floorY + 1, offsetZ + 4, Blocks.STONE)
                    helper.setBlock(offsetX, floorY + 2, offsetZ + 4, Blocks.STONE)
                    caster.snapTo(origin, 0f, 0f)
                    age = 0
                    cues.clear()
                    observe {
                        check(use(InteractionHand.OFF_HAND).consumesAction()) { "Pixel use on a solid block must cast" }
                        check(caster.cooldowns.isOnCooldown(stack) && caster.cooldowns.isOnCooldown(pixel))
                        check(!use().consumesAction()) { "Original staff bypassed pixel cooldown" }
                    }
                    check(cues == expectedCues.take(1)) { "Unexpected solid block cast start: $cues" }
                }
                for (elapsed in 1..169) helper.runAfterDelay((blockCastTick + elapsed).toLong()) {
                    age = elapsed
                    caster.cooldowns.tick()
                    tick()
                    if (age == 169) {
                        caster.cooldowns.removeCooldown(caster.cooldowns.getCooldownGroup(stack))
                        caster.setItemInHand(hand, ItemStack.EMPTY)
                        caster.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY)
                    }
                }
                // A cast interrupted during or after a lift must not leave frozen entities
                // or a survivor stranded at the elevated focus.
                val abortTick = blockCastTick + 172
                lateinit var interrupted: Verdict
                lateinit var rescued: LivingEntity
                lateinit var inTransit: LivingEntity
                helper.runAfterDelay(abortTick.toLong()) {
                    rescued = spawnCow(edgePosition)
                    inTransit = spawnCow(edgePosition.add(-2.0, 0.0, .0))
                    interrupted = Verdict(caster, edgePosition, rescued)
                    check(Stasis.held(rescued))
                }
                val interruptedAt = SpellTiming.FIRST_TRANSFER + 4
                for (elapsed in 1..interruptedAt) helper.runAfterDelay((abortTick + elapsed).toLong()) {
                    check(interrupted.advance())
                    if (elapsed == interruptedAt) {
                        check(rescued.y > edgePosition.y + 10)
                        check(Stasis.path(inTransit)?.moving == true && inTransit.y > edgePosition.y) { "Missing interrupted lift at ${helper.level.gameTime} ${Stasis.path(inTransit)} at ${inTransit.position()}" }
                        interrupted.cancel()
                        check(!Stasis.held(inTransit) && inTransit.position() == edgePosition.add(-2.0, .0, .0))
                        inTransit.discard()
                        check(!Stasis.held(rescued) && rescued.position() == edgePosition)
                        rescued.discard()
                    }
                }

                // The real item, multipart hit boxes and the vanilla 20-tick split delay.
                val bossTick = abortTick + interruptedAt + 2
                val level = helper.level
                val dragon = EntityTypes.ENDER_DRAGON.create(level, EntitySpawnReason.COMMAND)!!
                val wither = EntityTypes.WITHER.create(level, EntitySpawnReason.COMMAND)!!
                val slime = EntityTypes.SLIME.create(level, EntitySpawnReason.COMMAND)!!
                val magma = EntityTypes.MAGMA_CUBE.create(level, EntitySpawnReason.COMMAND)!!
                val headOffset = Vec3(.0, 1.5, -2.0)
                val births = mutableMapOf<AbstractCubeMob, Pair<Long, Vec3>>()
                val executed = mutableSetOf<AbstractCubeMob>()
                val parents = mutableSetOf<AbstractCubeMob>()
                val split = Consumer<MobSplitEvent> { event ->
                    val parent = event.parent as? AbstractCubeMob ?: return@Consumer
                    if (parent !== slime && parent !== magma && parent !in births) return@Consumer
                    parents.add(parent)
                    check(event.children.size >= 2)
                    for (child in event.children.filterIsInstance<AbstractCubeMob>()) {
                        births[child] = level.gameTime to child.position()
                    }
                }
                val execution = Consumer<LivingIncomingDamageEvent> { event ->
                    val child = event.entity as? AbstractCubeMob ?: return@Consumer
                    val birth = births[child] ?: return@Consumer
                    check(level.getEntity(child.id) === child && !Stasis.held(child))
                    check(birth == (level.gameTime to child.position())) { "Delayed or displaced child $child from $birth" }
                    check(event.source.entity === caster && event.originalAmount == 2f * child.maxHealth)
                    check(executed.add(child)) { "Duplicate hit on $child" }
                }
                helper.runAfterDelay(bossTick.toLong()) {
                    NeoForge.EVENT_BUS.addListener(MobSplitEvent::class.java, split)
                    NeoForge.EVENT_BUS.addListener(LivingIncomingDamageEvent::class.java, execution)
                    helper.setBlock(offsetX, floorY + 1, offsetZ + 4, Blocks.AIR)
                    helper.setBlock(offsetX, floorY + 2, offsetZ + 4, Blocks.AIR)
                    dragon.snapTo(center)
                    dragon.phaseManager.setPhase(EnderDragonPhase.HOLDING_PATTERN)
                    dragon.head.snapTo(center.add(headOffset))
                    wither.snapTo(center.add(5.0, .0, .0))
                    slime.setSize(4, true)
                    slime.snapTo(center.add(-5.0, .0, .0))
                    // A third generation is born after the next cast has already started.
                    magma.setSize(8, true)
                    magma.snapTo(center.add(11.0, .0, .0))
                    for (mob in listOf(dragon, wither, slime, magma)) check(level.addFreshEntity(mob))
                    caster.setItemInHand(hand, stack)
                    caster.snapTo(origin, 0f, .0f)
                    check(Targeting.find(caster) === dragon) { "Could not select dragon head" }
                    check(use().consumesAction())
                    check(Stasis.held(dragon) && dragon.subEntities.none(Stasis::held))
                    check(Stasis.held(wither) && Stasis.held(slime) && Stasis.held(magma)) { "Failed to hold all bosses and cubes" }
                }
                for (t in 1..365) helper.runAfterDelay((bossTick + t).toLong()) {
                    caster.cooldowns.tick()
                    tick()
                    if (t in 20..105) {
                        check(dragon.head.position().distanceToSqr(dragon.position().add(headOffset)) < 1e-7)
                        if (t >= SpellTiming.FIRST_TRANSFER) check(dragon.position() == destination)
                    }
                    if (t == 106 || t == 124 || t == 148) {
                        val bar = (wither as WitherBar).getAxiomBreakerBar().progress
                        check(abs(bar - wither.health / wither.maxHealth) < 1e-6f && bar < 1f) { "Frozen bar $bar vs ${wither.health}" }
                        val expected = when (t) { 106 -> .7f; 124 -> .1f; else -> 0f }
                        for (mob in listOf(dragon, wither, slime)) {
                            check(abs(mob.health / mob.maxHealth - expected) < 1e-5f) { "t$t $mob HP=${mob.health}" }
                        }
                    }
                    if (t == 192) {
                        // Death and split bookkeeping must not extend the cooldown.
                        helper.setBlock(offsetX, floorY + 48, offsetZ, Blocks.STONE)
                        caster.snapTo(origin.add(.0, 52.0, .0), 0f, 90f)
                        check(use().consumesAction()) { "Split handling extended the cooldown" }
                    }
                    if (t == 212) {
                        NeoForge.EVENT_BUS.unregister(execution)
                        NeoForge.EVENT_BUS.unregister(split)
                        check(slime in parents && magma in parents) { "Missing parent split (slime=${slime in parents}, magma=${magma in parents}, hp=${magma.health} at ${magma.position()})" }
                        val unsplit = births.keys.filter { it.size > 1 && it !in parents }
                        check(unsplit.isEmpty()) { "Missing follow-up splits for ${unsplit.take(4)}" }
                        check(births.keys.count { it.size == 1 && it.type == EntityTypes.SLIME } >= 4) { "Missing small slimes" }
                        check(births.keys.count { it.size == 1 && it.type == EntityTypes.MAGMA_CUBE } >= 8) { "Missing small cubes: ${births.keys.groupingBy { it.type to it.size }.eachCount()}" }
                        check(executed == births.keys && executed.all { !it.isAlive && !Stasis.held(it) }) {
                            "Hit ${executed.size}/${births.size}, survivors=${births.keys.filter { it.isAlive }.take(3)}"
                        }
                        for ((child, birth) in births) {
                            check(child.position().subtract(birth.second).horizontalDistanceSqr() < 1e-6) {
                                "Split child moved from ${birth.second} to ${child.position()}"
                            }
                        }
                        check(!Stasis.held(dragon) && dragon.dragonDeathTime > 0)
                        caster.setItemInHand(hand, ItemStack.EMPTY)
                    }
                    if (t == 365) {
                        check(dragon.isRemoved && dragon.dragonDeathTime >= 200) { "Dragon death stalled at ${dragon.dragonDeathTime}" }
                        val magic = level.damageSources().indirectMagic(caster, caster)
                        fun lethal(mob: LivingEntity) = mob.edictHit { mob.hurtServer(level, magic, 2 * mob.maxHealth) }
                        val victim = spawnCow(center)
                        check(lethal(victim) && !lethal(victim)) { "Report a death only once" }
                        val saved = spawnCow(center)
                        saved.setItemInHand(InteractionHand.OFF_HAND, ItemStack(Items.TOTEM_OF_UNDYING))
                        check(!lethal(saved) && saved.isAlive) { "A totem must prevent erasure" }
                        val spared = spawnCow(center)
                        val veto = Consumer<LivingDeathEvent> { if (it.entity === spared) it.isCanceled = true }
                        NeoForge.EVENT_BUS.addListener(LivingDeathEvent::class.java, veto)
                        try {
                            check(!lethal(spared) && spared.health <= 0f) { "Cancelled death counted as a kill" }
                        } finally {
                            NeoForge.EVENT_BUS.unregister(veto)
                            listOf(victim, saved, spared).forEach { it.discard() }
                        }
                        helper.succeed()
                    }
                }
            }
        })
    }

    private fun checkSpikeFloor() {
        // A broad flat-topped tower would survive a local median filter. A high
        // flight of stairs on the other side must still be represented in the seal.
        val terrain = object : GroundSurface {
            override fun peak(radius: Double) = 25.0
            override fun floorAt(local: Vec3, radius: Double, bottom: Double, feather: Double) = when {
                local.x in 5.0..15.0 && abs(local.z) <= 5.0 -> 25.0
                local.x < -4.0 -> minOf(12.0, -4.0 - local.x)
                else -> .0
            }
        }
        val seal = SealFloor(terrain, 25.0)
        for (i in 0..72) check(seal.heightAt(i * .25, .0) == .0) { "Spike distorted the seal" }
        check(seal.heightAt(-16.0, .0) == 12.0)
    }
}
