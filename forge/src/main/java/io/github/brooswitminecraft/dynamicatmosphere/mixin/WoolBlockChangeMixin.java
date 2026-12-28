package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.brooswitminecraft.dynamicatmosphere.WoolColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Hears of a changed block where it is written. When something replaces the block again during the change,
 * setBlockState returns null although both changes happened, so its result can't be used for this.
 */
@Mixin(LevelChunk.class)
abstract class WoolBlockChangeMixin {
    @WrapOperation(method = "setBlockState", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState dynamicAtmosphere$woolChanged(LevelChunkSection section, int x, int y, int z, BlockState next,
        Operation<BlockState> original, @Local(argsOnly = true) BlockPos pos) {
        BlockState previous = original.call(section, x, y, z, next);
        WoolColors.blockChanged((LevelChunk) (Object) this, pos, previous, next);
        return previous;
    }
}
