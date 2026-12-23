package work.nekow.axiombreaker

import net.minecraft.ChatFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.monster.cubemob.AbstractCubeMob
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.CreativeModeTabs
import net.minecraft.world.item.Item
import net.minecraft.world.item.Rarity
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.item.component.UseCooldown
import net.minecraft.world.item.component.UseEffects
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import net.neoforged.bus.api.IEventBus
import net.neoforged.fml.common.Mod
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent
import net.neoforged.neoforge.event.level.LevelEvent
import net.neoforged.neoforge.event.entity.living.MobSplitEvent
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.PlayerTickEvent
import net.neoforged.neoforge.event.tick.LevelTickEvent
import net.minecraft.server.level.ServerLevel
import net.neoforged.neoforge.registries.DeferredRegister
import work.nekow.axiombreaker.rift.RiftStaff
import work.nekow.axiombreaker.rift.RiftTerrain
import work.nekow.axiombreaker.grasp.GraspData
import work.nekow.axiombreaker.grasp.GraspStaff
import work.nekow.axiombreaker.grasp.GraspTerrain
import work.nekow.axiombreaker.seal.SealStaff
import work.nekow.axiombreaker.seal.SealTerrain
import java.util.Optional

internal object Voices {
    val registry = DeferredRegister.create(Registries.SOUND_EVENT, "axiombreaker")
    private fun cue(name: String, range: Float = 128f) = registry.register(name) { id: Identifier ->
        SoundEvent.createFixedRangeEvent(id, range)
    }
    class Chant(prefix: String) {
        val edict = cue(prefix + "edict")
        val horizon = cue(prefix + "horizon")
        val gaze = cue(prefix + "gaze")
        val sentence = cue(prefix + "sentence")
        val silence = cue(prefix + "silence")
    }
    val decree = Chant("")
    val glass = Chant("glass_")
    val whispers = cue("abyss_whispers")
    val approach = cue("abyss_approach")
    val rend = cue("abyss_rend")
    val uplift = cue("starfire_uplift")
    val tempest = cue("starfire_tempest")
    val collapse = cue("starfire_collapse")
    val nova = cue("starfire_nova")
    val echo = cue("starfire_echo")
    val pin = cue("rift_pin")
    val tension = cue("rift_tension")
    val snap = cue("rift_snap")
    val cleave = cue("rift_cleave")
    val slide = cue("rift_slide")
    val aftershock = cue("rift_echo")
    val graspLock = cue("grasp_lock", 256f)
    val graspTremor = cue("grasp_tremor", 256f)
    val graspCeiling = cue("grasp_ceiling", 384f)
    val graspReady = cue("grasp_ready", 384f)
    val graspSonic = cue("grasp_sonic", 384f)
    val graspLift = cue("grasp_lift", 256f)
    val graspSever = cue("grasp_sever", 384f)
    val graspLand = cue("grasp_land", 256f)
    val graspCharge = cue("grasp_charge", 384f)
    val graspIdle = cue("grasp_idle", 384f)
    val graspFire = cue("grasp_fire", 384f)
    val graspBlast = cue("grasp_blast", 384f)
    val sealMark = cue("seal_mark", 128f)
    val sealCharge = cue("seal_charge", 128f)
    val sealTier = cue("seal_tier", 128f)
    val sealUnfold = cue("seal_unfold", 256f)
    val sealFall = cue("seal_fall", 384f)
    val sealShatter = cue("seal_shatter", 256f)
    val sealImpact = cue("seal_impact", 384f)
    val sealQuake = cue("seal_quake", 384f)
    val sealErupt = cue("seal_erupt", 384f)
    val sealEruptLeft = cue("vault/seal_erupt_left", 384f)
    val sealEruptRight = cue("vault/seal_erupt_right", 384f)
    val sealCollapse = cue("seal_collapse", 384f)
}

