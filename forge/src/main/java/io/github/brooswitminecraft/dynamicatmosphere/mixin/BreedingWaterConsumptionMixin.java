package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.brooswitminecraft.dynamicatmosphere.WaterConsumptionHooks;
import net.minecraft.world.entity.ai.goal.BreedGoal;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(BreedGoal.class)
abstract class BreedingWaterConsumptionMixin {
    @WrapMethod(method = "breed")
    private void dynamicAtmosphere$drinking(Operation<Void> original) {
        WaterConsumptionHooks.scoped(() -> { original.call(); });
    }
}
