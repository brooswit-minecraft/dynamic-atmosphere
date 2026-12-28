package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.brooswitminecraft.dynamicatmosphere.WaterConsumptionHooks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.ConcretePowderBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ConcretePowderBlock.class)
abstract class ConcreteWaterConsumptionMixin {
    @WrapMethod(method = "touchesLiquid")
    private static boolean dynamicAtmosphere$hardening(BlockGetter level, BlockPos pos, BlockState state,
                                                       Operation<Boolean> original) {
        return WaterConsumptionHooks.scoped(() -> original.call(level,pos,state));
    }
}
