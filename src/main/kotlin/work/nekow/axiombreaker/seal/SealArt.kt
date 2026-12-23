package work.nekow.axiombreaker.seal

import net.minecraft.client.Minecraft
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.blend
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.effectVec
import work.nekow.axiombreaker.glass.GlassOptics
import work.nekow.axiombreaker.rift.ink
import work.nekow.axiombreaker.rift.noise
import work.nekow.particledrawing.api.procedural.ClientProceduralScenes
import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import work.nekow.particledrawing.api.procedural.ProceduralFrame
import work.nekow.particledrawing.api.procedural.ProceduralPass
import work.nekow.particledrawing.api.procedural.ProceduralPriority
import work.nekow.particledrawing.api.procedural.ProceduralStyle
import work.nekow.particledrawing.math.Vec3 as Point
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** World-ending four-act celestial choreography for Heaven's Decree · Seal.
 * Refined palette: pearl white, champagne gold, ionized ice-blue and obsidian void.
 * - Act 0: Intricate 4-layer astronomical mandala (satellite sub-seals, dashed astrolabe
 *   orbits, dodecagram, 72 ticks, 16-petal sovereign crown) anchored firmly in place.
 * - Act 1: Upward unfolding opens 5..8 alternating small & colossal sky seals overhead.
 * - Act 2: Falling obsidian-gold monolith shatters every aerial seal down to earth.
 * - Act 3: Deceptively narrow deep puncture wound while hairline subterranean glow spreads
 *   silently under an outwardly intact 2R landscape.
 * - Act 4: Planetary core detonation from underneath obliterating the entire 2R region! */
internal object SealArt {
    private const val WHITE = 0xfffdf8
    private const val PEARL = 0xfff0d0
    private const val CHAMPAGNE = 0xf4c468
    private const val AMBER = 0xd99238
    private const val ICE = 0x9ce2ff
    private const val OBSIDIAN = 0x13111c
    private const val SLATE = 0x262436

    private val solid = ProceduralStyle()
    private val alpha = ProceduralStyle(pass = ProceduralPass.ALPHA)
    private val glow = ProceduralStyle(pass = ProceduralPass.ADDITIVE)

    private fun density(full: Int, combo: Int, crowd: Int): Int {
        val active = ClientProceduralScenes.activeCount("axiombreaker")
        return when {
            active > 6 -> crowd
            active > 2 -> combo
            else -> full
        }
    }

    private fun pt(x: Double, y: Double, z: Double) = Point(x, y, z)

