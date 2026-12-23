package work.nekow.axiombreaker.seal

import work.nekow.axiombreaker.ease
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin

/** Shared geometry, timing and annihilation profile for Heaven's Decree · Seal.
 * - Act 0 (Aim): fixed intricate 4-tier mandala ground seal; max charge emits a shockwave.
 * - Act 1 (0..10t): upward unfolding opens 5..8 alternating large & small aerial seals.
 * - Act 2 (10..22t): falling monolith shatters every aerial seal down to earth.
 * - Act 3 (22..38t): compact deep puncture wound while the surrounding 2R surface looks
 *   deceptively intact as catastrophic subterranean pressure builds beneath it.
 * - Act 4 (38+t): planetary core detonation from underneath — annihilating the entire 2R
 *   radius terrain and carving an abyssal inscribed crater at the core. */
internal object SealShape {
    const val R_MIN = 8.0
    const val R_MAX = 40.0
    const val CHARGE_TICKS = 50
    const val UNLOCK_TICKS = 10
    const val DROP_TICKS = 12
    const val IMPACT_TICKS = UNLOCK_TICKS + DROP_TICKS // 22 ticks (1.10 s)
    const val QUAKE_TICKS = 16
    const val ERUPT_TICKS = IMPACT_TICKS + QUAKE_TICKS // 38 ticks (1.90 s)
    const val FALL_TICKS = IMPACT_TICKS
    const val REACH = 160.0
    const val COOLDOWN_TICKS = 48

    const val EYE_RATIO = 0.12
    const val RING_RATIO = 0.62
    const val SPOKE_MIN_RATIO = 0.16
    const val SPOKE_MAX_RATIO = 0.92
    const val GROOVE_HALF_WIDTH = 1.05
    const val SPOKE_COUNT = 8
    const val SPOKE_STEP = PI / 4.0

    val TIERS = doubleArrayOf(8.0, 18.0, 29.0, 40.0)

    // Alternating dramatic small & colossal aerial seal radius multipliers!
    private val SKY_SCALES = doubleArrayOf(0.52, 1.52, 0.74, 2.32, 0.42, 1.94, 0.88, 2.75)

    fun radius(ticks: Int): Double = radius(ticks.toDouble())

    fun radius(ticks: Double): Double = R_MIN + (R_MAX - R_MIN) * ease(ticks / CHARGE_TICKS)

    fun tier(r: Double): Int {
        var count = 0
        for (threshold in TIERS) if (threshold <= r + 1e-6) count++
        return count.coerceIn(1, TIERS.size)
    }

    /** Total outer annihilation radius of the subterranean core explosion (2× the seal radius!). */
    fun blastRadius(r: Double): Double = 2.0 * r

    /** Total ticks for the inside-out seismic peeling shockwave to sweep from center to 2R rim. */
    fun waveDuration(r: Double): Double = 14.0 + 0.50 * r

    /** Current radial reach (in blocks) of the expanding ground-peeling vibration wave. */
    fun waveFront(afterErupt: Double, r: Double): Double {
        if (afterErupt <= 0.0) return 0.0
        val u = (afterErupt / waveDuration(r)).coerceIn(0.0, 1.0)
        return blastRadius(r) * 1.06 * u.pow(0.84)
    }

    /** Exact tick (after ERUPT_TICKS) when the ground-peeling vibration wave arrives at distance `dist`. */
    fun waveArrival(dist: Double, r: Double): Double {
        val maxR = blastRadius(r) * 1.06
        val f = (dist / maxR).coerceIn(0.0, 1.0)
        return waveDuration(r) * f.pow(1.0 / 0.84)
    }

    /** Number of extra aerial seals unfolded upward (5..8 alternating large & small rings). */
    fun skyLayerCount(tier: Int): Int = (tier + 4).coerceIn(5, SKY_SCALES.size)

    /** Altitude of the i-th unfolded aerial seal (0 = lowest, count-1 = highest). */
    fun skyLayerY(index: Int, count: Int, r: Double): Double {
        val base = 9.0 + 0.30 * r
        val top = 52.0 + 1.65 * r
        val u = if (count <= 1) 0.5 else index.toDouble() / (count - 1)
        // Slight non-uniform spacing adds architectural rhythm.
        val eased = u * (0.88 + 0.12 * u)
        return base + (top - base) * eased
    }

    /** Varied large & small radius for each unfolded sky seal! */
    fun skyLayerRadius(index: Int, count: Int, r: Double): Double {
        val idx = index.coerceIn(0, SKY_SCALES.lastIndex)
        return r * SKY_SCALES[idx]
    }

    /** Starting altitude of the falling monolith high above the top sky seal. */
    fun sky(r: Double): Double = 70.0 + 2.05 * r

    /** Deceptively compact initial puncture crater radius right at IMPACT_TICKS. */
    fun initialRadius(r: Double): Double = max(3.2, 0.26 * r)

