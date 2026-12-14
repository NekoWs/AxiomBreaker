package work.nekow.axiombreaker

// Ordinals are transmitted by Manifestation. Append new rites after existing entries.
internal enum class Rite(val duration: Int, val pixel: Boolean = false, val glass: Boolean = false) {
    DECREE(SpellTiming.END), PIXEL(SpellTiming.END, pixel = true), ABYSS(GazeTiming.END),
    GLASS(SpellTiming.END, glass = true), GLASS_PIXEL(SpellTiming.END, pixel = true, glass = true),
    STARFIRE(StormTiming.END);

    val tracked get() = this == ABYSS || this == STARFIRE
}

internal object StormTiming {
    const val TEMPEST = 110
    const val FIRST = 144
    const val SECOND = 172
    const val THIRD = 196
    const val CORE = 204
    const val INHALE = 230
    const val STILL = 269
    const val NOVA = 274
    const val RETURN = 297
    const val ECHO = 328
    const val END = 388
    const val CORE_Y = 9.4
    const val WAVE_TICKS = 10

    // Both pressure fronts keep travelling visually beyond the combat radius.
    fun radius(elapsed: Double, echo: Boolean) = 2.0 + elapsed * (if (echo) 1.75 else 2.65)
}

/** A fixed cast. No new victims once the coils have closed around their prey. */
internal object GazeTiming {
    const val LOCK = 78
    const val HUSH = 88
    const val OPEN = 100
    const val WATCH = 150
    const val ROOT = 160
    const val FIRST_FALL = 181
    const val FIX = 184
    const val GRIP = 184
    const val DRAG = 214
    const val UNDERWATER = 244
    const val SUBMERGED = 250
    const val DRAIN = 254
    const val SECOND_FALL = 278
    const val DILATE = 286
    const val STARE = 320
    const val VERDICT = 334
    const val RELEASE = 344
    const val ECHO = 365
    const val END = 380

    // The first tug buckles the knees. The captive regains a little ground
    // before the final heave takes them all the way beneath the surface.
    fun immersion(t: Double) = .43 * ease((t - DRAG) / 11) - .16 * ease((t - 225) / 6) +
        .73 * ease((t - 231) / (SUBMERGED - 231))
}

/** World ticks from the item use. The closing wave is the third and last hit. */
internal object SpellTiming {
    const val GATE = 14
    const val SCAN = 24
    const val CADENCE = 12
    const val FIRST_TRANSFER = 42
    const val LAST_TRANSFER = 96
    const val LIFT = 54
    const val CUT = 106
    const val FOLD = 124
    const val CLOSE = 148
    const val WAVE_END = CLOSE + 20
    const val END = CLOSE + 44

    /** The core is struck at closure. The annulus reaches the outer boundary one second later. */
    fun waveRadius(elapsed: Double) = 1.5 + 16.5 * (elapsed / (WAVE_END - CLOSE)).coerceIn(0.0, 1.0)
}

internal fun ease(value: Double): Double {
    val amount = value.coerceIn(0.0, 1.0)
    return amount * amount * (3.0 - amount * 2.0)
}