@Mod("axiombreaker")
class AxiomBreaker(bus: IEventBus) {
    private val items = DeferredRegister.createItems("axiombreaker")
    private val group = Optional.of(Identifier.fromNamespaceAndPath("axiombreaker", "hoarfrost"))
    private fun staff(name: String, rite: Rite) = items.registerItem(name, { properties ->
        val cooldown = UseCooldown(rite.duration / 20f, group)
        Witness(properties.stacksTo(1).rarity(Rarity.EPIC).component(DataComponents.USE_COOLDOWN, cooldown), rite)
    })
    private val focus = staff("hoarfrost", Rite.DECREE)
    private val pixelFocus = staff("hoarfrost_pixel", Rite.PIXEL)
    private val abyss = staff("abyssal_gaze", Rite.ABYSS)
    private val glass = staff("ninefold_glass", Rite.GLASS)
    private val pixelGlass = staff("ninefold_glass_pixel", Rite.GLASS_PIXEL)
    private val starfire = staff("starfire_maelstrom", Rite.STARFIRE)
    // Only a pending slime split may outlive the cooldown and overlap a new cast.
    private val active = mutableMapOf<ServerPlayer, MutableList<Verdict>>()
    private val rift = items.registerItem("rift", { properties ->
        RiftStaff(properties.stacksTo(1).rarity(Rarity.EPIC)
            .component(DataComponents.LORE, ItemLore(listOf(
                Component.translatable("item.axiombreaker.rift.draw", Component.keybind("key.use")).withStyle(ChatFormatting.GOLD),
                Component.translatable("item.axiombreaker.rift.cancel").withStyle(ChatFormatting.GRAY),
            )))
            .component(DataComponents.USE_EFFECTS, UseEffects(true, true, 1f))
            .component(DataComponents.USE_COOLDOWN, UseCooldown(.3f, group))) { player ->
            active[player]?.any { it.blocksCast } == true
        }
    })

    private val grasp = items.registerItem("grasp", { properties ->
        GraspStaff(properties.stacksTo(1).rarity(Rarity.EPIC)
            .component(DataComponents.LORE, ItemLore(listOf(
                Component.translatable("item.axiombreaker.grasp.lift", Component.keybind("key.use")).withStyle(ChatFormatting.AQUA),
                Component.translatable("item.axiombreaker.grasp.charge", Component.keybind("key.use")).withStyle(ChatFormatting.GOLD),
                Component.translatable("item.axiombreaker.grasp.forget").withStyle(ChatFormatting.GRAY),
            )))
            .component(DataComponents.USE_EFFECTS, UseEffects(true, true, 1f))
            .component(DataComponents.USE_COOLDOWN, UseCooldown(.6f, group))) { player ->
            active[player]?.any { it.blocksCast } == true
        }
    })

    private val seal = items.registerItem("seal", { properties ->
        SealStaff(properties.stacksTo(1).rarity(Rarity.EPIC)
            .component(DataComponents.LORE, ItemLore(listOf(
                Component.translatable("item.axiombreaker.seal.aim", Component.keybind("key.use")).withStyle(ChatFormatting.GOLD),
                Component.translatable("item.axiombreaker.seal.release").withStyle(ChatFormatting.YELLOW),
                Component.translatable("item.axiombreaker.seal.cancel").withStyle(ChatFormatting.GRAY),
            )))
            .component(DataComponents.USE_EFFECTS, UseEffects(true, true, 1f))
            .component(DataComponents.USE_COOLDOWN, UseCooldown(2.4f, group))) { player ->
            active[player]?.any { it.blocksCast } == true
        }
    })

