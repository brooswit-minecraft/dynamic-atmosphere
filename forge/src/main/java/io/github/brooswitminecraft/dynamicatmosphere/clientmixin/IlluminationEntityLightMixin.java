package io.github.brooswitminecraft.dynamicatmosphere.clientmixin;
import io.github.brooswitminecraft.dynamicatmosphere.client.DynamicIlluminationClient;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderer.class)
abstract class IlluminationEntityLightMixin {
    @Inject(method="getPackedLightCoords",at=@At("RETURN"),cancellable=true)
    private void dynamicAtmosphere$entityLight(Entity entity,float tick,CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(DynamicIlluminationClient.packed(entity.level(),BlockPos.containing(entity.getLightProbePosition(tick)),cir.getReturnValueI()));
    }
}