    /** Act 0 (Fixed Aim): Intricate 4-layer astronomical mandala drawn stroke by stroke. */
    fun aim(
        frame: ProceduralFrame,
        worldCenter: Vec3,
        radius: Double,
        yaw: Double,
        tier: Int,
        tierFlash: Double,
        ageTicks: Double,
        maxWaveAge: Double,
    ) {
        val segs = density(112, 72, 48)
        val flash = tierFlash.coerceIn(0.0, 1.0)
        val charge = (ageTicks / SealShape.CHARGE_TICKS).coerceIn(0.0, 1.0)
        val options = Minecraft.getInstance().options
        val effects = options.screenEffectScale().get()
        val light = if (options.hideLightningFlash().get()) 0.45 else 1.0

        val l1 = ease(ageTicks / 13.0)
        val l2 = ease((ageTicks - 13.0) / 14.0)
        val l3 = ease((ageTicks - 27.0) / 14.0)
        val l4 = ease((ageTicks - 41.0) / 9.0)

        // Max-tier outward refractive shockwave & optical star flare!
        if (effects > 0.01 && maxWaveAge in 0.0..20.0) {
            val w = 1.0 - ease(maxWaveAge / 20.0)
            val waveR = radius * (0.95 + 1.85 * ease(maxWaveAge / 15.0))
            GlassOptics.grasp(26, worldCenter.add(0.0, 0.75, 0.0),
                Vec3(waveR, 0.0, 0.0), Vec3(0.0, 0.0, waveR),
                maxWaveAge / 20.0, 0.90, effects * w * 0.92)
            if (maxWaveAge < 11.0) {
                GlassOptics.grasp(45, worldCenter.add(0.0, 1.8, 0.0), Vec3.ZERO, Vec3.ZERO,
                    maxWaveAge, radius, effects * (1.0 - maxWaveAge / 11.0) * 0.88 * light)
            }
        }

        frame.layer("tremble", solid, ProceduralPriority.DETAIL) { c ->
            drawTremblingStones(c, radius, ageTicks, charge, density(56, 30, 16))
        }

        frame.layer("ground_seal", glow, ProceduralPriority.OUTLINE) { c ->
            val rot1 = yaw + ageTicks * 0.028
            val rot2 = yaw - ageTicks * 0.019
            val rot3 = yaw + ageTicks * 0.012
            val rot4 = yaw - ageTicks * 0.008

            // === LAYER 1: Sacred Eye Core — Twin Micro-Rings + Hexagram + Octagram + 12 Rays ===
            if (l1 > 0.01) {
                val rEye = radius * SealShape.EYE_RATIO
                val r1 = radius * 0.28
                drawArcRing(c, rEye, 0.18, 0.14 + 0.08 * flash, ICE, WHITE, l1, 44, l1, rot1)
                drawArcRing(c, rEye * 1.45, 0.16, 0.09 + 0.05 * flash, CHAMPAGNE, PEARL, l1 * 0.85, 44, l1, -rot1)
                drawArcRing(c, r1, 0.16, 0.15 + 0.08 * flash, CHAMPAGNE, WHITE, l1, 56, l1, rot1 * 0.6)
                drawDashedRing(c, r1 * 0.82, 0.15, 0.08, ICE, PEARL, l1 * 0.85, 16, 0.55, -rot1 * 1.2)
                // Nested hexagram (2 triangles) + octagram (2 squares) + 12 needle rays.
                drawPolygon(c, r1 * 0.94, 0.17, 3, rot1, 0.10, ICE, WHITE, l1 * 0.90)
                drawPolygon(c, r1 * 0.94, 0.17, 3, rot1 + PI / 3.0, 0.10, ICE, WHITE, l1 * 0.90)
                drawPolygon(c, r1 * 0.74, 0.17, 4, -rot1, 0.10, CHAMPAGNE, PEARL, l1 * 0.92)
                drawPolygon(c, r1 * 0.74, 0.17, 4, -rot1 + PI / 4.0, 0.10, CHAMPAGNE, PEARL, l1 * 0.92)
                val rays = (12 * l1).toInt()
                for (i in 0 until rays) {
                    val a = rot1 + 2.0 * PI * i / 12.0
                    c.line(pt(cos(a) * rEye * 0.4, 0.17, sin(a) * rEye * 0.4),
                        pt(cos(a) * r1 * 1.05, 0.17, sin(a) * r1 * 1.05),
                        0.07, ink(if (i % 3 == 0) WHITE else CHAMPAGNE, 0.80 * l1))
                }
            }

            // === LAYER 2: Mid Astral Orbit — 3 Rings + 8 Independent Rotating Satellite Sub-Seals + Spokes ===
            if (l2 > 0.01) {
                val r2 = radius * SealShape.RING_RATIO
                drawArcRing(c, r2, 0.15, 0.16 + 0.10 * flash, CHAMPAGNE, WHITE, l2, segs, l2, rot2)
                drawArcRing(c, r2 * 0.86, 0.14, 0.10 + 0.06 * flash, AMBER, PEARL, l2 * 0.85, segs, l2, -rot2)
                drawDashedRing(c, r2 * 0.72, 0.14, 0.09, ICE, WHITE, l2 * 0.80, 24, 0.50, rot2 * 1.4)
                drawPolygon(c, r2 * 0.98, 0.15, 8, rot2, 0.11 + 0.05 * flash, CHAMPAGNE, PEARL, l2 * 0.88)
                drawStarChord(c, r2 * 0.86, 0.14, 8, 3, -rot2, 0.08, ICE, PEARL, l2 * 0.72)

                // 8 intricate independent rotating satellite sub-seals orbiting on the 0.62R ring!
                val subCount = max(1, (8 * l2).toInt())
                val subR = radius * 0.105 * l2
                for (i in 0 until subCount) {
                    val a = rot2 + i * SealShape.SPOKE_STEP
                    drawSubSeal(c, cos(a) * r2, 0.17, sin(a) * r2, subR, -rot1 * 1.8 + i, l2, i % 2 == 0)
                }

                // 8 double-lined spoke channels aligned with SealShape spokes.
                for (i in 0 until SealShape.SPOKE_COUNT) {
                    val a = yaw + i * SealShape.SPOKE_STEP
                    val sR = radius * SealShape.SPOKE_MIN_RATIO
                    val eR = sR + (radius * SealShape.SPOKE_MAX_RATIO - sR) * l2
                    val tx = -sin(a) * (0.22 + 0.01 * radius)
                    val tz = cos(a) * (0.22 + 0.01 * radius)
                    c.line(pt(cos(a) * sR, 0.16, sin(a) * sR), pt(cos(a) * eR, 0.16, sin(a) * eR),
                        0.16 + 0.08 * flash, ink(WHITE, 0.92 * l2))
                    for (side in intArrayOf(-1, 1)) {
                        c.line(pt(cos(a) * sR + tx * side, 0.15, sin(a) * sR + tz * side),
                            pt(cos(a) * eR + tx * side, 0.15, sin(a) * eR + tz * side),
                            0.08, ink(CHAMPAGNE, 0.72 * l2))
                    }
                }
            }

            // === LAYER 3: Master Astrolabe — Dodecagram + 72 Precision Ticks + 24 Rune Arcs + 8 Pillars ===
            if (l3 > 0.01) {
                drawArcRing(c, radius, 0.16, 0.20 + 0.12 * flash, CHAMPAGNE, WHITE, l3, segs, l3, rot3)
                drawArcRing(c, radius * 0.935, 0.14, 0.11 + 0.06 * flash, AMBER, PEARL, l3 * 0.88, segs, l3, -rot3)
                drawDashedRing(c, radius * 0.84, 0.14, 0.11, CHAMPAGNE, WHITE, l3 * 0.85, 24, 0.62, rot3 * 1.3)
                // Triple-nested dodecagram (3 squares offset by 30°)!
                for (s in 0..2) {
                    drawPolygon(c, radius * 0.93, 0.15, 4, rot3 + s * (PI / 6.0), 0.10 + 0.05 * flash,
                        if (s == 0) ICE else CHAMPAGNE, PEARL, l3 * 0.82)
                }
                // 72 alternating precision astronomical刻度 ticks.
                val ticks = (72 * l3).toInt()
                for (i in 0 until ticks) {
                    val a = rot3 + 2.0 * PI * i / 72.0
                    val major = i % 6 == 0
                    val mid = i % 3 == 0
                    val rIn = radius * (if (major) 0.86 else if (mid) 0.90 else 0.935)
                    val rOut = radius * (if (major) 1.055 else if (mid) 1.028 else 1.012)
                    c.line(pt(cos(a) * rIn, 0.16, sin(a) * rIn), pt(cos(a) * rOut, 0.16, sin(a) * rOut),
                        if (major) 0.12 + 0.06 * flash else 0.065,
                        ink(if (major) WHITE else if (mid) PEARL else CHAMPAGNE, 0.90 * l3))
                }
                // 8 vertical luminous boundary monolith beams.
                val pillarH = (5.5 + 0.34 * radius + 4.5 * flash) * l3
                for (i in 0 until SealShape.SPOKE_COUNT) {
                    val a = yaw + i * SealShape.SPOKE_STEP
                    val px = cos(a) * radius
                    val pz = sin(a) * radius
                    c.line(pt(px, 0.05, pz), pt(px, pillarH, pz), 0.24 + 0.12 * flash,
                        ink(PEARL, 0.82 * l3), 0.02, ink(CHAMPAGNE, 0.0))
                }
            }

            // === LAYER 4: Sovereign 16-Petal Crown + 16 Outer Node Sub-Rings + 32 Outer Astrolabe Arcs ===
            if (l4 > 0.01) {
                val breathe = 1.0 + if (maxWaveAge >= 0.0) 0.032 * sin(maxWaveAge * 0.28) else 0.0
                val r4 = radius * 1.10 * breathe
                drawArcRing(c, r4, 0.18, 0.24 + 0.14 * flash, CHAMPAGNE, WHITE, l4, segs, l4, rot4)
                drawDashedRing(c, radius * 1.22 * breathe, 0.18, 0.12, ICE, WHITE, l4 * 0.88, 32, 0.45, -rot4 * 1.5)
                val petals = (16 * l4).toInt()
                for (i in 0 until petals) {
                    val a = rot4 + 2.0 * PI * i / 16.0
                    val aMid = a + PI / 16.0
                    val aEnd = a + PI / 8.0
                    val p0 = pt(cos(a) * radius * 0.99, 0.18, sin(a) * radius * 0.99)
                    val tip = pt(cos(aMid) * radius * 1.24 * breathe, 0.26, sin(aMid) * radius * 1.24 * breathe)
                    val innerTip = pt(cos(aMid) * radius * 1.15 * breathe, 0.22, sin(aMid) * radius * 1.15 * breathe)
                    val p1 = pt(cos(aEnd) * radius * 0.99, 0.18, sin(aEnd) * radius * 0.99)
                    c.line(p0, tip, 0.14 + 0.08 * flash, ink(if (i % 2 == 0) WHITE else ICE, 0.92 * l4))
                    c.line(tip, p1, 0.14 + 0.08 * flash, ink(CHAMPAGNE, 0.88 * l4))
                    c.line(p0, innerTip, 0.08, ink(PEARL, 0.72 * l4))
                    c.line(innerTip, p1, 0.08, ink(PEARL, 0.72 * l4))
                    // Micro satellite node ring perched at every other crown vertex!
                    if (i % 2 == 0) {
                        drawSubSeal(c, cos(aMid) * radius * 1.26 * breathe, 0.24, sin(aMid) * radius * 1.26 * breathe,
                            radius * 0.055 * l4, rot1 * 2.0 + i, l4, true)
                    }
                }
            }

            // Tier-up pulse ripple.
            if (flash > 0.02) {
                val expR = radius * (0.45 + 1.25 * (1.0 - flash))
                drawRing(c, expR, 0.30, 0.34 * flash + 0.08, WHITE, CHAMPAGNE, flash * 0.92, segs)
            }

            // Max-charge quadruple outward golden-and-ice shockwave ripples!
            if (maxWaveAge in 0.0..28.0) {
                for (k in 0..3) {
                    val ku = (maxWaveAge - k * 2.2) / 21.0
                    if (ku !in 0.0..1.0) continue
                    val rr = radius * (0.98 + 1.85 * ease(ku))
                    val a = (1.0 - ease((ku - 0.15) / 0.85)) * (1.0 - 0.18 * k)
                    drawRing(c, rr, 0.32 + k * 0.38, (0.58 - 0.10 * k) * a + 0.08,
                        if (k == 0) WHITE else if (k % 2 == 1) CHAMPAGNE else ICE, PEARL, a, segs)
                }
            }

            // Rising celestial motes around the fixed mandala.
            val dust = density(130, 68, 32)
            for (i in 1..dust) {
                val q = (ageTicks * (0.018 + 0.032 * noise(i)) + noise(i + 17)) % 1.0
                val rr = radius * (0.06 + 1.15 * noise(i * 31))
                val ang = noise(i * 53) * 2.0 * PI + q * 0.45
                val y = 0.15 + q * (6.0 + 0.32 * radius)
                val a = sin(PI * q) * (0.72 + 0.28 * flash)
                c.point(cos(ang) * rr, y, sin(ang) * rr, 0.14 + 0.20 * noise(i + 9),
                    ink(if (i % 4 == 0) ICE else PEARL, a))
            }
        }
    }

