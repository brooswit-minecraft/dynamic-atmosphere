package io.github.brooswitminecraft.dynamicatmosphere.mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.DynamicIllumination;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;

/** Only ordinary natural spawn-placement predicates see transient light. */
@Mixin(SpawnPlacements.class)
abstract class IlluminationSpawnScopeMixin {
    @WrapMethod(method="checkSpawnRules")
    private static boolean dynamicAtmosphere$scope(EntityType<?> type, ServerLevelAccessor level, MobSpawnType spawn, BlockPos pos, RandomSource random, Operation<Boolean> original) {
        boolean previous=DynamicIllumination.naturalSpawn(spawn==MobSpawnType.NATURAL);
        try { return original.call(type,level,spawn,pos,random); }
        finally { DynamicIllumination.naturalSpawn(previous); }
    }
}
