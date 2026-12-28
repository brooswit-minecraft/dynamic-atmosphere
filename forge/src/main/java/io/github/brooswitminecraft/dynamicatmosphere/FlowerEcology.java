package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.TallGrassBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * What a cell of essence does to the plants in it. Only blocks in {@code species} ever spread or
 * grow this way. One attempt grows at most one plant and never replaces a flower or a solid block.
 */
record FlowerEcology(Action action, TagKey<Block> species, Block grass, double growChance, int reach, int tries,
                     int nearbyRadius, int maxNearby, int minLight) {
    /** A flower grows a child one color link closer to the essence, or a grass plant becomes a flower of its color. */
    enum Action { SPREAD, FLOWER_FROM_GRASS }

    static FlowerEcology parse(JsonObject json) {
        if (AtmospherePack.integer(json, "cost_on_success", 0, 0, AtmosphereGrid.MAX_STORED_AMOUNT) == 0)
            throw new IllegalArgumentException("Growing a flower must cost essence");
        var action = Action.valueOf(GsonHelper.getAsString(json, "action").toUpperCase(Locale.ROOT));
        Block grass = null;
        if (action == Action.FLOWER_FROM_GRASS) {
            grass = grassPlant(json, "replace");
        }
        return new FlowerEcology(action, blockTag(GsonHelper.getAsString(json, "species")), grass,
            AtmospherePack.decimal(json, "grow_chance", 1, 0, 1), AtmospherePack.integer(json, "reach", 3, 1, 8),
            AtmospherePack.integer(json, "tries", 8, 1, 32), AtmospherePack.integer(json, "nearby_radius", 4, 1, 8),
            AtmospherePack.integer(json, "max_nearby", 8, 1, Integer.MAX_VALUE), AtmospherePack.integer(json, "min_light", 8, 0, 15));
    }

    /** A one-block grass plant like short grass, so never the ground, another solid block, a flower or half a tall plant. */
    static Block grassPlant(JsonObject json, String key) {
        var id = ResourceLocation.parse(GsonHelper.getAsString(json, key));
        if (!BuiltInRegistries.BLOCK.containsKey(id)) throw new IllegalArgumentException("Unknown grass plant " + id);
        var block = BuiltInRegistries.BLOCK.get(id);
        if (!(block instanceof TallGrassBlock)) throw new IllegalArgumentException(id + " is not a one-block grass plant");
        return block;
    }

    static TagKey<Block> blockTag(String selector) {
        if (!selector.startsWith("#")) throw new IllegalArgumentException("Expected a block tag starting with #");
        return TagKey.create(Registries.BLOCK, ResourceLocation.parse(selector.substring(1)));
    }

    static TagKey<Block> flowersOf(String color) {
        return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", "essence_flowers/" + color));
    }

    static boolean upperHalf(BlockState state) {
        return state.getBlock() instanceof DoublePlantBlock && state.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER;
    }

    /** Returns true when the essence is spent, which includes the attempts that come to nothing by {@code grow_chance}. */
    boolean attempt(ServerLevel level, BlockPos origin, ColorGraph colors, String essence) {
        // The cell's own chunk can already be handed out while it is still being loaded. Then nothing in it is read yet.
        if (!LoadedWriteNeighborhood.readable(level, origin, 0)) return false;
        var influence = colors.colorOf(essence);
        if (influence == null) return false;
        return action == Action.SPREAD ? spread(level, origin, colors, influence) : flowerFromGrass(level, origin, influence);
    }

    private boolean spread(ServerLevel level, BlockPos origin, ColorGraph colors, String influence) {
        BlockPos parent = null;
        int seen = 0;
        for (int i = 0; i < 64; i++) {
            var pos = inCell(origin, i);
            var state = level.getBlockState(pos);
            if (state.is(species) && !upperHalf(state) && level.random.nextInt(++seen) == 0) parent = pos;
        }
        if (parent == null) return false;
        var parentState = level.getBlockState(parent);
        var color = colors.colors().stream().filter(c -> parentState.is(flowersOf(c))).findFirst().orElse(null);
        if (color == null) return false;
        var child = pick(colors.step(color, influence), level.random);
        if (child == null) return false;
        for (int i = 0; i < tries; i++) {
            int dx = level.random.nextInt(2 * reach + 1) - reach, dz = level.random.nextInt(2 * reach + 1) - reach;
            for (int dy : new int[] {0, 1, -1}) {
                var pos = parent.offset(dx, dy, dz);
                if (canGrow(level, pos, child, null)) return !grows(level.random) || place(level, pos, child);
            }
        }
        return false;
    }

    private boolean flowerFromGrass(ServerLevel level, BlockPos origin, String influence) {
        int start = level.random.nextInt(64), looked = 0;
        for (int i = 0; i < 64 && looked < tries; i++) {
            var pos = inCell(origin, (start + i) % 64);
            if (!level.getBlockState(pos).is(grass)) continue;
            looked++;
            var flower = pick(influence, level.random);
            if (flower == null) return false;
            if (canGrow(level, pos, flower, grass)) return !grows(level.random) || place(level, pos, flower);
        }
        return false;
    }

    private static BlockPos inCell(BlockPos origin, int index) {
        return origin.offset(index % 4, index / 16, index / 4 % 4);
    }

    boolean grows(RandomSource random) { return growChance >= 1 || random.nextDouble() < growChance; }

    /** Any one of the permitted species that has this color, or null when there is none. */
    private Block pick(String color, RandomSource random) {
        List<Block> found = new ArrayList<>();
        for (var holder : BuiltInRegistries.BLOCK.getTagOrEmpty(species))
            if (holder.is(flowersOf(color))) found.add(holder.value());
        return found.isEmpty() ? null : found.get(random.nextInt(found.size()));
    }

    /** Everything a look at a spot reads, and everything the change after it can touch. */
    int loadedRadius() { return Math.max(nearbyRadius, LoadedWriteNeighborhood.WRITE_RADIUS); }

    private boolean canGrow(ServerLevel level, BlockPos pos, Block flower, Block replaced) {
        if (!level.isInWorldBounds(pos) || !level.isInWorldBounds(pos.above())
            || !LoadedWriteNeighborhood.readable(level, pos, loadedRadius())) return false;
        var old = level.getBlockState(pos);
        if (replaced == null ? !old.isAir() : !old.is(replaced)) return false;
        if (flower instanceof DoublePlantBlock && !level.getBlockState(pos.above()).isAir()) return false;
        return flower.defaultBlockState().canSurvive(level, pos) && level.getRawBrightness(pos, 0) >= minLight && !crowded(level, pos);
    }

    private boolean crowded(ServerLevel level, BlockPos center) {
        int count = 0;
        for (var pos : BlockPos.betweenClosed(center.offset(-nearbyRadius, -1, -nearbyRadius), center.offset(nearbyRadius, 1, nearbyRadius))) {
            var state = level.getBlockState(pos);
            if (state.is(species) && !upperHalf(state) && ++count >= maxNearby) return true;
        }
        return false;
    }

    private static boolean place(ServerLevel level, BlockPos pos, Block flower) {
        var state = flower.defaultBlockState();
        var top = flower instanceof DoublePlantBlock ? state.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER) : null;
        return DynamicAtmosphereMod.packRules().quietly(() -> ExactChange.apply(level, pos, state, top));
    }
}
