package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;

/** Water movement may not replace land plants; valid waterlogging is handled separately. */
public final class WaterPlantProtection {
    private static final TagKey<Block> PROTECTED = TagKey.create(Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", "water_protected_plants"));

    private WaterPlantProtection() {}

    public static boolean preventsReplacement(BlockState state, Fluid fluid) {
        if (!fluid.is(FluidTags.WATER)) return false;
        Block block = state.getBlock();
        return block instanceof BushBlock || block instanceof GrowingPlantBlock
                || block instanceof VineBlock || state.is(PROTECTED);
    }

    public static boolean preventsAdmission(BlockState state, Fluid fluid) {
        // Preserve the container's own admission policy for waterlogging.
        return !(state.getBlock() instanceof LiquidBlockContainer)
                && preventsReplacement(state, fluid);
    }
}
