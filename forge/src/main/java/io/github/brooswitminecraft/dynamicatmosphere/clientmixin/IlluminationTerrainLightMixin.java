package io.github.brooswitminecraft.dynamicatmosphere.clientmixin;
import io.github.brooswitminecraft.dynamicatmosphere.client.DynamicIlluminationClient;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Add transient block light to vanilla/NeoForge terrain light coordinates, retaining sky and emissive light. */
@Mixin(LevelRenderer.class)
abstract class IlluminationTerrainLightMixin {
    @Inject(method="getLightColor(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)I",at=@At("RETURN"),cancellable=true)
    private static void dynamicAtmosphere$light(BlockAndTintGetter access,BlockState state,BlockPos pos,CallbackInfoReturnable<Integer> cir) {
        Level level=access instanceof Level l?l:access instanceof IlluminationRenderRegionAccess r?r.dynamicAtmosphere$level():null;
        if(level!=null)cir.setReturnValue(DynamicIlluminationClient.packed(level,pos,cir.getReturnValueI()));
    }
}
