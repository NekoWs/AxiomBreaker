package work.nekow.axiombreaker.grasp

import work.nekow.axiombreaker.ease
import kotlin.math.min
import kotlin.math.PI
import kotlin.math.sin

/** One clock for the light and one angular offset shared by the fragments,
 * their trails and the shader. Neither advances the paid conversion. */
internal class GraspMotion(val born: Long, active: Boolean) {
    private var from = if (active) 1.0 else .0
    private var to = from
    private var changed = born
    private var offset = .0
    private var velocity = if (active) .0 else 1.0
    private val departure = DoubleArray(Grasp.DRAW + 1) { Double.NaN }

    // Fragments that leave *after* a long hold must still start at their
    // own block. Only coast accumulated since their departure applies.
    fun relativeDrift(begin: Int, drift: Double): Double {
        if (departure[begin].isNaN()) departure[begin] = drift
        return drift - departure[begin]
    }

    fun weight(now: Long) = from + (to - from) * ease((now - changed) / if (to > from) 260.0 else 350.0)

    // Weight is shared with the camera. Equal power keeps two unrelated
    // loops from dipping in the middle, even on a rapid reversal.
    inline fun mix(now: Long, apply: (charge: Double, hum: Double) -> Unit) {
        val w = weight(now)
        apply(sin(.5 * PI * w), sin(.5 * PI * (1 - w)))
    }

    fun transition(active: Boolean, now: Long) {
        val target = if (active) 1.0 else .0
        if (to == target) return
        offset = drift(now)
        // Carry the outgoing angular speed into the first part of the coast.
        velocity = if (active) speed(now) else 1.85
        from = weight(now)
        changed = now
        to = target
    }

    private val duration get() = if (to > .0) 180.0 else 420.0
    fun speed(now: Long) = velocity + (1 - to - velocity) * ease((now - changed) / duration)

    fun drift(now: Long): Double {
        // Integral of the smoothstep velocity. Sampling twice per frame or
        // changing frame rate cannot advance the orbit a second time.
        val dt = (now - changed).coerceAtLeast(0L).toDouble()
        val u = min(1.0, dt / duration)
        val blend = duration * u * u * u * (1 - .5 * u) + (dt - duration).coerceAtLeast(.0)
        return offset + (velocity * dt + (1 - to - velocity) * blend) / 50.0
    }

    companion object {
        const val RADIANS = .108
    }
}
