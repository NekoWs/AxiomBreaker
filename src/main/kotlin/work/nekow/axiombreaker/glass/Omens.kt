package work.nekow.axiombreaker.glass

import work.nekow.axiombreaker.EdictOmens
import work.nekow.axiombreaker.Manifestation
import work.nekow.axiombreaker.SealMotion
import work.nekow.axiombreaker.SpellTiming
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

/** Recipes are shared across casts. A staff selects the entire set once, even if the caster changes hands. */
internal class Omens private constructor(private val pixel: Boolean) : EdictOmens {
    companion object {
        val original by lazy { Omens(false) }
        val pixelated by lazy { Omens(true) }
    }

    private val ivory = Color.ofInt(255, 248, 213)
    private val azure = if (pixel) Color.ofInt(83, 205, 255) else Color.ofInt(127, 205, 255)
    private val gold = if (pixel) Color.ofInt(255, 166, 36) else Color.ofInt(255, 183, 67)
    private val white = Color.ofInt(255, 255, 255)

    private fun grains() = ParticleVisual().style(ParticleStyle.SQUARE).glowing(true)
    private fun scale(expression: String, multiplier: Double) =
        if (pixel) "$multiplier*($expression)" else expression

    private fun tint(width: Float, bloom: Float, soft: Boolean = false) =
        if (pixel) grains() else ParticleVisual().glowing(true).additive(true).anisoWorld(width, width).apply {
            sceneMaterial = ParticleSceneMaterial(emission = bloom)
            if (soft) style(ParticleStyle.SOFT_DOT)
        }
    private fun sparks(trail: Int) = if (pixel) grains() else ParticleVisual().glowing(true).additive(true).apply {
        sceneMaterial = ParticleSceneMaterial(emission = .74f)
        trailTicks = trail
    }
    private fun dust(count: Int, vararg colors: Color) =
        List(count) { ParticleSeed(Vec3.ZERO, colors[it % colors.size], it.toDouble() / count) }

    private fun layer(points: List<ParticleSeed>, life: Int, visual: ParticleVisual, clock: Map<String, String>,
                      pose: Map<String, String>) =
        ParticleRecipe(seeds = points, rate = points.size, lifetime = life, maxAlive = points.size, visual = visual,
            lets = clock, birth = pose, motion = pose)

    private fun play(level: ServerLevel, center: Point, vararg recipes: ParticleRecipe) {
        val root = RecipeAnchor(Vec3(center.x, center.y, center.z))
        recipes.forEach { ParticleSources.start(level, it, root, true) }
    }

    private fun ParticleRecipe.orient(facing: Point) = copy(variables = mapOf("aheadX" to facing.x, "aheadZ" to facing.z))

    // Three comets skim the rim and shed sparks into the path of the inscriptions.
    // The heads share the angular speed of the crests on the client.
    private val runners = layer(dust(210, white, gold, azure), SpellTiming.CLOSE, sparks(1), mapOf(
        "write" to "min(1,max(0,(age-6-12*u)/12))",
        "split" to "min(1,max(0,(age-${SpellTiming.CUT})/7))",
        "curl" to "min(1,max(0,(age-${SpellTiming.FOLD}+3-5*u)/15))",
        "pull" to "min(1,max(0,(age-${SpellTiming.CLOSE}+15-3*u)/12))",
        "home" to "pull*pull*(3-2*pull)",
        "wing" to "1-2*(i%2)", "drift" to "u*u*(0.6+0.4*cos(i*12.31))",
        "theta" to "2.0943951*(i%3)+${SealMotion.SPEED}*age-u*1.08+0.17*drift+wing*(0.3*split+1.4*curl+1.6*home)",
        "radius" to "field*(17.52-2.3*drift-0.43*wing*sin(3.14159*u)-curl*(4+3*wing))*(1-home)",
        "dx" to "radius*cos(theta)", "dz" to "radius*sin(theta)"
    ), mapOf(
        "pos.x" to "aheadZ*dx+aheadX*dz", "pos.z" to "aheadZ*dz-aheadX*dx",
        "pos.y" to "0.32+(0.25+1.7*drift+0.24*sin(12*u+0.16*age)+split*0.22+curl*(0.84+0.43*wing))*(1-home)+1.1*home",
        "scale" to scale("0.12+0.37*(1-u)+0.15*drift", 1.78),
        "color.a" to "write*(1-u*u)*(1-home)*(0.58-0.58*min(1,max(0,(age-20)/22)))"
    ))