    fun above(r: Double): Int = ceil(0.85 * r).toInt() + 8

    fun groove(r: Double): Double = max(3.0, 0.16 * r)

    fun maxDepth(r: Double): Int = ceil(0.95 * r + 2.0 * groove(r)).toInt()

    fun inside(dx: Double, dz: Double, r: Double): Boolean = dx * dx + dz * dz <= r * r

    fun isEye(dx: Double, dz: Double, r: Double): Boolean = hypot(dx, dz) / r <= EYE_RATIO

    fun isRing(dx: Double, dz: Double, r: Double): Boolean = abs(hypot(dx, dz) - RING_RATIO * r) <= GROOVE_HALF_WIDTH

    fun isSpoke(dx: Double, dz: Double, r: Double, phase: Double): Boolean {
        val dist = hypot(dx, dz)
        val u = dist / r
        if (u < SPOKE_MIN_RATIO || u > SPOKE_MAX_RATIO) return false
        val theta = atan2(dz, dx) - phase
        val delta = abs(theta - round(theta / SPOKE_STEP) * SPOKE_STEP)
        return delta * dist <= GROOVE_HALF_WIDTH
    }

    fun isGroove(dx: Double, dz: Double, r: Double, phase: Double): Boolean =
        isEye(dx, dz, r) || isRing(dx, dz, r) || isSpoke(dx, dz, r, phase)

    /** Abyssal carved depth inside the primary seal cylinder (r <= R): nearly 1× radius deep
     * plus deeply sunken blackstone/gold grooves and an abyssal central eye! */
    fun depth(dx: Double, dz: Double, r: Double, phase: Double): Int {
        val dist = hypot(dx, dz)
        val u = dist / r
        val base = 0.95 * r
        val level = if (u < 1.0) ceil((1.0 - u) * 4.0) / 4.0 else 0.0
        val step = base * (0.30 + 0.70 * level)
        val g = groove(r)
        val extra = when {
            u <= EYE_RATIO -> 2.0 * g
            isRing(dx, dz, r) || isSpoke(dx, dz, r, phase) -> g
            else -> 0.0
        }
        return ceil(step + extra).toInt()
    }

    /** Organic irregular fractured rim factor (0.86..1.05) around 2R so the planetary core
     * explosion looks like shattered bedrock rather than a sterile geometric cookie cutter. */
    fun outerEdgeRadius(dx: Double, dz: Double, r: Double, phase: Double): Double {
        val ang = atan2(dz, dx) - phase
        val wobble = 0.96 + 0.045 * sin(ang * 5.0 + 0.7) +
            0.028 * cos(ang * 11.0 - 1.3) + 0.018 * sin(ang * 19.0 + 2.1)
        return blastRadius(r) * wobble
    }

    /** Annihilation depth in the outer 2× core-explosion zone (R < d <= outerEdgeRadius).
     * Blasts away everything from underneath in a wide shattered bowl tapering to ragged cliffs. */
    fun outerBlastDepth(dx: Double, dz: Double, r: Double, phase: Double): Int {
        val d = hypot(dx, dz)
        val edge = outerEdgeRadius(dx, dz, r, phase)
        if (d <= r || d > edge) return 0
        val u = ((d - r) / max(1.0, edge - r)).coerceIn(0.0, 1.0)
        val ang = atan2(dz, dx) - phase
        // Radial fault trenches extend outward from the 8 spokes!
        val spokeFault = cos(ang * 8.0).coerceAtLeast(0.0).pow(4.0) * 0.24 * (1.0 - u)
        val bowl = (1.0 - u.pow(1.45)) * (0.48 * r) + spokeFault * r
        val rough = 0.90 + 0.14 * sin(dx * 0.37 + dz * 0.29) + 0.08 * cos(dx * 0.71 - dz * 0.63)
        return max(1, ceil(bowl * rough).toInt())
    }

    /** Altitude of the falling monolith during Act 2 (ticksFromRelease in UNLOCK_TICKS..IMPACT_TICKS). */
    fun fallY(skyY: Double, groundY: Double, ticksFromRelease: Double): Double {
        if (ticksFromRelease <= UNLOCK_TICKS) return skyY
        val u = ((ticksFromRelease - UNLOCK_TICKS) / DROP_TICKS).coerceIn(0.0, 1.0)
        return skyY - (skyY - groundY) * u.pow(2.15)
    }

    /** Exact tick (relative to release) when the falling monolith shatters aerial seal `index`. */
    fun shatterTick(index: Int, count: Int, r: Double): Double {
        val skyY = sky(r)
        val layerY = skyLayerY(index, count, r)
        val frac = ((skyY - layerY) / skyY).coerceIn(0.0, 1.0)
        return UNLOCK_TICKS + DROP_TICKS * frac.pow(1.0 / 2.15)
    }
}
