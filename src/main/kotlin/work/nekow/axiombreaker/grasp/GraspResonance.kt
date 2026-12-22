package work.nekow.axiombreaker.grasp

import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Util
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.Voices
import work.nekow.axiombreaker.ease

/** One pair of spatial loops per star. A new server snapshot can replace
 * the field without restarting either recording or losing its phase. */
internal class GraspResonance(core: Vec3, private val motion: GraspMotion) {
    private val charge = Track(Voices.graspCharge.get(), core)
    private val hum = Track(Voices.graspIdle.get(), core)

    fun update(fraction: Double) {
        val now = Util.getMillis()
        motion.mix(now) { draw, idle ->
            val level = (.41 + .52 * fraction) * (1 - .96 * ease((fraction - .82) / .18))
            charge.set(now, level * draw, .77 + .68 * fraction)
            hum.set(now, (.68 + .12 * fraction) * idle, 1.0)
        }
    }

    fun end() {
        charge.ending = true
        hum.ending = true
    }

    private class Track(event: SoundEvent, core: Vec3) : AbstractTickableSoundInstance(
        event, SoundSource.PLAYERS, SoundInstance.createUnseededRandom()
    ) {
        var ending = false
        private var retry = 0L

        init {
            looping = true
            x = core.x
            y = core.y
            z = core.z
        }

        fun set(now: Long, gain: Double, rate: Double) {
            volume = gain.toFloat()
            pitch = rate.toFloat()
            // Start lazily so a cast that never pauses has no idle subtitle.
            // Recheck occasionally in case the audio device was reloaded.
            if (volume <= 0f || now < retry) return
            retry = now + 1000
            val manager = Minecraft.getInstance().soundManager
            if (!manager.isActive(this)) manager.play(this)
        }

        override fun tick() {
            if (ending) {
                volume *= .24f
                if (volume < .008f) stop()
            }
        }
    }
}