    /** Acts 1–4 full release choreography. */
    fun strike(
        frame: ProceduralFrame,
        worldCenter: Vec3,
        radius: Double,
        yaw: Double,
        tier: Int,
        t: Double,
        terrain: Boolean,
        debris: SealDebris?,
        slamPhase: Double,
        eruptPhase: Double,
        isLocalPreview: Boolean,
    ) {
        val skyY = SealShape.sky(radius)
        val blastR = SealShape.blastRadius(radius)
        val layerCount = SealShape.skyLayerCount(tier)
        val segs = density(112, 72, 48)
        val options = Minecraft.getInstance().options
        val effects = options.screenEffectScale().get()
        val light = if (options.hideLightningFlash().get()) 0.45 else 1.0
        val power = ((radius - SealShape.R_MIN) / (SealShape.R_MAX - SealShape.R_MIN)).coerceIn(0.0, 1.0)

        GlassOptics.cloudSpan(AABB(worldCenter, worldCenter.add(0.0, skyY + 45.0, 0.0)).inflate(blastR * 1.4),
            1.0 - ease((t - SealShape.ERUPT_TICKS - 65.0) / 45.0))

        // =========================================================================
        // ACT 1 & ACT 2 (0 .. 22 ticks): Rapid Upward Unfolding -> 5..8 Alternating
        // Small & Colossal Sky Seals -> Falling Monolith Shattering Every One!
        // =========================================================================
        if (t < SealShape.IMPACT_TICKS) {
            val dropY = SealShape.fallY(skyY, 0.5, t)
            val dropping = t >= SealShape.UNLOCK_TICKS
            val dropU = if (dropping) ((t - SealShape.UNLOCK_TICKS) / SealShape.DROP_TICKS).coerceIn(0.0, 1.0) else 0.0

            var brokenCount = 0
            for (i in 0 until layerCount) if (t >= SealShape.shatterTick(i, layerCount, radius)) brokenCount++
            val energyBoost = 1.0 + 0.22 * brokenCount

            if (!isLocalPreview && effects > 0.01) {
                if (t < 8.5 && light == 1.0) {
                    val tipY = (skyY + 25.0) * ease(t / 5.5)
                    GlassOptics.grasp(45, worldCenter.add(0.0, tipY * 0.65, 0.0), Vec3.ZERO, Vec3.ZERO,
                        t, radius * 1.15, effects * (1.0 - ease((t - 2.0) / 6.5)) * 0.88)
                }
                if (dropping) {
                    GlassOptics.grasp(44, worldCenter.add(0.0, dropY * 0.65, 0.0), Vec3.ZERO, Vec3.ZERO,
                        dropU, 0.65 + 0.35 * power, effects * (0.45 + 0.55 * dropU) * 0.84)
                }
            }

            if (t >= SealShape.UNLOCK_TICKS - 2.0) {
                val emerge = ease((t - (SealShape.UNLOCK_TICKS - 2.0)) / 2.2)
                frame.layer("monolith_body", solid, ProceduralPriority.OUTLINE) { c ->
                    drawMonolithSolid(c, dropY, radius * (0.85 + 0.22 * emerge), yaw + t * 0.10, tier, emerge)
                }
            }

            frame.layer("sky_seals", glow, ProceduralPriority.OUTLINE) { c ->
                drawLockedGroundSeal(c, radius, yaw, 0.65 + 0.35 * dropU, segs, t)

                // === ACT 1: Rapid Upward Seal Unfolding ===
                if (t < 11.5) {
                    val unfoldU = ease(t / 5.8)
                    val unfoldFade = 1.0 - ease((t - 4.5) / 7.0)
                    val topY = (skyY + 40.0) * unfoldU
                    for (k in 0..3) {
                        val ku = ((t - k * 1.1) / 6.2).coerceIn(0.0, 1.0)
                        if (ku <= 0.01) continue
                        val ry = (skyY + 30.0) * ease(ku)
                        val rr = radius * (0.90 + 1.45 * ease(ku).pow(1.1) + 0.14 * k)
                        val ra = (1.0 - ease((ku - 0.55) / 0.45)) * unfoldFade
                        drawRing(c, rr, ry, 0.36 + 0.24 * ra, if (k % 2 == 0) CHAMPAGNE else ICE, WHITE, ra, max(44, segs / 2))
                    }
                    for (i in 0 until SealShape.SPOKE_COUNT) {
                        val a = yaw + i * SealShape.SPOKE_STEP
                        val px = cos(a) * radius
                        val pz = sin(a) * radius
                        val topR = radius * (1.0 + 1.25 * unfoldU)
                        c.line(pt(px, 0.1, pz), pt(cos(a) * topR, topY, sin(a) * topR), 0.28 * unfoldFade,
                            ink(PEARL, 0.84 * unfoldFade), 0.05, ink(CHAMPAGNE, 0.0))
                    }
                    drawGravityBeam(c, topY, 0.1, radius * (0.26 + 0.14 * unfoldU), 0.58 * unfoldFade)
                }

                // === 5..8 Alternating Large & Small Intricate Sky Seals (Intact -> Shattered!) ===
                for (i in 0 until layerCount) {
                    val openTick = 0.8 + i * 0.92
                    if (t < openTick) continue
                    val openU = ease((t - openTick) / 3.2)
                    val ly = SealShape.skyLayerY(i, layerCount, radius)
                    val lr = SealShape.skyLayerRadius(i, layerCount, radius) * (0.24 + 0.76 * openU)
                    val shatterAt = SealShape.shatterTick(i, layerCount, radius)
                    val isLarge = lr >= radius * 1.15
                    val speed = if (isLarge) 0.032 else 0.075 // Small calibration seals spin much faster!
                    val rot = yaw + (if (i % 2 == 0) 1.0 else -1.0) * t * speed

                    if (t < shatterAt) {
                        val nearBoost = if (dropping) exp(-max(0.0, shatterAt - t) * 0.65) else 0.0
                        val tintOuter = if (isLarge) CHAMPAGNE else ICE
                        val alphaL = openU * (0.86 + 0.35 * nearBoost)
                        drawIntricateSkySeal(c, lr, ly, rot, i, isLarge, nearBoost, alphaL, segs)
                    } else {
                        val sAge = t - shatterAt
                        val sFade = 1.0 - ease(sAge / 9.5)
                        if (sFade > 0.01) {
                            val burstR = lr * (1.0 + 0.90 * ease(sAge / 6.0))
                            drawRing(c, burstR, ly, 0.52 * sFade + 0.12, WHITE, CHAMPAGNE, sFade, max(40, segs / 2))
                            if (!isLocalPreview && effects > 0.01 && sAge < 7.5) {
                                val discR = burstR * 1.15
                                GlassOptics.grasp(26, worldCenter.add(0.0, ly, 0.0),
                                    Vec3(discR, 0.0, 0.0), Vec3(0.0, 0.0, discR),
                                    sAge / 7.5, 0.88, effects * sFade * 0.95)
                                if (sAge < 3.5 && light == 1.0) {
                                    GlassOptics.grasp(45, worldCenter.add(0.0, ly, 0.0), Vec3.ZERO, Vec3.ZERO,
                                        sAge * 1.8, lr * 0.75, effects * (1.0 - sAge / 3.5) * 0.72)
                                }
                            }
                            val pieces = density(if (isLarge) 44 else 28, 24, 14)
                            for (p in 0 until pieces) {
                                val aBase = rot + 2.0 * PI * p / pieces
                                val spread = 1.0 + (0.35 + 1.20 * noise(i * 97 + p * 13)) * ease(sAge / 7.5)
                                val drop = (1.5 + 9.0 * noise(i * 41 + p * 29)) * ease(sAge / 8.5)
                                val tilt = (noise(p * 17 + i) - 0.5) * sAge * 0.55
                                val rr = lr * spread
                                val span = (2.0 * PI / pieces) * 0.74
                                val p0 = pt(cos(aBase - span * 0.5) * rr, ly - drop + tilt * 2.0, sin(aBase - span * 0.5) * rr)
                                val p1 = pt(cos(aBase + span * 0.5) * rr, ly - drop - tilt * 2.0, sin(aBase + span * 0.5) * rr)
                                val p2 = pt(cos(aBase) * (rr + 1.6 + 0.05 * lr), ly - drop + 1.1, sin(aBase) * (rr + 1.6 + 0.05 * lr))
                                val col = ink(if (p % 3 == 0) ICE else if (p % 2 == 0) WHITE else CHAMPAGNE, sFade)
                                c.triangle(p0, p1, p2, col, col, ink(AMBER, 0.45 * sFade))
                                c.line(p0, p1, 0.24 * sFade, ink(WHITE, sFade))
                            }
                        }
                    }
                }

                // Falling Monolith Glow & Plasma Entry Cone.
                if (t >= SealShape.UNLOCK_TICKS - 2.0) {
                    val emerge = ease((t - (SealShape.UNLOCK_TICKS - 2.0)) / 2.2)
                    drawMonolithGlow(c, dropY, radius * 1.05, yaw + t * 0.12, tier, 0.75 + 0.25 * dropU, emerge, segs, t)
                    if (dropping) {
                        drawGravityBeam(c, skyY + 65.0, dropY, radius * (0.24 + 0.24 * dropU) * min(1.5, energyBoost * 0.72), 0.85)
                        val coneH = (11.0 + 0.55 * radius) * energyBoost * 0.70
                        val coneSegs = 32
                        for (s in 0 until coneSegs) {
                            val a0 = 2.0 * PI * s / coneSegs
                            val a1 = 2.0 * PI * (s + 1) / coneSegs
                            val rBot = radius * (1.02 + 0.06 * brokenCount)
                            val rTop = rBot * 1.36
                            c.quad(pt(cos(a0) * rBot, dropY - 1.2, sin(a0) * rBot),
                                pt(cos(a1) * rBot, dropY - 1.2, sin(a1) * rBot),
                                pt(cos(a1) * rTop, dropY + coneH, sin(a1) * rTop),
                                pt(cos(a0) * rTop, dropY + coneH, sin(a0) * rTop),
                                ink(WHITE, 0.54 * dropU), ink(WHITE, 0.54 * dropU),
                                ink(ICE, 0.0), ink(ICE, 0.0))
                        }
                    }
                }
            }
            return
        }

        // =========================================================================
        // ACT 3 (22 .. 38 ticks): Deceptive Calm on the Surface! Only a narrow deep
        // shaft at center while subterranean pressure silently spreads across 2R!
        // =========================================================================
        val sinceImpact = t - SealShape.IMPACT_TICKS
        if (t < SealShape.ERUPT_TICKS) {
            val quakeU = (sinceImpact / SealShape.QUAKE_TICKS).coerceIn(0.0, 1.0)
            val smallR = SealShape.initialRadius(radius)
            val implosion = ((sinceImpact - (SealShape.QUAKE_TICKS - 3.0)) / 3.0).coerceIn(0.0, 1.0)

            if (!isLocalPreview && effects > 0.01) {
                if (slamPhase in 0.0..1.0 && light == 1.0) {
                    val impAlpha = (1.0 - ease((slamPhase - 0.30) / 0.70)) * effects
                    GlassOptics.grasp(40, worldCenter.add(0.0, 1.5, 0.0), Vec3.ZERO, Vec3.ZERO,
                        slamPhase, power, impAlpha, spin = 0.0)
                }
                // Subtle hairline subterranean veins glowing beneath the outwardly intact 2R terrain! (spin = 5.0 -> quake mode)
                GlassOptics.grasp(41, worldCenter, Vec3.ZERO, Vec3.ZERO, quakeU, blastR,
                    effects * (0.45 + 0.55 * quakeU), spin = 5.0)
                if (implosion > 0.01) {
                    GlassOptics.grasp(44, worldCenter.add(0.0, 2.0, 0.0), Vec3.ZERO, Vec3.ZERO,
                        implosion, 1.35, effects * implosion * 0.95)
                }
                if (sinceImpact < 8.0 && light == 1.0) {
                    GlassOptics.grasp(45, worldCenter.add(0.0, 2.5, 0.0), Vec3.ZERO, Vec3.ZERO,
                        sinceImpact * 1.4, smallR * 2.2, effects * (1.0 - sinceImpact / 8.0) * 0.82)
                }
            }

            if (debris != null) {
                val dScale = density(100, 58, 28) / 100.0
                frame.layer("fissures", solid, ProceduralPriority.OUTLINE) { c -> debris.fissures(c, sinceImpact, dScale) }
            }

            frame.layer("quake_glow", glow, ProceduralPriority.OUTLINE) { g ->
                // Blazing wound at the narrow initial shaft + quiet creeping shock rings across 2R!
                drawRing(g, smallR, 0.25, 0.32, WHITE, CHAMPAGNE, 0.95, max(32, segs / 2))
                drawGravityBeam(g, 20.0 + 0.85 * radius * (1.0 - implosion * 0.65), -6.0,
                    smallR * (0.26 + 0.30 * quakeU) * (1.0 - 0.58 * implosion), 0.70 + 0.30 * quakeU)
                for (k in 0..2) {
                    val pu = ((quakeU * 2.0 - k * 0.33) % 1.0 + 1.0) % 1.0
                    val pr = smallR + (blastR - smallR) * pu
                    drawRing(g, pr, 0.28, 0.22 + 0.20 * quakeU,
                        if (k == 0) WHITE else CHAMPAGNE, PEARL, (1.0 - pu) * (0.35 + 0.55 * quakeU), segs)
                }
                // Faint high-pressure white-gold light bleeding upward from hairline cracks across 2R.
                val leaks = density(48, 26, 12)
                for (i in 1..leaks) {
                    val u = (i.toDouble() / leaks).pow(0.62)
                    val a = i * 2.399963 + yaw
                    val rr = smallR + (blastR - smallR) * u
                    val local = ((quakeU * 1.25 - u) / 0.35).coerceIn(0.0, 1.0)
                    if (local <= 0.05) continue
                    val h = (2.2 + 0.22 * radius) * local * (0.45 + 0.85 * noise(i * 23)) * (1.0 - 0.65 * implosion)
                    val px = cos(a) * rr
                    val pz = sin(a) * rr
                    g.line(pt(px, 0.05, pz), pt(px, h, pz), 0.14 * local, ink(WHITE, 0.88 * local), 0.0, ink(CHAMPAGNE, 0.0))
                }
                // Breathless vacuum suction right before tick 38!
                if (implosion > 0.02) {
                    val suckCount = density(110, 56, 26)
                    for (i in 1..suckCount) {
                        val a = noise(i * 41) * 2.0 * PI
                        val rr = blastR * (0.20 + 0.85 * noise(i * 19)) * (1.0 - 0.84 * implosion)
                        val yy = 1.5 + 14.0 * noise(i * 73) * (1.0 - 0.80 * implosion)
                        g.line(pt(cos(a) * rr * 1.4, yy * 1.3, sin(a) * rr * 1.4),
                            pt(cos(a) * rr * 0.35, yy * 0.35, sin(a) * rr * 0.35),
                            0.22, ink(if (i % 4 == 0) ICE else WHITE, implosion), 0.02, ink(CHAMPAGNE, 0.0))
                    }
                }
            }
            return
        }

        // =========================================================================
        // ACT 4 (38+ ticks): INSIDE-OUT SEISMIC VIBRATION PEELING WAVE ACROSS 2R!!
        // =========================================================================
        val after = t - SealShape.ERUPT_TICKS
        val waveDur = SealShape.waveDuration(radius)
        val frontR = SealShape.waveFront(after, radius)
        val overshootR = if (after <= waveDur) frontR else blastR * (1.06 + 0.55 * ((after - waveDur) / 22.0).coerceIn(0.0, 1.0))
        val waveRatio = (overshootR / blastR).coerceIn(0.03, 1.62)
        val waveFade = 1.0 - ease((after - waveDur) / 10.0)
        val afterheat = 1.0 - ease((after - 150.0) / 110.0) // 13s abyssal crater glow
        val shockFlash = 1.0 - ease(after / 18.0)

        // High-craft optical & 3D volumetric shaders locked 1:1 onto the advancing seismic wave front!
        if (!isLocalPreview && effects > 0.01) {
            if (eruptPhase in 0.0..1.0 && light == 1.0) {
                val impAlpha = (1.0 - ease((eruptPhase - 0.34) / 0.66)) * effects
                GlassOptics.grasp(40, worldCenter.add(0.0, 2.0, 0.0), Vec3.ZERO, Vec3.ZERO,
                    eruptPhase, power, impAlpha, spin = 2.0)
            }
            // Mode 46: 64-step folded plasma veil + nuclear Wilson condensation collar at core!
            if (after < 68.0) {
                GlassOptics.grasp(46, worldCenter, Vec3.ZERO, Vec3.ZERO, after, blastR * 0.72,
                    effects * (0.62 + 0.38 * light) * (1.0 - ease((after - 30.0) / 38.0)))
            }
            // Mode 41: World-space daylight flash + 5-tap nuclear shadows + advancing ground vibration ripples!
            if (after < 68.0) {
                GlassOptics.grasp(41, worldCenter, Vec3.ZERO, Vec3.ZERO, after, blastR,
                    effects * (0.58 + 0.42 * light) * (1.0 - ease((after - 36.0) / 32.0)), spin = waveRatio)
            }
            // Mode 42: Twin-shell supersonic atmospheric refraction wave locked to frontR!
            if (after < waveDur + 20.0) {
                GlassOptics.grasp(42, worldCenter.add(0.0, 2.0, 0.0), Vec3.ZERO, Vec3.ZERO, after, blastR,
                    effects * (1.0 - ease((after - waveDur * 0.65) / (waveDur * 0.35 + 20.0))), spin = waveRatio)
            }
            // Mode 43: 3D raymarched rolling dust/condensation surge wall hugging right behind the peeling lip!
            if (after in 0.5..(waveDur + 32.0)) {
                val mistEnv = ease((after - 0.5) / 3.0) * (1.0 - ease((after - waveDur * 0.85) / 32.0))
                GlassOptics.grasp(43, worldCenter, Vec3.ZERO, Vec3.ZERO, after, blastR,
                    effects * mistEnv * 0.86, spin = (frontR / blastR).coerceIn(0.06, 1.18))
            }
            // Mode 45: Refined anamorphic celestial diffraction flare at the core!
            if (after < 28.0 && light == 1.0) {
                GlassOptics.grasp(45, worldCenter.add(0.0, radius * 0.40, 0.0), Vec3.ZERO, Vec3.ZERO, after, blastR * 0.88,
                    effects * (1.0 - ease((after - 4.0) / 24.0)))
            }
        }

        // Peeling tectonic crust slabs + wave-crest sparks + low rolling dust collar!
        if (debris != null) {
            val dScale = density(100, 58, 28) / 100.0
            frame.layer("fissures", solid, ProceduralPriority.OUTLINE) { c -> debris.fissures(c, sinceImpact, dScale) }
            frame.layer("boulders", solid, ProceduralPriority.DETAIL) { c -> debris.boulders(c, after, dScale) }
            frame.layer("sparks", glow, ProceduralPriority.DETAIL) { c -> debris.sparks(c, after, dScale) }
            frame.layer("plumes", alpha, ProceduralPriority.DETAIL) { c -> debris.plumes(c, after, dScale) }
        }

        // Inside-out seismic peeling wave curtain + harmonic vibration rings + progressively revealed abyssal runes!
        if (afterheat > 0.005 || waveFade > 0.005) {
            frame.layer("afterglow", glow, ProceduralPriority.OUTLINE) { c ->
                val intensity = 0.90 * afterheat + 0.55 * shockFlash
                val eyeD = if (terrain) -SealShape.depth(0.0, 0.0, radius, yaw).toDouble() + 0.35 else 0.22
                val ringD = if (terrain) -SealShape.depth(radius * SealShape.RING_RATIO * cos(yaw),
                    radius * SealShape.RING_RATIO * sin(yaw), radius, yaw).toDouble() + 0.35 else 0.22
                val rimD = if (terrain) -SealShape.depth(radius * 0.98 * cos(yaw),
                    radius * 0.98 * sin(yaw), radius, yaw).toDouble() + 0.35 else 0.22

                // Inscribed abyssal crater runes unveil progressively as the peeling wave uncovers each ring!
                val eyeReveal = ease(frontR / max(2.0, radius * SealShape.EYE_RATIO))
                val ringReveal = ease((frontR - radius * SealShape.RING_RATIO * 0.85) / max(3.0, radius * 0.20))
                val rimReveal = ease((frontR - radius * 0.88) / max(3.0, radius * 0.20))
                val blastRimReveal = ease((frontR - blastR * 0.92) / max(4.0, radius * 0.25))

                if (eyeReveal > 0.01) {
                    drawRing(c, radius * SealShape.EYE_RATIO, eyeD, 0.44 + 0.40 * shockFlash, ICE, WHITE, intensity * 1.25 * eyeReveal, max(28, segs / 2))
                }
                if (ringReveal > 0.01) {
                    drawRing(c, radius * SealShape.RING_RATIO, ringD, 0.38 + 0.34 * shockFlash, CHAMPAGNE, WHITE, intensity * 1.10 * ringReveal, segs)
                }
                if (rimReveal > 0.01) {
                    drawRing(c, radius, rimD, 0.30 + 0.38 * shockFlash, CHAMPAGNE, WHITE, intensity * rimReveal, segs)
                }
                if (blastRimReveal > 0.01) {
                    drawRing(c, blastR, 0.45, 0.26 + 0.30 * shockFlash, ICE, PEARL, intensity * 0.72 * blastRimReveal, segs)
                }

                // Spokes trace outward directly behind the advancing peeling front!
                val maxSpokeR = min(radius * SealShape.SPOKE_MAX_RATIO, frontR)
                if (maxSpokeR > radius * SealShape.SPOKE_MIN_RATIO + 0.5) {
                    for (i in 0 until SealShape.SPOKE_COUNT) {
                        val ang = yaw + i * SealShape.SPOKE_STEP
                        val steps = 16
                        var prev = pt(cos(ang) * radius * SealShape.SPOKE_MIN_RATIO, eyeD, sin(ang) * radius * SealShape.SPOKE_MIN_RATIO)
                        for (s in 1..steps) {
                            val rr = radius * SealShape.SPOKE_MIN_RATIO + (maxSpokeR - radius * SealShape.SPOKE_MIN_RATIO) * s / steps
                            val px = cos(ang) * rr
                            val pz = sin(ang) * rr
                            val py = if (terrain) -SealShape.depth(px, pz, radius, yaw).toDouble() + 0.40 else 0.24
                            val next = pt(px, py, pz)
                            c.line(prev, next, 0.44 + 0.32 * shockFlash, ink(CHAMPAGNE, 0.58 * intensity))
                            c.line(prev, next, 0.16 + 0.16 * shockFlash, ink(WHITE, 0.94 * intensity))
                            prev = next
                        }
                    }
                }

                // === COLOSSAL INSIDE-OUT SEISMIC VIBRATION PEELING WAVE FRONT ===
                if (waveFade > 0.01 && frontR > 1.0) {
                    val pulse = 0.78 + 0.22 * sin(after * 2.8)
                    val crestH = (2.6 + 0.11 * radius) * (0.75 + 0.25 * waveFade)
                    val flareOut = 2.4 + 0.10 * radius

                    // 1) Outward-flaring tilted peeling shock-curtain right at frontR (literally peels terrain open!)
                    val finSegs = density(64, 40, 24)
                    val baseCol = ink(WHITE, 0.90 * waveFade)
                    val midCol = ink(CHAMPAGNE, 0.58 * waveFade * pulse)
                    val tipCol = ink(ICE, 0.0)
                    for (k in 0 until finSegs) {
                        val a0 = k * 2.0 * PI / finSegs + yaw
                        val a1 = (k + 1) * 2.0 * PI / finSegs + yaw
                        val wobble = 1.0 + 0.26 * sin(a0 * 7.0 - after * 0.9) + 0.16 * cos(a0 * 13.0 + after * 1.4)
                        val h0 = crestH * wobble
                        val h1 = crestH * (1.0 + 0.26 * sin(a1 * 7.0 - after * 0.9) + 0.16 * cos(a1 * 13.0 + after * 1.4))
                        val b0 = pt(cos(a0) * frontR, 0.15, sin(a0) * frontR)
                        val b1 = pt(cos(a1) * frontR, 0.15, sin(a1) * frontR)
                        val t0 = pt(cos(a0) * (frontR + flareOut * 0.75), h0, sin(a0) * (frontR + flareOut * 0.75))
                        val t1 = pt(cos(a1) * (frontR + flareOut * 0.75), h1, sin(a1) * (frontR + flareOut * 0.75))
                        c.triangle(b0, b1, t1, baseCol, baseCol, tipCol)
                        c.triangle(b0, t1, t0, baseCol, tipCol, tipCol)
                        // Sharp inner-edge bright tear ridge
                        c.line(b0, pt(cos(a0) * (frontR + flareOut * 0.35), h0 * 0.48, sin(a0) * (frontR + flareOut * 0.35)),
                            0.14 + 0.08 * pulse, midCol, 0.0, tipCol)
                    }

                    // 2) Multi-crest harmonic seismic vibration rings (leading tremor + main blade + 2 trailing ripples)!
                    drawRing(c, frontR, 0.45, 0.62 * waveFade + 0.16, WHITE, CHAMPAGNE, waveFade, segs)
                    drawRing(c, frontR + 2.6, 0.22, 0.22 * waveFade * pulse, ICE, WHITE, 0.72 * waveFade * pulse, segs)
                    if (frontR > 5.0) {
                        val trail1 = frontR - 4.2
                        val p1 = 0.65 + 0.35 * sin(after * 3.4 + 1.2)
                        drawRing(c, trail1, 0.95, 0.36 * waveFade * p1, CHAMPAGNE, WHITE, 0.80 * waveFade * p1, segs)
                    }
                    if (frontR > 10.5) {
                        val trail2 = frontR - 9.2
                        val p2 = 0.60 + 0.40 * sin(after * 3.4 + 2.6)
                        drawRing(c, trail2, 1.65, 0.24 * waveFade * p2, ICE, PEARL, 0.56 * waveFade * p2, max(44, segs / 2))
                    }

                    // 3) Low radial wave-skimming ionized filaments peeling off the wave crest!
                    val strandCount = density(48, 28, 14)
                    for (i in 0 until strandCount) {
                        val id = i * 67 + 313
                        val seed = noise(id)
                        val a = 2.0 * PI * seed + sin(after * 0.12 + i) * 0.04
                        val r0 = max(1.5, frontR - 5.5 - 6.0 * noise(id + 1))
                        val r1 = frontR + 2.8 + 4.5 * noise(id + 2)
                        val hPeak = crestH * (0.55 + 0.95 * noise(id + 3))
                        val tint = if (i % 4 == 0) ICE else CHAMPAGNE
                        var p = pt(cos(a) * r0, 0.35, sin(a) * r0)
                        for (j in 1..4) {
                            val f = j / 4.0
                            val rr = r0 + (r1 - r0) * f
                            val yy = 0.35 + hPeak * sin(f * PI * 0.85)
                            val next = pt(cos(a) * rr, yy, sin(a) * rr)
                            val w = (0.11 + 0.005 * radius) * (1.0 - f * 0.45) * waveFade
                            c.line(p, next, w * 2.8, ink(tint, 0.38 * waveFade))
                            c.line(p, next, w, ink(WHITE, 0.85 * waveFade))
                            p = next
                        }
                    }
                }

                // Abyssal ascending pillar from the central Eye.
                val eyeBeamAlpha = 0.65 * shockFlash + 0.16 * afterheat
                if (eyeBeamAlpha > 0.01) {
                    drawGravityBeam(c, skyY * (0.75 + 0.75 * shockFlash), eyeD,
                        radius * (0.14 + 0.30 * shockFlash), eyeBeamAlpha)
                }
            }
        }

        // Restrained drifting starlight dust rising slowly out of the peeled crater wake (no wild sky clutter).
        if (after < 160.0) {
            frame.layer("ascension", glow, ProceduralPriority.DETAIL) { c ->
                val embers = density(320, 160, 72)
                for (i in 1..embers) {
                    val rr = blastR * (0.04 + 1.02 * noise(i * 41))
                    val arrival = SealShape.waveArrival(rr, radius)
                    val age = after - arrival
                    val life = 52.0 + 78.0 * noise(i * 29)
                    val u = age / life
                    if (u !in 0.0..1.0) continue
                    val ang = i * 2.399963 + u * (0.28 + 0.42 * noise(i + 7))
                    val py = 0.4 + u * (14.0 + 0.72 * radius + 18.0 * noise(i * 59))
                    val flicker = 0.60 + 0.40 * sin(after * 0.32 + i * 3.1)
                    val alphaE = ease(u / 0.10) * (1.0 - ease((u - 0.25) / 0.75)) * flicker
                    val col = if (i % 5 == 0) ICE else if (i % 2 == 0) WHITE else CHAMPAGNE
                    val px = cos(ang) * rr
                    val pz = sin(ang) * rr
                    val tailY = max(0.1, py - (0.45 + 1.10 * noise(i * 17)) * (1.0 - u * 0.5))
                    c.line(pt(px, py, pz), pt(px, tailY, pz), 0.07 + 0.10 * noise(i * 71),
                        ink(col, alphaE), 0.0, ink(col, 0.0))
                }
            }
        }
    }

