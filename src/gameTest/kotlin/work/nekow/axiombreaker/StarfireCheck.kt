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
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.EntityTypes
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
import net.neoforged.neoforge.event.tick.PlayerTickEvent
import work.nekow.axiombreaker.starfire.StormLight
import java.util.UUID
import java.util.function.Consumer
import kotlin.math.floor

@EventBusSubscriber(modid = "axiombreaker")
object StarfireCheck {
    private val id = Identifier.fromNamespaceAndPath("axiombreaker", "starfire_maelstrom")

    @JvmStatic @SubscribeEvent
    fun register(event: RegisterGameTestsEvent) {
        val environment = event.registerEnvironment(id)
        val data = TestData(environment, Identifier.withDefaultNamespace("empty"), 440, 0, true)
        event.registerTest(id, object : FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, id), data) {
            override fun run(helper: GameTestHelper) {
                val cast = Manifestation(Vec3.ZERO, Vec3(.0, .0, 1.0), rite = Rite.STARFIRE,
                    startedAt = 4_294_967_297L, casterId = 751)
                val buffer = FriendlyByteBuf(Unpooled.buffer())
                try {
                    for (packet in listOf(cast, cast.copy(dismissed = true))) {
                        Manifestation.codec.encode(buffer, packet)
                        check(Manifestation.codec.decode(buffer) == packet && !buffer.isReadable)
                    }
                } finally {
                    buffer.release()
                }
                check(StormLight(269.0).intake == 1.0 && StormLight(272.0).black == 1.0)
                check(StormLight(275.0).flash == 1.0 && StormLight(295.0).vacuum == 1.0)
                check(StormLight(329.0).echo == 1.0 && StormLight(387.0).eclipse == .0)
                checkCast(helper)
            }
        })
    }

    private fun checkCast(helper: GameTestHelper) {
        val level = helper.level
        val bus = NeoForge.EVENT_BUS
        val player = FakePlayerFactory.get(level, GameProfile(UUID.randomUUID(), "[AxiomFire]"))
        val hand = InteractionHand.OFF_HAND
        val staff = ItemStack(BuiltInRegistries.ITEM.getValue(id))
        val group = player.cooldowns.getCooldownGroup(staff)
        check(!staff.isEmpty && group == Identifier.fromNamespaceAndPath("axiombreaker", "hoarfrost"))
        player.setItemInHand(hand, staff)
        val anchor = helper.absoluteVec(Vec3(.5, 219.0, .5))
        val center = Vec3(floor(anchor.x / 16) * 16 + 8.5, anchor.y, floor(anchor.z / 16) * 16 + 8.5)
        player.snapTo(center.add(.0, .0, -5.0), 0f, 8f)
        fun cow(at: Vec3) = helper.spawnWithNoFreeWill(EntityTypes.COW, helper.relativeVec(at)).apply {
            snapTo(at)
            setNoAi(true)
            setNoGravity(true)
            getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 100.0
            health = 100f
        }
        val target = cow(center)
        val edge = cow(center.add(6.0, .0, .0))
        val immune = cow(center.add(-5.0, .0, .0)).apply { setPermanentlyInvulnerable(true) }
        val high = cow(center.add(.0, 15.0, .0))
        val bodies = listOf(target, edge, immune, high)
        val sounds = mutableListOf<Pair<Int, String>>()
        val hits = mutableListOf<Pair<Int, Float>>()
        val outer = mutableListOf<Pair<Int, Float>>()
        val expected = listOf(0 to "starfire_uplift", 110 to "starfire_tempest", 204 to "starfire_collapse",
            274 to "starfire_nova", 328 to "starfire_echo")
        val collisions = listOf(144 to 12f, 172 to 12f, 196 to 12f)
        var age = 0
        val hear = Consumer<PlayLevelSoundEvent.AtPosition> { e ->
            val key = e.sound?.value()?.location() ?: return@Consumer
            if (key.namespace == "axiombreaker" && e.position.distanceToSqr(center) < 110)
                sounds.add(age to key.path)
        }
        val hit = Consumer<LivingIncomingDamageEvent> { e ->
            if (e.entity !in bodies && e.entity !== player) return@Consumer
            check(e.source.entity === player && e.source.`is`(DamageTypes.INDIRECT_MAGIC))
            when (e.entity) {
                target -> hits.add(age to e.originalAmount)
                edge -> outer.add(age to e.originalAmount)
                else -> error("Wind struck a protected or out-of-range target")
            }
        }
        fun cleanup() {
            bus.post(PlayerEvent.PlayerLoggedOutEvent(player))
            player.cooldowns.removeCooldown(group)
            player.setItemInHand(hand, ItemStack.EMPTY)
            bodies.forEach { it.discard() }
        }
        for (elapsed in 0..388) helper.runAtTickTime(4L + elapsed) {
            age = elapsed
            bus.addListener(PlayLevelSoundEvent.AtPosition::class.java, hear)
            bus.addListener(LivingIncomingDamageEvent::class.java, hit)
            try {
                if (age == 0) {
                    check(Targeting.find(player) === target)
                    check(staff.use(level, player, hand).consumesAction())
                    player.setItemInHand(hand, ItemStack.EMPTY)
                } else {
                    player.cooldowns.tick()
                    // Fixed probes measure the passage of the wave independently of
                    // the velocity the previous wind tick applied to the entity.
                    if (edge.isAlive) edge.snapTo(center.add(6.0, .0, .0))
                    if (target.isAlive) target.snapTo(center)
                    bus.post(PlayerTickEvent.Post(player))
                }
                check(player.cooldowns.isOnCooldown(staff) == (age < 388))
                check(bodies.none { Stasis.held(it) } && !Stasis.held(player))
                check(immune.deltaMovement == Vec3.ZERO && high.deltaMovement == Vec3.ZERO)
                check(sounds == expected.filter { it.first <= age }) { "Storm audio at $age: $sounds" }
                check(hits == (collisions + listOf(274 to 52f, 328 to 200f)).filter { it.first <= age }) {
                    "Unexpected core damage at $age: $hits"
                }
                check(outer == (collisions + listOf(276 to 52f, 331 to 200f)).filter { it.first <= age }) {
                    "Unexpected wave damage at $age: $outer"
                }
                if (age == 100) check(edge.deltaMovement.x < .0 && edge.deltaMovement.z > .0)
                if (age == 276) check(edge.deltaMovement.x > .0)
                if (age == 319) check(edge.deltaMovement.x < .0)
                if (age == 388) {
                    check(!target.isAlive && !edge.isAlive && immune.health == 100f && high.health == 100f)
                    // Start a second storm on the first tick off cooldown.
                    val probe = cow(center)
                    player.setItemInHand(hand, staff)
                    check(staff.use(level, player, hand).consumesAction())
                    for (dt in 1..30) helper.runAtTickTime(392L + dt) {
                        if (dt == 26) {
                            check(probe.deltaMovement.lengthSqr() > .0)
                            bus.post(PlayerEvent.PlayerLoggedOutEvent(player))
                            probe.deltaMovement = Vec3.ZERO
                        }
                        bus.post(PlayerTickEvent.Post(player))
                        if (dt >= 26) check(probe.deltaMovement == Vec3.ZERO && !Stasis.held(probe))
                        if (dt == 30) {
                            probe.discard()
                            cleanup()
                            helper.succeed()
                        }
                    }
                }
            } catch (e: Exception) {
                cleanup()
                throw e
            } finally {
                bus.unregister(hit)
                bus.unregister(hear)
            }
        }
    }
}
