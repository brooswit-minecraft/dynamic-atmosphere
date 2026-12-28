package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.brooswitminecraft.dynamicatmosphere.WaterConsumptionHooks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** The exact helper used by FF1.0.6 and 1.0.8's farmland/breeding/concrete consumers. */
@Pseudo
@Mixin(targets = "traben.flowing_fluids.FFFluidUtils", remap = false)
abstract class FlowingFluidsConsumptionMixin {
    @WrapMethod(method = "removeAmountFromFluidAtPosWithRemainder")
    private static int dynamicAtmosphere$consumed(LevelAccessor level, BlockPos pos, Fluid fluid,
                                                 int amount, Operation<Integer> original) {
        return WaterConsumptionHooks.consume(level,pos,fluid,() -> original.call(level,pos,fluid,amount));
    }
}
