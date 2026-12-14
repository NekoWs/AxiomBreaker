package work.nekow.axiombreaker

import kotlin.math.cos
import kotlin.math.sin
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.phys.Vec3 as Point
import work.nekow.particledrawing.api.Color
import work.nekow.particledrawing.api.ParticleRecipe
import work.nekow.particledrawing.api.ParticleSceneMaterial
import work.nekow.particledrawing.api.ParticleSeed
import work.nekow.particledrawing.api.ParticleSources
import work.nekow.particledrawing.api.ParticleStyle
import work.nekow.particledrawing.api.ParticleVisual
import work.nekow.particledrawing.api.RecipeAnchor
import work.nekow.particledrawing.math.Vec3

internal interface EdictOmens {
    fun seal(level: ServerLevel, scene: Manifestation, scale: Double)
    fun ascent(level: ServerLevel, scene: Manifestation)
    fun focus(level: ServerLevel, scene: Manifestation)
    fun unwrite(level: ServerLevel, scene: Manifestation)
    fun invert(level: ServerLevel, scene: Manifestation)
    fun collapse(level: ServerLevel, scene: Manifestation, scale: Double)
}

/** Secondary particles around the main forms drawn by SpellScene. */
internal class Omens private constructor(private val pixel: Boolean) : EdictOmens {
    companion object {
        val original by lazy { Omens(false) }
        val pixelated by lazy { Omens(true) }
    }

    private val ivory = Color.ofInt(255, 249, 224)
    private val gold = Color.ofInt(255, 194, 91)
    private val ember = Color.ofInt(189, 105, 39)
    private val ash = Color.ofInt(147, 128, 110)

    private fun glow(vertical: Boolean = false) = ParticleVisual().glowing(true).apply {
        if (pixel) {
            style(ParticleStyle.SQUARE)
        } else {
            additive(true)
            sceneMaterial = ParticleSceneMaterial(emission = .52f)
            if (vertical) {
                style(ParticleStyle.LINE)
                alignTo(Vec3.ZERO, Vec3(0.0, 1.0, 0.0))
                anisoWorld(1.9f, .07f)
            } else {
                style(ParticleStyle.SOFT_DOT)
            }
        }
    }

    private fun cinder() = ParticleVisual().style(if (pixel) ParticleStyle.SQUARE else ParticleStyle.SOFT_DOT)

    private fun size(smooth: String, blocks: String) = if (pixel) blocks else smooth

    private fun layer(
        count: Int, life: Int, visual: ParticleVisual, colors: List<Color>,
        lets: Map<String, String>, pose: Map<String, String>,
    ): ParticleRecipe {
        val seeds = List(count) { ParticleSeed(Vec3.ZERO, colors[it % colors.size], it.toDouble() / count) }
        return ParticleRecipe(
            seeds = seeds, rate = count, lifetime = life, maxAlive = count, emitUntilTick = 1,
            visual = visual, lets = lets, birth = pose, motion = pose,
        )
    }

    private fun play(level: ServerLevel, center: Point, vararg recipes: ParticleRecipe) {
        val root = RecipeAnchor(Vec3(center.x, center.y, center.z))
        recipes.forEach { ParticleSources.start(level, it, root, true) }
    }

    private fun ParticleRecipe.orient(facing: Point, vararg extra: Pair<String, Double>) =
        copy(variables = mapOf("aheadX" to facing.x, "aheadZ" to facing.z, *extra))

    private val local = mapOf(
        "pos.x" to "aheadZ*dx+aheadX*dz", "pos.z" to "aheadZ*dz-aheadX*dx", "pos.y" to "dy",
    )

    private val risingArcs = layer(if (pixel) 40 else 62, SpellTiming.LIFT, glow(), listOf(ivory, gold, ivory), mapOf(
        "flight" to "min(1,max(0,(age-16*u)/36))",
        "side" to "1-2*(i%2)",
        "band" to "(i%3)-1",
        "bow" to "sin(3.14159*flight)",
        "dx" to "side*(field*(15-8*flight)+bow*(2.1+0.65*band))",
        "dy" to "0.3+flight*(17+1.7*band)+1.8*bow",
        "dz" to "-4+22*flight+bow*(4.3+1.3*band)",
    ), local + mapOf(
        "scale" to size("0.17+0.13*(1-u)", "0.53+0.35*(1-u)"),
        "color.a" to "0.62*min(1,flight*13)*min(1,(1-flight)*6)",
    ))

