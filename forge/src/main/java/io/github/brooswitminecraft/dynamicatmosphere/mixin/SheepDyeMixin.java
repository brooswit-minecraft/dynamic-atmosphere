package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import io.github.brooswitminecraft.dynamicatmosphere.WoolColors;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.item.DyeColor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Sheep.class)
abstract class SheepDyeMixin {
    /** The sheep is reading its saved data. That sets its color too, and must keep its record. */
    @Unique private boolean dynamicAtmosphere$loading;

    @Inject(method = "readAdditionalSaveData", at = @At("HEAD"))
    private void dynamicAtmosphere$beforeLoading(CompoundTag tag, CallbackInfo callback) { dynamicAtmosphere$loading = true; }

    @Inject(method = "readAdditionalSaveData", at = @At("RETURN"))
    private void dynamicAtmosphere$afterLoading(CompoundTag tag, CallbackInfo callback) {
        dynamicAtmosphere$loading = false;
        WoolColors.sheepLoaded((Sheep) (Object) this);
    }

    @Inject(method = "setColor", at = @At("HEAD"))
    private void dynamicAtmosphere$colored(DyeColor color, CallbackInfo callback) {
        if (!dynamicAtmosphere$loading) WoolColors.sheepColored((Sheep) (Object) this, color);
    }
}
