package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Biome.class)
abstract class BiomeRainMixin {
    @Inject(method = "getPrecipitationAt", at = @At("RETURN"), cancellable = true)
    private void dynamicAtmosphere$replaceRain(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> result) {
        if (result.getReturnValue() == Biome.Precipitation.RAIN) result.setReturnValue(Biome.Precipitation.NONE);
    }
}
