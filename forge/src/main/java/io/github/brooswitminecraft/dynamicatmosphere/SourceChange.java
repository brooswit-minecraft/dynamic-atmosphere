package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;

/** The chance that a block turns into a one-block grass plant as it emits. Blocks outside {@code only} never change. */
record SourceChange(Block becomes, double chance, TagKey<Block> only) {
    static SourceChange parse(JsonObject json) {
        return new SourceChange(FlowerEcology.grassPlant(json, "block"), AtmospherePack.decimal(json, "chance", 1, 0, 1),
            FlowerEcology.blockTag(GsonHelper.getAsString(json, "only")));
    }

    /** Emits and changes the block together, or does neither. A block that can't be put back counts as changed. */
    boolean emit(ForgeAtmospherePrototype runtime, ServerLevel level, BlockPos pos, BlockState state, String material, BlockPos target, int units) {
        if (level.getBlockState(pos) != state || !level.hasChunksAt(pos.offset(-1, 0, -1), pos.offset(1, 0, 1))
            || !LoadedWriteNeighborhood.ready(level, pos)) return false;
        var next = becomes.defaultBlockState();
        // All of it has to fit, so that taking it back takes back exactly what was added.
        if (!next.canSurvive(level, pos)
            || !ForgeAtmospherePrototype.hasExactHeadroom(runtime.packCell(level, target, material).amount(), units)
            || !runtime.emitPack(level, target, material, units)) return false;
        var above = level.getBlockState(pos.above());
        boolean tall = state.getBlock() instanceof DoublePlantBlock && above.is(state.getBlock()) && FlowerEcology.upperHalf(above);
        if (DynamicAtmosphereMod.packRules().quietly(() ->
            ExactChange.apply(level, pos, next, tall ? Blocks.AIR.defaultBlockState() : null))) return true;
        runtime.consumeMaterial(level, AtmosphereMaterial.fromId(material), target, units);
        return false;
    }
}
