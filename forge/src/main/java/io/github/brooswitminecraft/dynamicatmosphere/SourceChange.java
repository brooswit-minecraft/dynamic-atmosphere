package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;

/** The chance that a block turns into another one as it emits. Blocks outside {@code only} never change. */
record SourceChange(Block becomes, double chance, TagKey<Block> only) {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    static SourceChange parse(JsonObject json) {
        var id = ResourceLocation.parse(GsonHelper.getAsString(json, "block"));
        if (!BuiltInRegistries.BLOCK.containsKey(id)) throw new IllegalArgumentException("Unknown block " + id);
        return new SourceChange(BuiltInRegistries.BLOCK.get(id), AtmospherePack.decimal(json, "chance", 1, 0, 1),
            FlowerEcology.blockTag(GsonHelper.getAsString(json, "only")));
    }

    /** Emits and changes the block together, or does neither. */
    boolean emit(ForgeAtmospherePrototype runtime, ServerLevel level, BlockPos pos, BlockState state, String material, BlockPos target, int units) {
        if (level.getBlockState(pos) != state || !level.hasChunksAt(pos.offset(-1, 0, -1), pos.offset(1, 0, 1))) return false;
        var next = becomes.defaultBlockState();
        if (!next.canSurvive(level, pos) || !runtime.emitPack(level, target, material, units)) return false;
        if (DynamicAtmosphereMod.packRules().quietly(() -> replace(level, pos, state, next))) return true;
        runtime.consumeMaterial(level, AtmosphereMaterial.fromId(material), target, units);
        return false;
    }

    /** The upper half of a two-block plant goes first and without drops, so the plant is never seen as broken. */
    private static boolean replace(ServerLevel level, BlockPos pos, BlockState state, BlockState next) {
        var above = level.getBlockState(pos.above());
        boolean tall = state.getBlock() instanceof DoublePlantBlock && above.is(state.getBlock()) && FlowerEcology.upperHalf(above);
        if (tall && !level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), QUIET)) return false;
        if (level.setBlockAndUpdate(pos, next)) return true;
        if (tall) level.setBlock(pos.above(), above, QUIET);
        return false;
    }
}
