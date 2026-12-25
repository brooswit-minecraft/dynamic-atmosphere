package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import io.github.brooswitminecraft.dynamicatmosphere.UndersideDrips;
import io.github.brooswitminecraft.dynamicatmosphere.client.OreGlints;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Rides vanilla's random animate-tick visits to drip from open liquid undersides and glint on ores. */
@Mixin(ClientLevel.class)
abstract class ClientLevelUndersideDripMixin {
    @Inject(method = "doAnimateTick", at = @At("TAIL"))
    private void dynamicAtmosphere$undersideDrip(int posX, int posY, int posZ, int range, RandomSource random,
            Block block, BlockPos.MutableBlockPos pos, CallbackInfo ci) {
        var level = (ClientLevel)(Object)this;
        UndersideDrips.animate(level, pos, level.random);
        OreGlints.animate(level, pos, level.random);
    }
}
