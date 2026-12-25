package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import io.github.brooswitminecraft.dynamicatmosphere.WoolColors;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.item.DyeColor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Sheep.class)
abstract class SheepDyeMixin {
    @Inject(method = "setColor", at = @At("HEAD"))
    private void dynamicAtmosphere$colored(DyeColor color, CallbackInfo callback) {
        WoolColors.sheepColored((Sheep) (Object) this, color);
    }
}
