package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brooswitminecraft.dynamicatmosphere.WaterConsumptionHooks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** The exact helper and actual direct mutation sites in FF1.0.6 and 1.0.8. */
@Pseudo
@Mixin(targets = "traben.flowing_fluids.FFFluidUtils", remap = false)
abstract class FlowingFluidsConsumptionMixin {
    @WrapMethod(method = "removeAmountFromFluidAtPosWithRemainder")
    private static int dynamicAtmosphere$consumed(LevelAccessor level, BlockPos pos, Fluid fluid,
                                                 int amount, Operation<Integer> original) {
        return WaterConsumptionHooks.consume(level,pos,fluid,amount,() -> original.call(level,pos,fluid,amount));
    }

    @WrapOperation(method = {"setFluidStateAtPosToNewAmount","removeAllFluidAtPos"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/LevelAccessor;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private static boolean dynamicAtmosphere$directWrite(LevelAccessor level, BlockPos pos, BlockState state,
                                                         int flags, Operation<Boolean> original) {
        return WaterConsumptionHooks.write(level,pos,state,() -> original.call(level,pos,state,flags),() -> false);
    }

    @WrapOperation(method = {"setFluidStateAtPosToNewAmount","removeAllFluidAtPos"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/BucketPickup;pickupBlock(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack dynamicAtmosphere$waterloggedWrite(BucketPickup block, Player player,
        LevelAccessor level, BlockPos pos, BlockState state, Operation<ItemStack> original) {
        return WaterConsumptionHooks.write(level,pos,null,() -> original.call(block,player,level,pos,state),() -> ItemStack.EMPTY);
    }
}
