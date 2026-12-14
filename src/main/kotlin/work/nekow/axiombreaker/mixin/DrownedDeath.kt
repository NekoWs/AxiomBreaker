package work.nekow.axiombreaker.mixin

import net.minecraft.world.entity.LivingEntity
import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo
import work.nekow.axiombreaker.Apparition

/** Event 60 only emits the vanilla death cloud. The server sends it just
 * before removing the body, after the spell's death confirmation. */
@Mixin(LivingEntity::class)
internal abstract class DrownedDeath {
    @Inject(method = ["handleEntityEvent"], at = [At("HEAD")], cancellable = true)
    private fun axiomBreakerDeath(event: Byte, ci: CallbackInfo) {
        val self: Any = this
        if (event.toInt() == 60 && self is LivingEntity &&
            (Apparition.shattered(self) || Apparition.erasedCorpse(self))) ci.cancel()
    }
}
