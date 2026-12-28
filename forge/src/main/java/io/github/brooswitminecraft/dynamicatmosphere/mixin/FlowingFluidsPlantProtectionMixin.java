package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import io.github.brooswitminecraft.dynamicatmosphere.WaterPlantProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional Flowing Fluids direct writes skip the usual canHoldFluid query. */
@Pseudo
@Mixin(targets = "traben.flowing_fluids.FFFluidUtils", remap = false)
abstract class FlowingFluidsPlantProtectionMixin {
    @Inject(method = "setFluidStateAtPosToNewAmount", at = @At("HEAD"), cancellable = true)
    private static void dynamicAtmosphere$protectAmount(LevelAccessor level, BlockPos pos, Fluid fluid,
                                                        int amount, CallbackInfoReturnable<Boolean> cir) {
        if (WaterPlantProtection.preventsAdmission(level.getBlockState(pos), fluid))
            cir.setReturnValue(false);
    }

    @Inject(method = "removeAllFluidAtPos", at = @At("HEAD"), cancellable = true)
    private static void dynamicAtmosphere$protectRemoval(LevelAccessor level, BlockPos pos, Fluid fluid,
                                                         CallbackInfoReturnable<Boolean> cir) {
        if (WaterPlantProtection.preventsAdmission(level.getBlockState(pos), fluid))
            cir.setReturnValue(false);
    }
}
