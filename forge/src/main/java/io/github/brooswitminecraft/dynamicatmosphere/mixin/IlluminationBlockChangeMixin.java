package io.github.brooswitminecraft.dynamicatmosphere.mixin;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.DynamicIllumination;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
abstract class IlluminationBlockChangeMixin {
    @Inject(method="setBlockState",at=@At("RETURN"))
    private void dynamicAtmosphere$invalidate(BlockPos pos,BlockState next,boolean moving,CallbackInfoReturnable<BlockState> cir) {
        LevelChunk chunk=(LevelChunk)(Object)this; BlockState previous=cir.getReturnValue();
        if(previous!=null && previous!=next) DynamicIllumination.blockChanged(chunk.getLevel(),pos,previous,next);
    }
}
