package io.github.brooswitminecraft.dynamicatmosphere;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import io.github.brooswitminecraft.dynamicatmosphere.mixin.CreateStressAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;

/** Only registered when Create is installed. Reads Create's cached stress snapshot in O(1) per part. */
final class CreateWoodDust {
    private static final TagKey<Block> WOODEN_KINETICS = TagKey.create(Registries.BLOCK,
        ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", "wooden_kinetics"));

    static boolean sample(ServerLevel level, LevelChunk chunk) {
        for (var entity : chunk.getBlockEntities().values()) {
            if (entity.isRemoved() || !entity.getBlockState().is(WOODEN_KINETICS)
                || !(entity instanceof KineticBlockEntity part)) continue;
            float speed = part.getSpeed();
            if (!Float.isFinite(speed) || speed == 0) continue;
            var stress = (CreateStressAccess) part;
            double expected = WoodDustYield.expected(speed, stress.dynamicatmosphere$currentStress(),
                stress.dynamicatmosphere$stressCapacity());
            int amount = (int) expected;
            if (level.random.nextDouble() < expected - amount) amount++;
            if (amount > 0) DynamicAtmosphereMod.emitMaterial(level, AtmosphereMaterial.DUST, part.getBlockPos(), amount);
        }
        return true;
    }

    private CreateWoodDust() {}
}