    /** Intricate distinct geometry for each alternating small & colossal unfolded aerial seal. */
    private fun drawIntricateSkySeal(
        c: ProceduralCanvas,
        lr: Double,
        ly: Double,
        rot: Double,
        index: Int,
        isLarge: Boolean,
        nearBoost: Double,
        alphaL: Double,
        segs: Int,
    ) {
        val tintOuter = if (isLarge) CHAMPAGNE else ICE
        val ringSegs = max(36, if (isLarge) segs * 2 / 3 else segs / 2)
        drawRing(c, lr, ly, (if (isLarge) 0.36 else 0.24) + 0.26 * nearBoost, tintOuter, WHITE, alphaL, ringSegs)
        drawRing(c, lr * 0.88, ly, 0.16 + 0.14 * nearBoost, CHAMPAGNE, PEARL, alphaL * 0.85, ringSegs)
        drawDashedRing(c, lr * 0.72, ly, 0.14 + 0.10 * nearBoost, ICE, WHITE, alphaL * 0.82,
            if (isLarge) 24 else 12, 0.52, -rot * 1.4)
        when (index % 4) {
            0 -> {
                // Fast small calibration hexagram + inner diamond.
                drawPolygon(c, lr * 0.94, ly, 3, rot, 0.16, ICE, WHITE, alphaL * 0.92)
                drawPolygon(c, lr * 0.94, ly, 3, rot + PI / 3.0, 0.16, CHAMPAGNE, PEARL, alphaL * 0.92)
                drawPolygon(c, lr * 0.52, ly, 4, -rot * 1.5, 0.12, WHITE, ICE, alphaL * 0.88)
            }
            1 -> {
                // Colossal 12-point dodecagram + 8 satellite sub-seals!
                for (s in 0..2) drawPolygon(c, lr * 0.94, ly, 4, rot + s * (PI / 6.0), 0.18 + 0.10 * nearBoost,
                    if (s == 0) ICE else CHAMPAGNE, PEARL, alphaL * 0.86)
                for (k in 0 until 8) {
                    val a = rot + k * (PI / 4.0)
                    drawSubSeal(c, cos(a) * lr * 0.88, ly, sin(a) * lr * 0.88, lr * 0.095, -rot * 2.0 + k, alphaL * 0.88, k % 2 == 0)
                }
            }
            2 -> {
                // Star chord octagram + dense precision ticks.
                drawStarChord(c, lr * 0.92, ly, 8, 3, rot, 0.15, CHAMPAGNE, WHITE, alphaL * 0.90)
                drawPolygon(c, lr * 0.62, ly, 8, -rot, 0.12, ICE, PEARL, alphaL * 0.84)
                for (k in 0 until 32) {
                    val a = rot + 2.0 * PI * k / 32.0
                    c.line(pt(cos(a) * lr * 0.90, ly, sin(a) * lr * 0.90),
                        pt(cos(a) * lr * 1.06, ly, sin(a) * lr * 1.06), 0.11, ink(PEARL, 0.84 * alphaL))
                }
            }
            else -> {
                // Colossal sovereign 16-petal lotus sky crown!
                drawSpokes(c, lr * 0.96, ly, rot, 0.18 + 0.12 * nearBoost, CHAMPAGNE, WHITE, alphaL * 0.82)
                for (k in 0 until 16) {
                    val a = rot + 2.0 * PI * k / 16.0
                    val aMid = a + PI / 16.0
                    val aEnd = a + PI / 8.0
                    c.line(pt(cos(a) * lr * 0.92, ly, sin(a) * lr * 0.92),
                        pt(cos(aMid) * lr * 1.12, ly, sin(aMid) * lr * 1.12), 0.16, ink(WHITE, 0.88 * alphaL))
                    c.line(pt(cos(aMid) * lr * 1.12, ly, sin(aMid) * lr * 1.12),
                        pt(cos(aEnd) * lr * 0.92, ly, sin(aEnd) * lr * 0.92), 0.16, ink(CHAMPAGNE, 0.85 * alphaL))
                }
            }
        }
        // Subtle descending celestial veil on large rings so the firmament feels like it is falling!
        if (isLarge) {
            val veilH = 5.5 + 0.11 * lr
            val vSegs = 28
            for (s in 0 until vSegs) {
                val a0 = 2.0 * PI * s / vSegs + rot
                val a1 = 2.0 * PI * (s + 1) / vSegs + rot
                c.quad(pt(cos(a0) * lr, ly, sin(a0) * lr), pt(cos(a1) * lr, ly, sin(a1) * lr),
                    pt(cos(a1) * lr * 0.94, ly - veilH, sin(a1) * lr * 0.94), pt(cos(a0) * lr * 0.94, ly - veilH, sin(a0) * lr * 0.94),
                    ink(tintOuter, 0.16 * alphaL), ink(tintOuter, 0.16 * alphaL), ink(CHAMPAGNE, 0.0), ink(CHAMPAGNE, 0.0))
            }
        }
    }

