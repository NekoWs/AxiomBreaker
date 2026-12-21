package work.nekow.axiombreaker

import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.client.sounds.SoundEventListener
import net.minecraft.client.sounds.WeighedSoundEvents
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.sound.SoundEngineLoadEvent

/** The server supplies one direct sound per cue. Its two diffuse returns are
 * separate mono sources so turning the camera also turns the sound field. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object EdictAcoustics : SoundEventListener {
    private class Field(val width: Double, val height: Double = 3.0, val gain: Float = 1f)
    private val fields = mapOf(
        "edict" to Field(18.0), "horizon" to Field(28.0, 16.0), "gaze" to Field(23.0, 10.0),
        "sentence" to Field(26.0), "silence" to Field(36.0),
        "starfire_uplift" to Field(21.0, 7.0), "starfire_tempest" to Field(34.0, 15.0),
        "starfire_collapse" to Field(20.0), "starfire_nova" to Field(32.0), "starfire_echo" to Field(41.0),
        "abyss_whispers" to Field(28.0, 9.0), "abyss_approach" to Field(24.0, 5.0),
        "abyss_rend" to Field(31.0, 1.0), "grasp_blast" to Field(78.0, 16.0, .75f)
    )

    @JvmStatic @SubscribeEvent
    fun load(event: SoundEngineLoadEvent) {
        // A device change or resource reload reuses the same engine.
        event.engine.removeEventListener(this)
        event.engine.addEventListener(this)
    }

    override fun onPlaySound(sound: SoundInstance, event: WeighedSoundEvents, range: Float) {
        val id = sound.identifier
        if (id.namespace != "axiombreaker" || sound.source != SoundSource.PLAYERS) return
        // Return IDs live under vault/ and can never trigger another pair.
        val field = fields[id.path.removePrefix("glass_")] ?: return
        if (sound.isRelative || sound.isLooping || !range.isFinite() || sound.sound?.location != id) return
        val manager = Minecraft.getInstance().soundManager
        val listener = manager.listenerTransform
        val origin = Vec3(sound.x, sound.y, sound.z)
        val ray = origin.subtract(listener.position())
        if (ray.lengthSqr() >= range * range) return
        // Place both reflections once in world space, even when viewed from
        // behind the caster. Directly overhead there is no horizontal ray.
        val right = if (ray.horizontalDistanceSqr() < .01) listener.right()
            else Vec3(-ray.z, 0.0, ray.x).normalize()
        val volume = sound.volume * field.gain
        val pitch = sound.pitch
        fun reflect(side: String, offset: Double) {
            val key = Identifier.fromNamespaceAndPath(id.namespace, "vault/${id.path}_$side")
            if (manager.getSoundEvent(key) == null) return
            val point = origin.add(right.scale(offset)).add(0.0, field.height, 0.0)
            manager.play(SimpleSoundInstance(key, sound.source, volume, pitch, SoundInstance.createUnseededRandom(),
                false, 0, SoundInstance.Attenuation.LINEAR, point.x, point.y, point.z, false))
        }
        reflect("left", -field.width)
        reflect("right", field.width)
    }
}
