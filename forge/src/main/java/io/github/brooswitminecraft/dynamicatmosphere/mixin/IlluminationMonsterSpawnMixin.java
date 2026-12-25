package io.github.brooswitminecraft.dynamicatmosphere.mixin;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereServerConfig;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.DynamicIllumination;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Preserve vanilla's dimension thresholds, sky and random sampling, only supplying brighter block light. */
@Mixin(Monster.class)
abstract class IlluminationMonsterSpawnMixin {
    private static int combined(ServerLevelAccessor level,BlockPos pos,int original) {
        return DynamicIllumination.spawning() && DynamicAtmosphereServerConfig.dynamicSpawnLights()
            ? Math.max(original,DynamicIllumination.gameplayLight(level.getLevel(),pos)):original;
    }
    @WrapOperation(method="isDarkEnoughToSpawn",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/ServerLevelAccessor;getBrightness(Lnet/minecraft/world/level/LightLayer;Lnet/minecraft/core/BlockPos;)I"))
    private static int dynamicAtmosphere$block(ServerLevelAccessor level,LightLayer layer,BlockPos pos,Operation<Integer> original) {
        int light=original.call(level,layer,pos);return layer==LightLayer.BLOCK?combined(level,pos,light):light;
    }
    @WrapOperation(method="isDarkEnoughToSpawn",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/ServerLevelAccessor;getMaxLocalRawBrightness(Lnet/minecraft/core/BlockPos;I)I"))
    private static int dynamicAtmosphere$thunder(ServerLevelAccessor level,BlockPos pos,int darkness,Operation<Integer> original) {
        return combined(level,pos,original.call(level,pos,darkness));
    }
    @WrapOperation(method="isDarkEnoughToSpawn",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/ServerLevelAccessor;getMaxLocalRawBrightness(Lnet/minecraft/core/BlockPos;)I"))
    private static int dynamicAtmosphere$normal(ServerLevelAccessor level,BlockPos pos,Operation<Integer> original) {
        return combined(level,pos,original.call(level,pos));
    }
}