    /** Independent rotating miniature satellite magic circle (twin rings + inscribed diamond + cross). */
    private fun drawSubSeal(
        c: ProceduralCanvas,
        cx: Double,
        y: Double,
        cz: Double,
        r: Double,
        rot: Double,
        alpha: Double,
        icy: Boolean,
    ) {
        if (alpha <= 0.01 || r <= 0.08) return
        val tint = if (icy) ICE else CHAMPAGNE
        val cOut = ink(tint, 0.45 * alpha)
        val cCore = ink(WHITE, 0.90 * alpha)
        val sides = 16
        var prev = pt(cx + r, y, cz)
        for (i in 1..sides) {
            val a = 2.0 * PI * i / sides
            val next = pt(cx + cos(a) * r, y, cz + sin(a) * r)
            c.line(prev, next, 0.09, cOut)
            c.line(prev, next, 0.045, cCore)
            prev = next
        }
        // Inscribed rotating diamond + cross needle inside the satellite ring.
        for (i in 0 until 4) {
            val a0 = rot + i * (PI / 2.0)
            val a1 = rot + (i + 1) * (PI / 2.0)
            c.line(pt(cx + cos(a0) * r * 0.88, y, cz + sin(a0) * r * 0.88),
                pt(cx + cos(a1) * r * 0.88, y, cz + sin(a1) * r * 0.88), 0.055, cCore)
            if (i < 2) {
                c.line(pt(cx + cos(a0) * r * 1.18, y, cz + sin(a0) * r * 1.18),
                    pt(cx - cos(a0) * r * 1.18, y, cz - sin(a0) * r * 1.18), 0.04, ink(tint, 0.78 * alpha))
            }
        }
    }

