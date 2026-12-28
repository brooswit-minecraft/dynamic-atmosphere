package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereWaterTransitions;
import io.github.brooswitminecraft.dynamicatmosphere.WaterConsumptionHooks;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import io.github.brooswitminecraft.dynamicatmosphere.ForgeSmokeGameplay;
import io.github.brooswitminecraft.dynamicatmosphere.ForgeTerrainFacts;
import io.github.brooswitminecraft.dynamicatmosphere.VaporOverheadTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
abstract class LevelChunkWaterTransitionMixin {

    @WrapOperation(method = "setBlockState", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState dynamicAtmosphere$consumptionReceipt(LevelChunkSection section, int x, int y, int z,
        BlockState next, Operation<BlockState> original, @Local(argsOnly = true) BlockPos pos,
        @Share("waterConsumptionReceipt") LocalBooleanRef consumed) {
        BlockState prior=original.call(section,x,y,z,next);
        consumed.set(WaterConsumptionHooks.capturePalette((LevelChunk)(Object)this,pos,prior,next));
        return prior;
    }

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void dynamicAtmosphere$waterTransition(
        BlockPos pos,
        BlockState next,
        boolean moved,
        CallbackInfoReturnable<BlockState> callback,
        @Share("waterConsumptionReceipt") LocalBooleanRef consumed
    ) {
        // Capacity invalidation must also run for transport mutations whose emissions are suppressed.
        ForgeTerrainFacts.blockChanged((LevelChunk) (Object) this, pos, callback.getReturnValue(), next);
        VaporOverheadTerrain.blockChanged((LevelChunk) (Object) this, pos, callback.getReturnValue(), next);
        AtmosphereWaterTransitions.observe((LevelChunk) (Object) this, pos, callback.getReturnValue(), next, consumed.get());
        ForgeSmokeGameplay.observeMutation((LevelChunk) (Object) this, pos, callback.getReturnValue(), next);
    }
}
