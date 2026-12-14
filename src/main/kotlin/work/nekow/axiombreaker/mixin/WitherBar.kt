package work.nekow.axiombreaker.mixin

import net.minecraft.server.level.ServerBossEvent
import net.minecraft.world.entity.boss.wither.WitherBoss
import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.gen.Accessor

/** Read the existing tracked bar without running the wither's AI or creating a second bar. */
@Mixin(WitherBoss::class)
internal interface WitherBar {
    @Accessor("bossEvent")
    fun getAxiomBreakerBar(): ServerBossEvent
}