    // Opposing streams peel away from the ground ring and meet the lower rim
    // of the glass. Their heads travel first, followed by a widening dust wake.
    private val invocation = layer(dust(544, ivory, azure, gold, ivory), 46, sparks(2), mapOf(
        "side" to "1-2*(i%2)", "lane" to "(i%4)*0.25",
        "flight" to "min(1,max(0,(age-3-14*u)/27))", "bow" to "sin(flight*3.14159)",
        "turn" to "flight*5.1+lane*1.36", "grain" to "0.16+u*u*1.34",
        "dx" to "side*(5+11*bow+11*flight+2.6*sin(turn*2.7)+grain*cos(i*3.31))",
        "dz" to "49*flight-9+bow*(5*cos(turn)+grain*sin(i*7))",
        "dy" to "0.32+climb*flight*flight+bow*(13+3*sin(turn)+grain*sin(i*1.7))"
    ), mapOf(
        "pos.x" to "aheadZ*dx+aheadX*dz", "pos.z" to "aheadZ*dz-aheadX*dx", "pos.y" to "dy",
        "scale" to scale("0.13+0.26*(1-u)+0.19*flight", 2.45),
        "color.a" to "min(1,bow*4)*(1-0.66*u)"
    ))

    private val motes = layer(dust(430, white, ivory, gold, azure), SpellTiming.CUT, sparks(2), mapOf(
        "lift" to "min(1,age/53)", "braid" to "min(1,max(0,(age-27)/42))",
        "theta" to "i*2.399963+age*(0.015+0.029*u)+braid*sin(6*i*2.399963-4.2*u)*0.15",
        "extent" to "field*min(1,age/19)*(3+14.8*u)*(1-0.79*max(0,(age-66)/40))",
        "drift" to "sin(i*3.2+age*0.052)", "draw" to "min(1,max(0,(age-51)/43))"
    ), mapOf(
        "pos.x" to "extent*cos(theta)", "pos.z" to "extent*sin(theta)",
        "pos.y" to "0.23+lift*(0.12+0.66*lift+0.066*age)*(1+drift)*(1-0.78*draw)+climb*draw*draw*(3-2*draw)",
        "scale" to scale("0.23+0.13*sin(i*17)", 2.9),
        "color.a" to "min(1,age/8)*min(1,(106-age)/8)*(0.39+0.28*sin(age*0.19+i))"
    ))

    // Rotate from the inclined glass of the gate into the caster's local axes.
    private val projection = mapOf(
        "pos.x" to "aheadZ*dx+aheadX*(46+0.9323*dz-0.3616*dy)",
        "pos.z" to "aheadZ*(46+0.9323*dz-0.3616*dy)-aheadX*dx",
        "pos.y" to "0.9323*dy+0.3616*dz"
    )

    private val aperture = layer(dust(916, gold, ivory, azure, gold), 64, sparks(3), mapOf(
        "phase" to "i*2.399963+age*(0.05+0.024*u)",
        "fire" to "min(1,(age+12)/21)", "shed" to "max(0,(age-25)/39)",
        "radius" to "(21.5+6*u)*fire*fire*(3-2*fire)+shed*shed*(9+20*u)",
        "dx" to "radius*cos(phase)", "dy" to "10.2+radius*sin(phase)",
        "dz" to "5+4*sin(phase*3+age*0.16)+8*shed*cos(i*7)"
    ), projection + mapOf(
        "scale" to scale("0.39+0.27*sin(i*21.97+age*0.08)", 3.9), "color.a" to "min(1,age/5)*(1-shed)"
    ))

    private val ignition = if (pixel) {
        layer(dust(156, ivory, gold, azure), 42, grains(), mapOf(
            "arm" to "1.5707963*(i%4)+age*0.021", "run" to "(u+age*0.024)%1",
            "length" to "run*run*16", "dx" to "length*cos(arm)+0.42*sin(i*1.43)",
            "dy" to "10.2+length*sin(arm)+0.42*cos(i*1.74)", "dz" to "-3.1-3*run",
            "flare" to "min(1,age/7)*min(1,(42-age)/18)"
        ), projection + mapOf("scale" to "1.2+flare*1.55", "color.a" to "flare*(1-run*run)"))
    } else {
        layer(dust(1, ivory), 42, tint(19f, .8f, true), mapOf(
            "dx" to "0", "dy" to "10.2", "dz" to "-3.1",
            "flare" to "min(1,age/7)*min(1,max(0,(27-age)/11))"
        ), projection + mapOf("scale" to "0.66+flare*0.55", "color.a" to "flare*0.43"))
    }