    private val groundDust = layer(if (pixel) 19 else 31, 44, glow(), listOf(gold, ivory, ember), mapOf(
        "theta" to "i*2.399963",
        "radius" to "field*(7.8+10*u)+age*0.019",
    ), mapOf(
        "pos.x" to "radius*cos(theta)+0.31*sin(i+age*0.09)",
        "pos.y" to "0.24+(0.036+0.032*u)*age",
        "pos.z" to "radius*sin(theta)",
        "scale" to size("0.11+0.08*u", "0.39+0.29*u"),
        "color.a" to "0.37*min(1,age/5)*(1-progress)*(1-progress)",
    ))

    private val heavenThreads = layer(if (pixel) 19 else 25, SpellTiming.LIFT - SpellTiming.GATE,
        glow(vertical = true), listOf(gold, ivory, gold), mapOf(
            "theta" to "i*2.399963",
            "flight" to "min(1,max(0,(age-1-24*u)/15))",
            "spread" to "10+14*u",
            "dx" to "spread*cos(theta)",
            "dy" to "15-22*flight-6*u",
            "dz" to "${SolarEclipse.DEPTH}+spread*sin(theta)*0.63",
        ), local + mapOf(
            "scale" to size("0.58+0.65*u", "0.50+0.45*u"),
            "color.a" to "0.46*sin(3.14159*flight)",
        ))

    private val sunShed = layer(if (pixel) 23 else 34, SpellTiming.LIFT - SpellTiming.GATE,
        glow(), listOf(gold, ember, ivory), mapOf(
            "theta" to "i*2.399963+age*0.019",
            "growth" to "min(1,age/26)",
            "height" to "min(1,age/32)",
            "radius" to "${SolarEclipse.RADIUS}*growth*growth*(3-2*growth)+u*(0.9+age*0.097)",
            "v" to "${SolarEclipse.Y}+6*(1-height*height*(3-2*height))+radius*sin(theta)",
            "dx" to "radius*cos(theta)",
            "dy" to "${cos(SolarEclipse.PITCH)}*v",
            "dz" to "${SolarEclipse.DEPTH}+(${sin(SolarEclipse.PITCH)})*v",
        ), local + mapOf(
            "scale" to size("0.14+0.10*u", "0.50+0.35*u"),
            "color.a" to "0.49*min(1,age/9)*min(1,(life-age)/8)",
        ))

    private val wingMotes = layer(if (pixel) 7 else 11, 26, glow(), listOf(ivory, gold), mapOf(
        "side" to "1-2*(i%2)",
        "dx" to "side*(10.5+7.6*u+2.1*progress)",
        "dy" to "3.2+9.3*u+1.3*progress+0.54*sin(i*2.4+age*0.13)",
        "dz" to "1.8+4.4*u+1.7*cos(i*7.33)",
    ), local + mapOf(
        "scale" to size("0.13+0.10*u", "0.47+0.33*u"),
        "color.a" to "0.46*sin(3.14159*progress)",
    ))

    private val cutSparks = layer(if (pixel) 35 else 53, 13, glow(), listOf(ivory, gold, ivory), mapOf(
        "line" to "29*u-14.5",
        "recoil" to "progress*(2-progress)",
        "dx" to "line-recoil*(3+6*u)",
        "dy" to "${EclipseMotion.CUT_ANGLE}*dx+recoil*(1-2*(i%2))*(1.9+1.4*sin(i*3.59))-0.95*progress*progress",
        "dz" to "0.22+recoil*(0.6+2.8*cos(i*5.57))",
    ), local + mapOf(
        "scale" to size("0.18+0.12*(1-u)", "0.63+0.45*(1-u)"),
        "color.a" to "0.78*(1-progress)*(1-progress)",
    ))