    private fun drawLockedGroundSeal(c: ProceduralCanvas, radius: Double, yaw: Double, flash: Double, segs: Int, age: Double) {
        val power = 0.95 + 0.25 * flash
        drawRing(c, radius, 0.16, 0.20 + 0.12 * flash, CHAMPAGNE, WHITE, power, segs)
        drawRing(c, radius * SealShape.RING_RATIO, 0.15, 0.16 + 0.10 * flash, CHAMPAGNE, PEARL, power * 0.92, segs)
        drawRing(c, radius * SealShape.EYE_RATIO, 0.18, 0.18 + 0.12 * flash, ICE, WHITE, power, max(24, segs / 2))
        drawSpokes(c, radius, 0.17, yaw, 0.16 + 0.10 * flash, CHAMPAGNE, PEARL, power * 0.92)
        drawStarChord(c, radius * 0.94, 0.16, 8, 3, yaw - age * 0.025, 0.11, ICE, PEARL, power * 0.80)
    }

    private fun drawMonolithSolid(c: ProceduralCanvas, y: Double, radius: Double, yaw: Double, tier: Int, alphaScale: Double) {
        val thickness = max(2.4, radius * 0.14)
        val yTop = y + thickness
        val yBot = y
        val darkCol = ink(OBSIDIAN, 0.95 * alphaScale)
        val slateCol = ink(SLATE, 0.92 * alphaScale)
        val goldEdge = ink(blend(OBSIDIAN, CHAMPAGNE, 0.50), 0.96 * alphaScale)

        for (layer in 0..1) {
            val layerR = radius * (if (layer == 0) 0.98 else 0.78)
            val rot = yaw * (if (layer == 0) 1.0 else -1.35) + layer * (PI / 8.0)
            val lyBot = yBot + layer * thickness * 0.55
            val lyTop = yTop + layer * thickness * 0.75
            val centerBot = pt(0.0, lyBot - thickness * 0.34, 0.0)
            val centerTop = pt(0.0, lyTop + thickness * 0.22, 0.0)
            for (i in 0 until 8) {
                val a0 = rot + i * (PI / 4.0)
                val a1 = rot + (i + 1) * (PI / 4.0)
                val b0 = pt(cos(a0) * layerR, lyBot, sin(a0) * layerR)
                val b1 = pt(cos(a1) * layerR, lyBot, sin(a1) * layerR)
                val t0 = pt(cos(a0) * layerR * 0.94, lyTop, sin(a0) * layerR * 0.94)
                val t1 = pt(cos(a1) * layerR * 0.94, lyTop, sin(a1) * layerR * 0.94)
                c.triangle(centerBot, b1, b0, darkCol, slateCol, slateCol)
                c.triangle(centerTop, t0, t1, slateCol, darkCol, darkCol)
                c.quad(b0, b1, t1, t0, goldEdge, goldEdge, darkCol, darkCol)
            }
        }
        for (t in 1..tier) {
            val ringR = radius * (0.98 + 0.10 * t)
            val rot = yaw * (if (t % 2 == 0) -1.1 else 1.1) + t * (PI / 8.0)
            val obH = (3.8 + 0.16 * radius) * (0.75 + 0.18 * t)
            val obW = max(0.45, radius * 0.034)
            val obY = y + (t - 1) * 1.4
            for (i in 0 until 8) {
                val a = rot + i * (PI / 4.0)
                val cx = cos(a) * ringR
                val cz = sin(a) * ringR
                val tx = -sin(a) * obW
                val tz = cos(a) * obW
                val p0 = pt(cx - tx, obY - obH * 0.45, cz - tz)
                val p1 = pt(cx + tx, obY - obH * 0.45, cz + tz)
                val p2 = pt(cx + tx * 0.55, obY + obH * 0.55, cz + tz * 0.55)
                val p3 = pt(cx - tx * 0.55, obY + obH * 0.55, cz - tz * 0.55)
                val tip = pt(cx, obY - obH * 0.82, cz)
                c.quad(p0, p1, p2, p3, darkCol, darkCol, slateCol, slateCol)
                c.triangle(p0, p1, tip, goldEdge, goldEdge, ink(CHAMPAGNE, alphaScale))
            }
        }
    }

