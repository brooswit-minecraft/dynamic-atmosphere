package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** Site conditions and the single resulting block state for a non-fluid cell rule. */
record BlockDeposition(Block support, TagKey<Block> supportTag, Exposure exposure,
                       boolean copyProperties, IntegerProperty increment, double minTemp, double maxTemp, double dailyVariation) {
    enum Exposure { ANY, AIR, WATER }
    private static final Direction[] FACES = Direction.values();

    static BlockDeposition parse(JsonObject json, ResourceLocation output, ResourceLocation input) {
        Block support = null;
        TagKey<Block> tag = null;
        if (json.has("support_block")) {
            String selector = GsonHelper.getAsString(json,"support_block");
            if (selector.startsWith("#")) tag = TagKey.create(Registries.BLOCK, ResourceLocation.parse(selector.substring(1)));
            else {
                var id = ResourceLocation.parse(selector);
                if (!BuiltInRegistries.BLOCK.containsKey(id)) throw new IllegalArgumentException("Unknown support " + id);
                support = BuiltInRegistries.BLOCK.get(id);
            }
        }
        var exposure = Exposure.valueOf(GsonHelper.getAsString(json,"exposed_to","any").toUpperCase(Locale.ROOT));
        boolean copy = GsonHelper.getAsBoolean(json,"copy_properties",false);
        IntegerProperty increment = null;
        if (json.has("increment_property")) {
            var name = GsonHelper.getAsString(json,"increment_property");
            var prop = BuiltInRegistries.BLOCK.get(output).getStateDefinition().getProperty(name);
            if (!output.equals(input) || !(prop instanceof IntegerProperty value))
                throw new IllegalArgumentException("increment_property requires a same-block integer property: " + name);
            increment = value;
        }
        if (json.has("fluid_units") && (support != null || tag != null || exposure != Exposure.ANY || copy || increment != null))
            throw new IllegalArgumentException("Deposition fields cannot be combined with fluid_units");
        double min = AtmospherePack.decimal(json,"min_temperature",-Double.MAX_VALUE,-Double.MAX_VALUE,Double.MAX_VALUE);
        double max = AtmospherePack.decimal(json,"max_temperature",Double.MAX_VALUE,-Double.MAX_VALUE,Double.MAX_VALUE);
        if (min > max) throw new IllegalArgumentException("Inverted deposition temperature range");
        double dailyVariation = AtmospherePack.decimal(json,"daily_temperature_variation",0.25,0,Double.MAX_VALUE);
        return new BlockDeposition(support,tag,exposure,copy,increment,min,max,dailyVariation);
    }

    boolean matchesInput(BlockState state, ResourceLocation input) {
        Block block = BuiltInRegistries.BLOCK.get(input);
        return block == Blocks.AIR ? state.isAir() : state.is(block);
    }

    boolean matchesSite(ServerLevel level, BlockPos pos) {
        if (minTemp != -Double.MAX_VALUE || maxTemp != Double.MAX_VALUE) {
            double temperature = LocalTemperature.at(level, pos, dailyVariation);
            if (temperature < minTemp || temperature > maxTemp) return false;
        }
        if (support != null || supportTag != null) {
            var below = level.getBlockState(pos.below());
            if (support != null && !below.is(support) || supportTag != null && !below.is(supportTag)) return false;
        }
        if (exposure == Exposure.ANY) return true;
        for (var face : FACES) {
            var neighbor = pos.relative(face);
            if (!level.isInWorldBounds(neighbor)) continue;
            var state = level.getBlockState(neighbor);
            if (exposure == Exposure.AIR ? state.isAir() : state.getFluidState().is(FluidTags.WATER)) return true;
        }
        return false;
    }

    BlockState result(BlockState old, Block output) {
        if (increment != null) {
            int next = old.getValue(increment) + 1;
            return increment.getPossibleValues().contains(next) ? old.setValue(increment,next) : null;
        }
        if (old.is(output)) return null;
        return copyProperties ? output.withPropertiesOf(old) : output.defaultBlockState();
    }
}
