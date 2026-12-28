package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import io.github.brooswitminecraft.dynamicatmosphere.WaterPlantProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FlowingFluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FlowingFluid.class)
abstract class WaterPlantAdmissionMixin {
    // Used by vanilla spread and Flowing Fluids' normal and fit-override searches.
    @Inject(method = "canHoldFluid", at = @At("HEAD"), cancellable = true)
    private void dynamicAtmosphere$protectPlant(BlockGetter level, BlockPos pos, BlockState state,
                                                 Fluid fluid, CallbackInfoReturnable<Boolean> cir) {
        if (WaterPlantProtection.preventsAdmission(state, fluid)) cir.setReturnValue(false);
    }
}