    private fun drawMonolithGlow(
        c: ProceduralCanvas,
        y: Double,
        radius: Double,
        yaw: Double,
        tier: Int,
        flash: Double,
        alphaScale: Double,
        segs: Int,
        age: Double,
    ) {
        val power = alphaScale * (0.94 + 0.30 * flash)
        drawRing(c, radius * 1.05, y - 0.15, 0.44 + 0.26 * flash, CHAMPAGNE, WHITE, power, segs)
        for (t in 1..tier) {
            val scale = when (t) { 1 -> 0.16; 2 -> 0.44; 3 -> 0.68; else -> 0.90 }
            drawRing(c, radius * scale, y - 0.22 + (t - 1) * 0.42, 0.34 + 0.22 * flash,
                if (t == 1) ICE else CHAMPAGNE, WHITE, power, max(32, segs / 2))
        }
        drawPolygon(c, radius * 0.94, y - 0.26, 4, yaw, 0.24 + 0.14 * flash, CHAMPAGNE, WHITE, power)
        drawPolygon(c, radius * 0.94, y - 0.26, 4, -yaw + PI / 4.0, 0.24 + 0.14 * flash, ICE, WHITE, power)
        drawSpokes(c, radius * 0.98, y - 0.22, yaw, 0.24 + 0.16 * flash, CHAMPAGNE, PEARL, 0.90 * power)
        val eyeR = radius * 0.20 * (1.0 + 0.14 * sin(age * 0.36))
        val centerPt = pt(0.0, y - 0.65, 0.0)
        var prev = pt(eyeR, y - 0.35, 0.0)
        val cIn = ink(WHITE, 0.95 * alphaScale)
        val cOut = ink(CHAMPAGNE, 0.0)
        for (i in 1..24) {
            val a = 2.0 * PI * i / 24.0
            val next = pt(cos(a) * eyeR, y - 0.35, sin(a) * eyeR)
            c.triangle(centerPt, prev, next, cIn, cOut, cOut)
            prev = next
        }
    }