    init {
        Stasis.register(bus)
        RiftTerrain.register(bus)
        GraspTerrain.register(bus)
        SealTerrain.register(bus)
        Voices.registry.register(bus)
        items.register(bus)
        bus.addListener(Manifestation::register)
        bus.addListener(::creativeTab)
        NeoForge.EVENT_BUS.apply {
            addListener(::tick)
            addListener(::interact)
            addListener(LevelEvent.Load::class.java) { event ->
                (event.level as? ServerLevel)?.let(GraspData::attach)
            }
            addListener(LevelTickEvent.Post::class.java) { event ->
                (event.level as? ServerLevel)?.let(GraspStaff::refresh)
            }
            addListener(MobSplitEvent::class.java) { event -> active.values.forEach { casts -> casts.forEach { it.split(event) } } }
            addListener(EntityLeaveLevelEvent::class.java) { event ->
                val parent = event.entity
                if (!event.level.isClientSide && parent is AbstractCubeMob && parent.isDeadOrDying) {
                    active.values.forEach { casts -> casts.forEach { it.finishSplit(parent) } }
                }
            }
            addListener(PlayerEvent.PlayerLoggedOutEvent::class.java) { cancel(it.entity) }
            addListener(PlayerEvent.PlayerChangedDimensionEvent::class.java) { cancel(it.entity) }
            addListener(PlayerEvent.Clone::class.java) { cancel(it.original) }
            addListener(ServerStoppedEvent::class.java) {
                RiftStaff.clear()
                GraspStaff.clear()
                SealStaff.clear()
                active.values.forEach { it.forEach(Verdict::cancel) }
                active.clear()
            }
        }
    }

    private fun creativeTab(event: BuildCreativeModeTabContentsEvent) {
        if (event.tabKey != CreativeModeTabs.COMBAT) return
        event.accept(focus.get())
        event.accept(pixelFocus.get())
        event.accept(glass.get())
        event.accept(pixelGlass.get())
        event.accept(abyss.get())
        event.accept(starfire.get())
        event.accept(rift.get())
        event.accept(grasp.get())
        event.accept(seal.get())
    }

    private fun interact(event: PlayerInteractEvent.EntityInteract) {
        if (Stasis.held(event.entity)) {
            event.isCanceled = true
            return
        }
        if ((event.itemStack.item is Witness || event.itemStack.item is RiftStaff ||
                event.itemStack.item is GraspStaff || event.itemStack.item is SealStaff) &&
            Targeting.owner(event.target) != null) {
            event.cancellationResult = event.itemStack.use(event.level, event.entity, event.hand)
            event.isCanceled = true
        }
    }

    private fun cancel(player: Player) {
        if (player is ServerPlayer) {
            RiftStaff.cancel(player)
            GraspStaff.cancel(player)
            SealStaff.cancel(player)
            RiftTerrain.cancel(player)
            SealTerrain.cancel(player)
            active.remove(player)?.forEach(Verdict::cancel)
        }
    }

    private fun tick(event: PlayerTickEvent.Post) {
        val player = event.entity as? ServerPlayer ?: return
        RiftStaff.tick(player)
        GraspStaff.tick(player)
        SealStaff.tick(player)
        val casts = active[player] ?: return
        casts.removeIf { cast ->
            val done = !player.isAlive || player.isSpectator || !cast.advance()
            if (done) cast.cancel()
            done
        }
        if (casts.isEmpty()) active.remove(player)
    }

    private inner class Witness(properties: Properties, private val rite: Rite) : Item(properties) {
        override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
            val stack = player.getItemInHand(hand)
            if (player.isSpectator || Stasis.held(player) || !player.isAlive || player.cooldowns.isOnCooldown(stack)) return InteractionResult.FAIL
            if (player !is ServerPlayer) return InteractionResult.SUCCESS_SERVER
            if (active[player]?.any { it.blocksCast } == true) return InteractionResult.FAIL
            val target = Targeting.find(player)
            val center = target?.position()
                ?: player.pick(Targeting.RANGE, 1f, false).takeIf { it.type == HitResult.Type.BLOCK }?.location
                ?: return InteractionResult.PASS
            active.getOrPut(player) { mutableListOf() }.add(Verdict(player, center, target, rite))
            return InteractionResult.SUCCESS_SERVER
        }
    }
}
