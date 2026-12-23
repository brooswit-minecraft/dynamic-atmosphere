package io.github.brooswitminecraft.dynamicatmosphere.clientmixin;

import com.mojang.blaze3d.platform.NativeImage;
import io.github.brooswitminecraft.dynamicatmosphere.client.PitchDarknessClient;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Narrow lightmap hook: vanilla computes all 256 pixels (sky darkening, flicker, Night Vision,
 * Darkness, gamma) as usual, and only the finished image is adjusted just before it is uploaded.
 * Nothing in vanilla's calculation is replaced or cancelled.
 */
@Mixin(LightTexture.class)
abstract class LightTextureDarknessMixin {
    @Shadow @Final private NativeImage lightPixels;

    @Inject(method = "updateLightTexture", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/texture/DynamicTexture;upload()V"))
    private void dynamicAtmosphere$pitchBlack(float partialTicks, CallbackInfo callback) {
        PitchDarknessClient.darkenLightmap(lightPixels, partialTicks);
    }
}