    private fun drawTremblingStones(c: ProceduralCanvas, radius: Double, age: Double, charge: Double, count: Int) {
        if (charge < 0.08) return
        val rockCol = ink(0x4c4a52, 0.92)
        val litCol = ink(0xe5c488, 0.85)
        for (i in 1..count) {
            val ang = noise(i * 67) * 2.0 * PI
            val rr = radius * (0.16 + 0.95 * noise(i * 23))
            val hover = (0.15 + 2.6 * charge * noise(i * 41)) * (0.5 + 0.5 * sin(age * (0.28 + 0.22 * noise(i)) + i))
            val sc = (0.18 + 0.36 * noise(i * 83)) * (0.5 + 0.5 * charge)
            val px = cos(ang) * rr
            val pz = sin(ang) * rr
            c.triangle(pt(px - sc, hover, pz), pt(px + sc, hover + sc * 0.3, pz + sc * 0.5),
                pt(px, hover + sc * 1.1, pz - sc * 0.4), rockCol, rockCol, litCol)
        }
    }

    private fun drawGravityBeam(c: ProceduralCanvas, yTop: Double, yBot: Double, radius: Double, alphaScale: Double) {
        if (alphaScale <= 0.005 || yTop <= yBot) return
        val sides = 20
        val core = ink(WHITE, 0.46 * alphaScale)
        val outer = ink(CHAMPAGNE, 0.22 * alphaScale)
        val clear = ink(CHAMPAGNE, 0.0)
        for (i in 0 until sides) {
            val a0 = 2.0 * PI * i / sides
            val a1 = 2.0 * PI * (i + 1) / sides
            val c0 = cos(a0) * radius
            val s0 = sin(a0) * radius
            val c1 = cos(a1) * radius
            val s1 = sin(a1) * radius
            c.quad(pt(c0, yBot, s0), pt(c1, yBot, s1), pt(c1, yTop, s1), pt(c0, yTop, s0), outer, outer, clear, clear)
            c.quad(pt(c0 * 0.40, yBot, s0 * 0.40), pt(c1 * 0.40, yBot, s1 * 0.40),
                pt(c1 * 0.40, yTop, s1 * 0.40), pt(c0 * 0.40, yTop, s0 * 0.40), core, core, clear, clear)
        }
    }

    private fun drawArcRing(
        c: ProceduralCanvas,
        radius: Double,
        y: Double,
        width: Double,
        outerTint: Int,
        coreTint: Int,
        alpha: Double,
        segs: Int,
        coverage: Double,
        startAngle: Double,
    ) {
        val frac = coverage.coerceIn(0.0, 1.0)
        if (alpha <= 0.001 || radius <= 0.05 || frac <= 0.005) return
        val count = max(2, (segs * frac).toInt())
        val total = 2.0 * PI * frac
        var prev = pt(cos(startAngle) * radius, y, sin(startAngle) * radius)
        val cOuter = ink(outerTint, 0.44 * alpha)
        val cCore = ink(coreTint, 0.94 * alpha)
        for (i in 1..count) {
            val a = startAngle + total * i / count
            val next = pt(cos(a) * radius, y, sin(a) * radius)
            c.line(prev, next, width * 2.2, cOuter)
            c.line(prev, next, width, cCore)
            prev = next
        }
        if (frac < 0.99) c.point(prev.x, prev.y, prev.z, width * 3.4, ink(WHITE, alpha))
    }

    private fun drawDashedRing(
        c: ProceduralCanvas,
        radius: Double,
        y: Double,
        width: Double,
        outerTint: Int,
        coreTint: Int,
        alpha: Double,
        dashes: Int,
        duty: Double,
        startAngle: Double,
    ) {
        if (alpha <= 0.001 || radius <= 0.05 || dashes <= 0) return
        val step = 2.0 * PI / dashes
        val arc = step * duty.coerceIn(0.1, 0.9)
        val cOuter = ink(outerTint, 0.40 * alpha)
        val cCore = ink(coreTint, 0.88 * alpha)
        for (i in 0 until dashes) {
            val a0 = startAngle + i * step
            val aMid = a0 + arc * 0.5
            val a1 = a0 + arc
            val p0 = pt(cos(a0) * radius, y, sin(a0) * radius)
            val pm = pt(cos(aMid) * radius, y, sin(aMid) * radius)
            val p1 = pt(cos(a1) * radius, y, sin(a1) * radius)
            c.line(p0, pm, width * 2.0, cOuter)
            c.line(pm, p1, width * 2.0, cOuter)
            c.line(p0, pm, width, cCore)
            c.line(pm, p1, width, cCore)
        }
    }

    private fun drawRing(
        c: ProceduralCanvas,
        radius: Double,
        y: Double,
        width: Double,
        outerTint: Int,
        coreTint: Int,
        alpha: Double,
        segs: Int,
    ) = drawArcRing(c, radius, y, width, outerTint, coreTint, alpha, segs, 1.0, 0.0)

    private fun drawPolygon(
        c: ProceduralCanvas,
        radius: Double,
        y: Double,
        sides: Int,
        rot: Double,
        width: Double,
        outerTint: Int,
        coreTint: Int,
        alpha: Double,
    ) {
        if (alpha <= 0.001 || sides < 3) return
        val cOuter = ink(outerTint, 0.40 * alpha)
        val cCore = ink(coreTint, 0.90 * alpha)
        for (i in 0 until sides) {
            val a0 = rot + 2.0 * PI * i / sides
            val a1 = rot + 2.0 * PI * (i + 1) / sides
            val p0 = pt(cos(a0) * radius, y, sin(a0) * radius)
            val p1 = pt(cos(a1) * radius, y, sin(a1) * radius)
            c.line(p0, p1, width * 2.1, cOuter)
            c.line(p0, p1, width, cCore)
        }
    }

    /** Star-polygon chord network (e.g. {8/3} octagram web connecting every `step`-th vertex). */
    private fun drawStarChord(
        c: ProceduralCanvas,
        radius: Double,
        y: Double,
        vertices: Int,
        step: Int,
        rot: Double,
        width: Double,
        outerTint: Int,
        coreTint: Int,
        alpha: Double,
    ) {
        if (alpha <= 0.001 || vertices < 5) return
        val cOuter = ink(outerTint, 0.36 * alpha)
        val cCore = ink(coreTint, 0.84 * alpha)
        for (i in 0 until vertices) {
            val a0 = rot + 2.0 * PI * i / vertices
            val a1 = rot + 2.0 * PI * ((i + step) % vertices) / vertices
            val p0 = pt(cos(a0) * radius, y, sin(a0) * radius)
            val p1 = pt(cos(a1) * radius, y, sin(a1) * radius)
            c.line(p0, p1, width * 2.0, cOuter)
            c.line(p0, p1, width, cCore)
        }
    }

    private fun drawSpokes(
        c: ProceduralCanvas,
        radius: Double,
        y: Double,
        yaw: Double,
        width: Double,
        outerTint: Int,
        coreTint: Int,
        alpha: Double,
    ) {
        val cOuter = ink(outerTint, 0.42 * alpha)
        val cCore = ink(coreTint, 0.90 * alpha)
        for (i in 0 until SealShape.SPOKE_COUNT) {
            val ang = yaw + i * SealShape.SPOKE_STEP
            val p0 = pt(cos(ang) * radius * SealShape.SPOKE_MIN_RATIO, y, sin(ang) * radius * SealShape.SPOKE_MIN_RATIO)
            val p1 = pt(cos(ang) * radius * SealShape.SPOKE_MAX_RATIO, y, sin(ang) * radius * SealShape.SPOKE_MAX_RATIO)
            c.line(p0, p1, width * 2.1, cOuter)
            c.line(p0, p1, width, cCore)
        }
    }
}
