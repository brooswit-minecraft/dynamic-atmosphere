package io.github.brooswitminecraft.dynamicatmosphere.qafixture.mixin;

import io.github.brooswitminecraft.dynamicatmosphere.qafixture.QaEntityWind;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Reports whether the mod's own push moved an entity. */
@Mixin(targets = "io.github.brooswitminecraft.dynamicatmosphere.EntityWindTargets")
public abstract class EntityWindTargetsMixin {
    @Inject(method = "apply", at = @At("RETURN"))
    private static void qaPushed(Entity entity, Vec3 current, long gameTime, CallbackInfoReturnable<Boolean> callback) {
        QaEntityWind.pushed(callback.getReturnValueZ());
    }
}
