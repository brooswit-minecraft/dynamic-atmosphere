package io.github.brooswitminecraft.dynamicatmosphere.qafixture.mixin;

import io.github.brooswitminecraft.dynamicatmosphere.PlayerWind;
import io.github.brooswitminecraft.dynamicatmosphere.qafixture.QaPlayerWind;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

/** Lets the test crosswind stand in for the sampled current; everything after the sample is the mod's own. */
@Mixin(targets = "io.github.brooswitminecraft.dynamicatmosphere.PlayerWindSender")
public abstract class PlayerWindSenderMixin implements QaPlayerWind.Sender {
    @Shadow @Final private Map<ServerPlayer, ?> lastSent;

    @Shadow private double[] sample(ServerPlayer player, ServerLevel level) { throw new AssertionError(); }

    @Shadow private double[] target(ServerPlayer player, ServerLevel level, PlayerWind.Mode mode) {
        throw new AssertionError();
    }

    @Override public double[] qaSample(ServerPlayer player, ServerLevel level) { return sample(player, level); }

    @Override public double[] qaTarget(ServerPlayer player, ServerLevel level, PlayerWind.Mode mode) {
        return target(player, level, mode);
    }

    @Override public Object qaLastSent(ServerPlayer player) { return lastSent.get(player); }

    @Inject(method = "tick", at = @At("HEAD"))
    private void qaObserve(ServerPlayer player, ServerLevel level, CallbackInfo callback) {
        QaPlayerWind.observe(this, player, level);
    }

    @Inject(method = "sample", at = @At("HEAD"), cancellable = true)
    private void qaCrosswind(ServerPlayer player, ServerLevel level, CallbackInfoReturnable<double[]> callback) {
        double[] wind = QaPlayerWind.sampleOverride(player, level);
        if (wind != null) callback.setReturnValue(wind);
    }
}
