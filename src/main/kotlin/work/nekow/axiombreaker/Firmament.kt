package work.nekow.axiombreaker

import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A broken gilded halo is inscribed in both directions from the zenith.
 * Its long rays arrive first. The dark sun takes the place of the open centre. */
internal object Firmament {
    private const val GOLD = 0xe99a42
    private const val LIGHT = 0xfff5c8
    private const val NIGHT = 0x26131e

    fun render(mesh: CanvasMesh, age: Double) {
        val open = ease((age - 2) / 19)
        val lift = ease((age - 34) / 26)
        val strength = open * (1 - ease((age - 49) / 19))
        if (strength < .002) return
        val radius = 18.3 * (.43 + .57 * open + .41 * lift)
        val y = SolarEclipse.Y + 6 * (1 - ease((age - SolarEclipse.START) / 32))
        fun at(a: Double, d: Double, z: Double = .0) =
            Vec3(cos(a) * (radius + d), y + sin(a) * (radius + d), z)
        val step = PI / 12
        for (i in 0 until 24) {
            val a = PI / 2 + i * step
            val arrival = ease((age - 2 - minOf(i, 24 - i) * 1.06) / 10)
            val light = strength * arrival
            if (light <= .001) continue
            val major = i % 3 == 0
            val root = at(a, -.42 * light, -.32)
            val tip = at(a, (if (major) 15.0 else 6.6) * light, 2.6 * light)
            val head = at(a, 1.4 * light, -.5)
            for (side in -1..1 step 2) {
                val p = at(a + side * .044 * light, 1.7 * light)
                mesh.panel(root, head, tip, p, if (major) LIGHT else GOLD, NIGHT)
                mesh.stroke(p, tip, .16 * light, LIGHT, .0, GOLD)
                mesh.stroke(root, p, .17 * light, GOLD)
                val corner = at(a + side * step * .5, -2.42 * light, -.28)
                mesh.stroke(p, corner, .14 * light, GOLD, .052 * light, LIGHT)
            }
            mesh.stroke(head, tip, .27 * light, LIGHT, .0, GOLD)
            for (j in 0..5) {
                val b = a + step * j / 6
                val c = b + step / 6
                val end = -.4 * light
                mesh.stroke(at(b, end), at(c, end), .18 * light, LIGHT)
                if (j !in 1..4) continue
                mesh.stroke(at(b, -3.0 * light), at(c, -3.0 * light), .094 * light, GOLD)
                if (!mesh.crowded) mesh.grain(at(b, -.94 * light, -.12), .17 * light, LIGHT)
            }
        }
    }
}