    private fun drawnIn(colors: List<Color>, visual: ParticleVisual, count: Int, grain: String) =
        layer(count, 18, visual, colors, mapOf(
            "phase" to "i*2.399963",
            "pull" to "min(1,age/(13+4*u))",
            "radius" to "(5.8+1.6*u)*(1-pull*pull)",
            "lift" to "0.81*sin(i*3.57)",
            "ring" to "sqrt(1-lift*lift)",
        ), mapOf(
            "pos.x" to "radius*ring*cos(phase+0.36*pull)",
            "pos.y" to "radius*lift",
            "pos.z" to "radius*ring*sin(phase+0.36*pull)",
            "scale" to "($grain)*(1-0.65*pull)",
            "color.a" to "0.68*min(1,(life-age)/3)*(1-pull*pull)",
        ))

    private val pulledSparks = drawnIn(listOf(ember, gold, ember), glow(), if (pixel) 17 else 27,
        size("0.19+0.14*u", "0.62+0.41*u"))
    private val pulledAsh = drawnIn(listOf(ash), cinder(), if (pixel) 13 else 19,
        size("0.21+0.10*u", "0.68+0.32*u"))

    private val splinters = layer(if (pixel) 25 else 41, SpellTiming.WAVE_END - SpellTiming.CLOSE,
        glow(), listOf(gold, ivory, ember), mapOf(
            "theta" to "i*2.399963",
            "radius" to "(1.5+16.5*progress)*(0.93+0.08*u)",
            "jump" to "sin(3.14159*progress)",
        ), mapOf(
            "pos.x" to "radius*cos(theta)", "pos.z" to "radius*sin(theta)",
            "pos.y" to "0.19+jump*(0.26+1.45*u)",
            "scale" to size("0.13+0.14*u", "0.45+0.43*u"),
            "color.a" to "0.70*(1-progress)*(1-0.42*progress)",
        ))

    private val fallingAsh = layer(if (pixel) 5 else 8, 18, cinder(), listOf(ash), mapOf(
        "theta" to "i*2.399963",
        "radius" to "field*(1.9+3.4*u+3.3*progress)",
    ), mapOf(
        "pos.x" to "radius*cos(theta)", "pos.z" to "radius*sin(theta)",
        "pos.y" to "0.26+(0.6+u)*sin(3.14159*progress)",
        "scale" to size("0.16+0.12*u", "0.51+0.38*u"),
        "color.a" to "0.66*(1-progress)*(1-progress)",
    ))

    private val lastFeathers = layer(2, 36, cinder(), listOf(ash), mapOf(
        "side" to "1-2*(i%2)",
        "dx" to "side*(4.3+1.5*sin(age*0.19+i))",
        "dz" to "2.1+2.7*u+0.64*sin(age*0.13)",
        "dy" to "5+1.8*u-4.6*progress",
    ), local + mapOf(
        "scale" to size("0.27+0.10*sin(age*0.27+i)", "0.74+0.18*sin(age*0.27+i)"),
        "color.a" to "0.42*min(1,age/6)*min(1,(life-age)/10)",
    ))

    override fun seal(level: ServerLevel, scene: Manifestation, scale: Double) {
        val floor = scene.center.add(.0, scene.rise, .0)
        play(level, floor, risingArcs.orient(scene.forward, "field" to scale),
            groundDust.copy(variables = mapOf("field" to scale)))
    }

    override fun ascent(level: ServerLevel, scene: Manifestation) =
        play(level, scene.sky, heavenThreads.orient(scene.forward), sunShed.orient(scene.forward))

    override fun focus(level: ServerLevel, scene: Manifestation) =
        play(level, scene.focus, wingMotes.orient(scene.forward))

    override fun unwrite(level: ServerLevel, scene: Manifestation) =
        play(level, scene.focus, cutSparks.orient(scene.forward))

    override fun invert(level: ServerLevel, scene: Manifestation) =
        play(level, scene.focus, pulledSparks, pulledAsh)

    override fun collapse(level: ServerLevel, scene: Manifestation, scale: Double) {
        val floor = scene.center.add(.0, scene.rise, .0)
        play(level, floor, splinters, fallingAsh.copy(variables = mapOf("field" to scale)),
            lastFeathers.orient(scene.forward))
    }
}
