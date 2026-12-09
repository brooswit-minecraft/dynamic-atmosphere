package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import io.github.brooswitminecraft.dynamicatmosphere.WaterRain;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
abstract class LocalRainMixin {
    @Inject(method = "isRainingAt", at = @At("HEAD"), cancellable = true)
    private void dynamicAtmosphere$rainColumn(BlockPos pos, CallbackInfoReturnable<Boolean> result) {
        result.setReturnValue(WaterRain.at((Level)(Object)this,pos));
    }
}
