package work.nekow.axiombreaker.seal

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.material.MapColor
import net.minecraft.world.phys.Vec3
import work.nekow.axiombreaker.blend
import work.nekow.axiombreaker.ease
import work.nekow.axiombreaker.effectVec
import work.nekow.axiombreaker.rift.ink
import work.nekow.axiombreaker.rift.noise
import work.nekow.particledrawing.api.procedural.ProceduralCanvas
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Captures real terrain colors and heights across the entire 2× blast radius once at
 * strike onset.
 * - Act 3: surface stays deceptively intact save for subtle hairline subterranean fractures.
 * - Act 4: instead of flinging everything randomly skyward, an inside-out seismic vibration
 *   wave rolls across 0..2R — ground plates shudder just ahead of the crest, PEEL & FLIP
 *   open outward as the crest passes (exposing glowing hot fracture undersides), then shatter
 *   and tumble down into the newly carved abyss right behind the wave! */
internal class SealDebris(
    level: ClientLevel?,
    center: Vec3,
    private val radius: Double,
    private val yaw: Double,
    val terrain: Boolean,
) {
    private class Slab(
        val offset: Vec3,
        val radial: Vec3,
        val tangent: Vec3,
        val color: Int,
        val index: Int,
        val dist: Double,
        val distRatio: Double,
        val arrival: Double,
        val halfRad: Double,
        val halfTan: Double,
        val halfThick: Double,
        val peelHeight: Double,
        val peelAngle: Double,
        val outSlide: Double,
    )

    private val slabs: List<Slab> = buildList {
        val count = if (terrain) 360 else 200
        val blastR = SealShape.blastRadius(radius)
        for (i in 1..count) {
            // Area-balanced radial distribution across 0.06..1.03 × 2R so the peeling wave wall stays dense all the way out!
            val u = (i.toDouble() / count).pow(0.54)
            val ang = i * 2.399963 + yaw + (noise(i * 37) - 0.5) * 0.22
            val rr = blastR * (0.06 + 0.97 * u)
            val dx = cos(ang) * rr
            val dz = sin(ang) * rr
            var surfaceY = 0.0
            var col = if (i % 4 == 0) 0x5c5c62 else 0x7a7670
            if (level != null) {
                val bx = floor(center.x + dx).toInt()
                val bz = floor(center.z + dz).toInt()
                val baseY = floor(center.y).toInt()
                if (level.isLoaded(BlockPos(bx, baseY, bz))) {
                    val p = BlockPos.MutableBlockPos()
                    for (dy in 8 downTo -10) {
                        p.set(bx, baseY + dy, bz)
                        val state = level.getBlockState(p)
                        if (!state.isAir && state.fluidState.isEmpty) {
                            val mc = state.getMapColor(level, p)
                            if (mc != MapColor.NONE) {
                                col = mc.col
                                surfaceY = (baseY + dy + 1) - center.y
                            }
                            break
                        }
                    }
                }
            }
            val radial = Vec3(cos(ang), 0.0, sin(ang))
            val tangent = Vec3(-sin(ang), 0.0, cos(ang))
            val arrival = SealShape.waveArrival(rr, radius) + (noise(i * 19) - 0.5) * 0.9
            val baseSize = min(3.4, (0.72 + 1.35 * noise(i * 71).pow(1.4)) * (0.72 + 0.032 * radius))
            // Wide, flat fractured crust slabs (wider than tall) so they look like peeling earth plates!
            val halfRad = baseSize * (0.95 + 0.35 * noise(i * 29))
            val halfTan = baseSize * (1.15 + 0.45 * noise(i * 53))
            val halfThick = baseSize * (0.34 + 0.16 * noise(i * 97))
            // Controlled weighty tectonic lift — peels up and flips outward instead of flying into orbit!
            val peelHeight = (2.8 + 0.14 * radius) * (0.68 + 0.64 * noise(i * 41)) * (1.15 - 0.30 * u)
            val peelAngle = 1.24 + 0.62 * noise(i * 67) // 71°..107° outward hinge flip!
            val outSlide = (1.8 + 0.11 * radius) * (0.65 + 0.70 * noise(i * 83))
            add(
                Slab(
                    Vec3(dx, surfaceY + 0.08, dz), radial, tangent, col, i, rr, u, arrival,
                    halfRad, halfTan, halfThick, peelHeight, peelAngle, outSlide,
                )
            )
        }
    }

    /** Delicate dark hairline ground fractures revealing deep pressure beneath an intact surface. */
    fun fissures(c: ProceduralCanvas, sinceImpact: Double, density: Double) {
        if (sinceImpact !in 0.0..84.0) return
        val erupt = SealShape.QUAKE_TICKS.toDouble()
        for (slab in slabs) {
            val i = slab.index
            if (noise(i * 43) > density * 0.72) continue
            val delay = slab.distRatio * 11.5
            val age = sinceImpact - delay
            if (age !in 0.0..72.0) continue
            // Once the peeling wave sweeps over this slab, fade out the pre-eruption hairline crack.
            val afterWave = sinceImpact - erupt - slab.arrival
            if (afterWave > 6.0) continue
            val grow = ease(age / 3.2)
            val waveFlash = if (afterWave in -2.5..4.5) 1.0 - (kotlin.math.abs(afterWave) / 4.5).coerceIn(0.0, 1.0) else 0.0
            val eruptBoost = max(waveFlash, if (sinceImpact >= erupt) exp(-0.12 * (sinceImpact - erupt)) else (sinceImpact / erupt).coerceIn(0.0, 1.0))
            val fade = if (afterWave > 0.0) 1.0 - ease(afterWave / 6.0) else 1.0
            if (fade <= 0.005) continue
            val len = (1.9 + 0.16 * radius) * (0.55 + 0.85 * noise(i * 13)) * grow
            val wid = (0.10 + 0.012 * radius) * (0.6 + 0.6 * noise(i * 67)) * fade * (0.55 + 0.85 * eruptBoost)
            val a = slab.offset.subtract(slab.radial.scale(len * 0.45)).effectVec()
            val b = slab.offset.add(slab.radial.scale(len)).effectVec()
            val dark = ink(blend(slab.color, 0x0d0e16, 0.90), fade)
            val hot = ink(blend(0xf5c87a, 0xffffff, eruptBoost * 0.90), fade * (0.35 + 0.65 * eruptBoost))
            for (side in intArrayOf(-1, 1)) {
                val mid = slab.offset.add(slab.radial.scale(len * 0.25))
                    .add(slab.tangent.scale(side * wid)).effectVec()
                c.triangle(a, b, mid, dark, dark, hot)
            }
        }
    }

    /** Act 4: Inside-out peeling tectonic crust slabs — shudder right ahead of the seismic wave,
     * hinge & flip open outward as the wave crest rips past, then crumble down into the wake! */
    fun boulders(c: ProceduralCanvas, afterErupt: Double, density: Double) {
        val waveEnd = SealShape.waveDuration(radius) + 22.0
        if (afterErupt !in 0.0..waveEnd) return
        for (slab in slabs) {
            val i = slab.index
            if (noise(i * 107) > density) continue
            val age = afterErupt - slab.arrival
            if (age < -2.8 || age > 16.5) continue

            val center: Vec3
            val flipAngle: Double
            val sideRoll: Double
            val scaleMul: Double
            val fade: Double
            val heat: Double

            if (age < 0.0) {
                // Phase A: Pre-wave seismic shudder right in front of the advancing vibration wave!
                val pre = 1.0 + age / 2.8 // 0 -> 1 as wave reaches slab
                val vib = sin(age * 17.5 + i * 1.7) * (0.28 + 0.48 * pre)
                val bulge = pre * pre * 0.85
                center = slab.offset.add(0.0, bulge + vib, 0.0)
                flipAngle = pre * pre * 0.16
                sideRoll = sin(age * 13.0 + i) * 0.06 * pre
                scaleMul = 0.85 + 0.15 * pre
                fade = ease(pre / 0.45)
                heat = pre * 0.55
            } else if (age <= 6.8) {
                // Phase B: Wave crest hits -> inner edge lifts upward & hinges outward, peeling the earth open!
                val u = ease(age / 6.8)
                val lift = sin(u * PI * 0.68) * slab.peelHeight + 0.35 * sin(age * 11.0 + i) * (1.0 - u)
                val slide = slab.outSlide * u
                center = slab.offset
                    .add(slab.radial.scale(slide))
                    .add(0.0, lift, 0.0)
                flipAngle = 0.16 + slab.peelAngle * u
                sideRoll = (noise(i * 31) - 0.5) * 0.42 * u
                scaleMul = 1.0
                fade = 1.0
                heat = exp(-0.18 * age)
            } else {
                // Phase C: Crumbling & collapsing downward into the freshly peeled abyss behind the wave!
                val u = ((age - 6.8) / 9.7).coerceIn(0.0, 1.0)
                val peakLift = sin(PI * 0.68) * slab.peelHeight
                val drop = peakLift + 1.8 * u - 11.5 * u * u
                val slide = slab.outSlide * (1.0 + 0.72 * u)
                center = slab.offset
                    .add(slab.radial.scale(slide))
                    .add(0.0, drop, 0.0)
                flipAngle = 0.16 + slab.peelAngle + u * (1.35 + 0.75 * noise(i * 23))
                sideRoll = (noise(i * 31) - 0.5) * (0.42 + 1.45 * u)
                scaleMul = 1.0 - 0.48 * u * u
                fade = 1.0 - ease((u - 0.25) / 0.75)
                heat = exp(-0.18 * age)
            }

            if (fade <= 0.02 || scaleMul <= 0.05) continue

            // Build oriented crust plate axes rotated outward around the tangential hinge axis!
            // At flipAngle = 0: rAxis = radial, nAxis = +Y (up).
            // As flipAngle increases: inner edge (-rAxis) swings UP & OUT, outer edge hinges down -> peeling open!
            val cf = cos(flipAngle)
            val sf = sin(flipAngle)
            val rAxis = slab.radial.scale(cf).add(0.0, -sf, 0.0)
            val nAxis = slab.radial.scale(sf).add(0.0, cf, 0.0)
            val sr = sin(sideRoll)
            val cr = cos(sideRoll)
            val tAxis = slab.tangent.scale(cr).add(nAxis.scale(sr))
            val upAxis = nAxis.scale(cr).subtract(slab.tangent.scale(sr))

            val ax = rAxis.scale(slab.halfRad * scaleMul)
            val bx = tAxis.scale(slab.halfTan * scaleMul)
            val cx = upAxis.scale(slab.halfThick * scaleMul)

            // 8 corners of a faceted crust slab (top surface = real terrain color, underside = glowing fracture!).
            val topC = center.add(cx)
            val botC = center.subtract(cx)
            val t0 = topC.subtract(ax).subtract(bx).effectVec()
            val t1 = topC.add(ax).subtract(bx).effectVec()
            val t2 = topC.add(ax).add(bx).effectVec()
            val t3 = topC.subtract(ax).add(bx).effectVec()
            val b0 = botC.subtract(ax).subtract(bx).effectVec()
            val b1 = botC.add(ax).subtract(bx).effectVec()
            val b2 = botC.add(ax).add(bx).effectVec()
            val b3 = botC.subtract(ax).add(bx).effectVec()

            val surfaceCol = ink(slab.color, fade)
            val shadeCol = ink(blend(slab.color, 0x12141e, 0.62), fade)
            val rimHot = ink(blend(slab.color, 0xffe4aa, 0.85 * heat + 0.10), fade)
            val underGlow = ink(blend(0x161926, 0xfff0c8, 0.88 * heat), fade)

            // Top crust surface (grass/stone/sand)
            c.triangle(t0, t1, t2, surfaceCol, shadeCol, shadeCol)
            c.triangle(t0, t2, t3, surfaceCol, shadeCol, surfaceCol)
            // Exposed torn underside (glows champagne-white as the inner edge peels upward!)
            c.triangle(b0, b2, b1, underGlow, shadeCol, shadeCol)
            c.triangle(b0, b3, b2, underGlow, underGlow, shadeCol)
            // Inner fractured cliff wall (facing center — brightest torn edge!)
            c.triangle(t0, t3, b3, rimHot, rimHot, underGlow)
            c.triangle(t0, b3, b0, rimHot, underGlow, underGlow)
            // Side bevels for solid 3D tectonic thickness
            c.triangle(t1, t2, b2, shadeCol, shadeCol, shadeCol)
            c.triangle(t1, b2, b1, shadeCol, shadeCol, shadeCol)
            c.triangle(t0, b0, b1, rimHot, underGlow, shadeCol)
            c.triangle(t0, b1, t1, rimHot, shadeCol, shadeCol)
            c.triangle(t3, t2, b2, rimHot, shadeCol, shadeCol)
            c.triangle(t3, b2, b3, rimHot, shadeCol, underGlow)

            if (heat > 0.14) c.line(t0, t3, 0.22 * slab.halfThick * scaleMul, rimHot)
        }
    }

    /** Crisp pearl-gold & ionized ice sparks tearing off the exact advancing peeling lip! */
    fun sparks(c: ProceduralCanvas, afterErupt: Double, density: Double) {
        val waveEnd = SealShape.waveDuration(radius) + 18.0
        if (afterErupt !in 0.0..waveEnd) return
        for (slab in slabs) {
            val i = slab.index
            if (noise(i * 61) > density * 0.85) continue
            val age = afterErupt - slab.arrival
            val life = 8.0 + 9.0 * noise(i * 83)
            if (age !in 0.0..life) continue
            val u = age / life
            val power = 1.0 - ease((u - 0.18) / 0.82)
            val push = 1.0 - exp(-0.26 * age)
            // Low outward-skimming sparks spraying off the peeling wave crest (NOT sky fireworks!)
            val span = (3.5 + 0.26 * radius) * (0.50 + 0.90 * noise(i * 31))
            val lift = (2.4 + 0.18 * radius) * (0.45 + 0.90 * noise(i * 47))
            fun at(k: Double) = slab.offset
                .add(slab.radial.scale(k * span))
                .add(0.0, k * lift - 2.4 * k * k + 0.3, 0.0)
                .effectVec()
            val head = at(push)
            val tail = at(max(0.0, push - 0.42 * (1.0 - push * 0.48)))
            val tint = if (i % 4 == 0) 0x9be8ff else 0xf4c978
            val w = (0.08 + 0.004 * radius) * power
            c.line(head, tail, w * 2.4, ink(tint, 0.42 * power), 0.0, ink(tint, 0.0))
            c.line(head, tail, w, ink(0xfffdf8, power), 0.0, ink(tint, 0.0))
        }
    }

    /** Low-hugging rolling ash & condensation dust collar kicking up right along the peeling lip. */
    fun plumes(c: ProceduralCanvas, afterErupt: Double, density: Double) {
        val waveEnd = SealShape.waveDuration(radius) + 36.0
        if (afterErupt !in 0.0..waveEnd) return
        for (slab in slabs) {
            val i = slab.index
            if (slab.distRatio < 0.16 || noise(i * 89) > density * 0.56) continue
            val age = afterErupt - slab.arrival - 0.4
            val life = 18.0 + 16.0 * noise(i * 23)
            val u = age / life
            if (u !in 0.0..1.0) continue
            val roll = 1.0 - exp(-0.18 * age)
            val puffR = (1.8 + 0.11 * radius) * (0.50 + 0.85 * noise(i * 113)) * (0.38 + 0.82 * roll + 0.28 * u)
            val center = slab.offset
                .add(slab.radial.scale((3.0 + 0.24 * radius) * roll * (0.5 + 0.6 * noise(i * 7))))
                .add(0.0, (1.2 + 0.10 * radius) * (0.45 + 0.75 * u), 0.0)
            val fade = ease(age / 2.6) * (1.0 - ease((u - 0.28) / 0.72))
            val baseCol = blend(slab.color, if (i % 3 == 0) 0x1e222e else 0x8a8784, 0.68)
            val litCol = blend(baseCol, 0xffe4aa, 0.68 * exp(-0.18 * age))
            val body = ink(litCol, 0.40 * fade)
            val clear = ink(baseCol, 0.0)
            val pivot = center.effectVec()
            fun edge(k: Int) = center
                .add(slab.tangent.scale(cos(k * PI / 4.0 + i) * puffR * 1.35))
                .add(0.0, sin(k * PI / 4.0 + i) * puffR * 0.82, 0.0)
                .effectVec()
            var prev = edge(0)
            for (k in 1..8) {
                val next = edge(k)
                c.triangle(pivot, prev, next, body, clear, clear)
                prev = next
            }
        }
    }
}
