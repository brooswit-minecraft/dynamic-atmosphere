package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.brooswitminecraft.dynamicatmosphere.WaterConsumptionHooks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.FarmBlock;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(FarmBlock.class)
abstract class FarmWaterConsumptionMixin {
    // Includes FF's injected RETURN hydration charge.
    @WrapMethod(method = "isNearWater")
    private static boolean dynamicAtmosphere$hydration(LevelReader level, BlockPos pos, Operation<Boolean> original) {
        return WaterConsumptionHooks.scoped(() -> original.call(level,pos));
    }
}