    private val procession = layer(dust(995, gold, ivory, azure, white), 163, sparks(2), mapOf(
        "phase" to "i*2.39996+age*0.006", "weight" to "min(1,age/31)",
        "radius" to "19+48*u", "rise" to "(age*0.007+i*0.324)%1",
        "pause" to "min(1,max(0,(age-71)/14))*min(1,max(0,(136-age)/8))"
    ), mapOf(
        "pos.x" to "radius*cos(phase)+1.3*sin(phase*7+age*0.06)", "pos.z" to "radius*sin(phase)",
        "pos.y" to "4.5+rise*63", "scale" to scale("0.32+0.27*sin(i*8.5)", 2.1),
        "color.a" to "weight*min(1,(163-age)/30)*sin(rise*3.14159)*(1-pause)"
    ))

    private val haloClock = mapOf(
        "phase" to "i*2.39996+age*0.024", "radius" to "13.9+4*u+0.67*sin(i*3.13+age*0.09)",
        "dx" to "radius*cos(phase)", "dy" to "11.7+radius*sin(phase)", "dz" to "0.8",
        "glory" to "min(1,age/5)*min(1,(20-age)/13)"
    )
    private val halo = layer(dust(576, gold, ivory, white), 20, sparks(1), haloClock, projection + mapOf(
        "scale" to scale("0.49+0.37*sin(i*3.07+age*0.12)", 3.35), "color.a" to "glory"
    ))

    private val radiance = layer(dust(188, ivory, azure, gold), 20, grains(), haloClock + mapOf(
        "shell" to "16+u*8+2*sin(i*2.4+age*0.04)",
        "column" to "shell*cos(phase)", "distance" to "38+4*sin(phase*3)"
    ), mapOf(
        "pos.x" to "aheadZ*column+aheadX*distance", "pos.z" to "aheadZ*distance-aheadX*column",
        "pos.y" to "9+shell*sin(phase)", "scale" to "1.75+0.77*sin(i*3+age*0.12)", "color.a" to "0.9*glory"
    ))

    // The last chord frees the light trapped around the solar limb.
    private val returnToSky = layer(dust(1180, ivory, azure, gold, white), 35, sparks(3), mapOf(
        "phase" to "i*2.399963", "release" to "min(1,max(0,(age-9*u)/25))",
        "dx" to "(12.7+19*u+25*release)*cos(phase+0.41*release)",
        "dy" to "12.6+(12.7+19*u)*sin(phase)*(0.1+release)+release*release*(13+28*u)",
        "dz" to "-6+10*sin(i*8.2)+release*(i%23-10)"
    ), projection + mapOf(
        "scale" to scale("0.62+0.38*sin(i*4.246)", 3.3), "color.a" to "sin(release*3.14159)"
    ))

    private val local = mapOf(
        "pos.x" to "aheadZ*dx+aheadX*dz", "pos.z" to "aheadZ*dz-aheadX*dx",
        "pos.y" to "${Manifestation.VERTICAL_SCALE}*dy"
    )

    // The bright edges trace the two escaping lips of the cut, then part in depth.
    private val seams = layer(dust(if (pixel) 540 else 672, white, ivory, azure, gold), 24, sparks(2), mapOf(
        "side" to "1-2*(i%2)", "rise" to "min(1,age/6)",
        "reach" to "rise*rise*(3-2*rise)", "turn" to "min(1,max(0,(age-4)/14))",
        "roll" to "turn*turn*(3-2*turn)", "angle" to "0.29-0.92*roll",
        "offset" to "2*u-1", "along" to "(18.9-6.7*roll)*reach*(offset+roll*(sin(1.64*offset)-offset))",
        "across" to "roll*(1.6+5.13*cos(1.64*offset))+0.6*sin(i*17+age*0.23)",
        "dx" to "side*(along*cos(angle)-across*sin(angle))",
        "dy" to "side*(along*sin(angle)+across*cos(angle))",
        "dz" to "side*3.7*offset*roll+0.47*cos(i*17.7)"
    ), local + mapOf(
        "scale" to scale("0.27+0.17*cos(i*11.71)", 2.1), "color.a" to "min(1,age/3)*min(1,(24-age)/8)"
    ))

    // A second population follows the tilted equator of the folding iris.
    private val arc = layer(dust(if (pixel) 441 else 735, white, azure, gold, Color.ofInt(193, 132, 255)), 25, sparks(1), mapOf(
        "curl" to "min(1,max(0,(age-15)/9))", "pinch" to "curl*curl*(3-2*curl)",
        "tilt" to "-0.42+0.72*min(1,(age+3)/12)+1.14*min(1,max(0,(age-9)/11))",
        "phase" to "i*2.39996+age*(0.074+0.047*u)+1.82*pinch",
        "r" to "(3.2+12.1*u+1.4*sin(i*71.06))*(1-pinch)",
        "cant" to "0.27*cos(age*0.16)-0.31*min(1,max(0,(age-8)/10))",
        "across" to "r*cos(phase)", "up" to "r*sin(phase)*cos(tilt)",
        "dx" to "across*cos(cant)-up*sin(cant)",
        "dy" to "across*sin(cant)+up*cos(cant)",
        "dz" to "r*sin(phase)*sin(tilt)+sin(i*0.63)*(1-pinch)"
    ), local + mapOf(
        "scale" to scale("0.31+0.16*sin(i*3.26)", 2.1), "color.a" to "min(1,age/5)*(1-pinch)"
    ))

