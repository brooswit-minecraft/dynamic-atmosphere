package io.github.brooswitminecraft.dynamicatmosphere.clientmixin;

import io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldIlluminationClient;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public abstract class WorldLightBlockChangeMixin {
    @Inject(method="sendBlockUpdated",at=@At("TAIL"))
    private void atmosphere$staticBlockChanged(BlockPos pos,BlockState oldState,BlockState newState,int flags,CallbackInfo ci) {
        if(oldState!=newState) WorldIlluminationClient.blockChanged((ClientLevel)(Object)this,pos,oldState,newState);
    }
}
