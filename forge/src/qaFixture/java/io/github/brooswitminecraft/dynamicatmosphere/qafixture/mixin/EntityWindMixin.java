package io.github.brooswitminecraft.dynamicatmosphere.qafixture.mixin;

import io.github.brooswitminecraft.dynamicatmosphere.qafixture.QaEntityWind;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Lets the test crosswind stand in for an entity's current, and watches each entity's wind step. */
@Mixin(targets = "io.github.brooswitminecraft.dynamicatmosphere.ForgeAtmospherePrototype")
public abstract class EntityWindMixin {
    @Inject(method = "currentAt", at = @At("HEAD"), cancellable = true)
    private static void qaCrosswind(Entity entity, ServerLevel level, CallbackInfoReturnable<Vec3> callback) {
        var current = QaEntityWind.currentOverride(entity, level);
        if (current != null) callback.setReturnValue(current);
    }

    // TAIL is the end of the non-player path only: players, spectators and riders return earlier.
    @Inject(method = "onMomentumEntityTick", at = @At("TAIL"))
    private void qaObserve(EntityTickEvent.Post event, CallbackInfo callback) {
        if (event.getEntity().level() instanceof ServerLevel level) QaEntityWind.observe(event.getEntity(), level);
    }
}