    private val lastLight = layer(dust(58, white, azure, ivory), 35, tint(.89f, .39f, true), mapOf(
        "theta" to "i*2.39996+age*0.044", "extent" to "(0.1+u*1.86)*(0.38+progress*4)"
    ), mapOf(
        "pos.x" to "extent*cos(theta)", "pos.z" to "extent*sin(theta)",
        "pos.y" to "0.54*sin(i*0.73)+progress*(1+u*5)",
        "scale" to scale("0.76+0.27*sin(i+age*0.21)", 1.36), "color.a" to "0.29*(1-progress)*(1-progress)"
    ))

    private val corona = layer(dust(523, ivory, azure, gold), 20, sparks(1), mapOf(
        "arch" to "u*3.14159", "wave" to "1-(1-progress)*(1-progress)*(1-progress)*(1-progress)",
        "radius" to "(14.7+1.77*sin(i*6.38))*wave",
        "drift" to "max(0,(age-5)/15)",
        "dx" to "radius*cos(arch)+drift*3.5*sin(17*i)",
        "dy" to "0.48+radius*0.87*sin(arch)+drift*drift*(8+6*sin(i*4.53))",
        "dz" to "1.62*sin(i*35.451)-2.8*wave*sin(arch)+drift*5*sin(i)"
    ), local + mapOf(
        "scale" to scale("0.26+0.12*sin(i*0.71)", 2.32), "color.a" to "0.59*sin(progress*3.14159)"
    ))

    private val hush = layer(dust(620, ivory, azure, white), 34, sparks(1), mapOf(
        "wake" to "max(0,age-${SpellTiming.WAVE_END - SpellTiming.CLOSE}*u)",
        "weight" to "min(1,wake/6)", "sway" to "sin(0.15*wake+2*i)",
        "theta" to "i*2.39996+0.022*wake*(1-2*(i%2))",
        "extent" to "field*(1.5+16.5*u-weight*(1.2+0.85*sway))"
    ), mapOf(
        "pos.x" to "extent*cos(theta)", "pos.z" to "extent*sin(theta)",
        "pos.y" to "0.26+weight*(0.61+0.42*sway)+wake*(0.091+0.063*sin(i*4.22))",
        "scale" to scale("0.28+0.17*sin(i*4.18)", 2.15), "color.a" to "weight*(1-progress*progress)*min(1,(1-progress)*3)"
    ))

    override fun seal(level: ServerLevel, scene: Manifestation, scale: Double) {
        val floor = scene.center.add(.0, scene.rise, .0)
        val flight = invocation.orient(scene.forward)
        val field = mapOf("field" to scale)
        val rim = runners.orient(scene.forward)
        play(level, floor, rim.copy(variables = rim.variables + field),
            motes.copy(variables = field + ("climb" to scene.focusY - scene.rise - 1.6)),
            flight.copy(variables = flight.variables + ("climb" to scene.skyY - scene.rise - 2)))
    }

    override fun ascent(level: ServerLevel, scene: Manifestation) {
        play(level, scene.center.add(.0, scene.rise, .0), procession)
        play(level, scene.sky, aperture.orient(scene.forward), ignition.orient(scene.forward))
    }

    override fun focus(level: ServerLevel, scene: Manifestation) {
        play(level, scene.sky, halo.orient(scene.forward))
        if (pixel) play(level, scene.sky, radiance.orient(scene.forward))
    }

    override fun unwrite(level: ServerLevel, scene: Manifestation) = play(level, scene.focus, seams.orient(scene.forward))
    override fun invert(level: ServerLevel, scene: Manifestation) = play(level, scene.focus, arc.orient(scene.forward))

    override fun collapse(level: ServerLevel, scene: Manifestation, scale: Double) {
        play(level, scene.focus, lastLight, corona.orient(scene.forward))
        play(level, scene.center.add(.0, scene.rise, .0), hush.copy(variables = mapOf("field" to scale)))
        play(level, scene.sky, returnToSky.orient(scene.forward))
    }
}
