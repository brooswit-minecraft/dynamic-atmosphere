package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import io.github.brooswitminecraft.layeredslopes.LayerMath;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.DoubleSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** Site conditions and the single resulting block state for a non-fluid cell rule. */
record BlockDeposition(Block support, TagKey<Block> supportTag, Exposure exposure,
                       boolean copyProperties, IntegerProperty increment, double minTemp, double maxTemp, double dailyVariation,
                       Map<Block,Block> alsoConvert, Moisture moisture, double wetVapor, int maxLayers, boolean layeredSnow) {
    enum Exposure { ANY, AIR, WATER }
    /** WET and DRY are exact opposites, so at most one of two such rules can apply to a block. */
    enum Moisture { ANY, WET, DRY }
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
        var also = alsoConvert(json, input);
        if (increment != null && !also.isEmpty())
            throw new IllegalArgumentException("also_convert cannot be combined with increment_property");
        if (json.has("fluid_units") && (support != null || tag != null || exposure != Exposure.ANY || copy || increment != null || json.has("also_convert")))
            throw new IllegalArgumentException("Deposition fields cannot be combined with fluid_units");
        var moisture = Moisture.valueOf(GsonHelper.getAsString(json,"moisture","any").toUpperCase(Locale.ROOT));
        double wetVapor = AtmospherePack.decimal(json,"wet_vapor_fullness",0.5,Double.MIN_VALUE,Double.MAX_VALUE);
        if (json.has("wet_vapor_fullness") && moisture == Moisture.ANY)
            throw new IllegalArgumentException("wet_vapor_fullness requires moisture wet or dry");
        int maxLayers = AtmospherePack.integer(json,"settle_layers",0,1,LayerMath.MAX_LAYERS);
        if (maxLayers > 0) {
            if (BuiltInRegistries.BLOCK.get(input) != Blocks.AIR || copy || increment != null || json.has("also_convert"))
                throw new IllegalArgumentException("settle_layers replaces air only and decides the block state itself");
            if (BuiltInRegistries.BLOCK.containsKey(output) && !(BuiltInRegistries.BLOCK.get(output) instanceof LayeredBlock))
                throw new IllegalArgumentException("settle_layers requires a Layered Blocks layer: " + output);
        }
        if (json.has("fluid_units") && (moisture != Moisture.ANY || maxLayers > 0))
            throw new IllegalArgumentException("Deposition fields cannot be combined with fluid_units");
        boolean layeredSnow = GsonHelper.getAsBoolean(json, "layered_snow", false);
        if (layeredSnow && (!output.equals(ResourceLocation.withDefaultNamespace("snow"))
            || !(input.equals(ResourceLocation.withDefaultNamespace("air")) && increment == null
                || input.equals(output) && "layers".equals(increment == null ? "" : increment.getName()))
            || copy || json.has("also_convert") || maxLayers > 0 || json.has("fluid_units")))
            throw new IllegalArgumentException("layered_snow requires air to snow or snow to snow increment layers");
        double min = AtmospherePack.decimal(json,"min_temperature",-Double.MAX_VALUE,-Double.MAX_VALUE,Double.MAX_VALUE);
        double max = AtmospherePack.decimal(json,"max_temperature",Double.MAX_VALUE,-Double.MAX_VALUE,Double.MAX_VALUE);
        if (min > max) throw new IllegalArgumentException("Inverted deposition temperature range");
        double dailyVariation = AtmospherePack.decimal(json,"daily_temperature_variation",0.25,0,Double.MAX_VALUE);
        return new BlockDeposition(support,tag,exposure,copy,increment,min,max,dailyVariation,also,moisture,wetVapor,maxLayers,layeredSnow);
    }

    /** Further input and output pairs that share this rule's one check, chance and cost. */
    private static Map<Block,Block> alsoConvert(JsonObject json, ResourceLocation input) {
        if (!json.has("also_convert")) return Map.of();
        var pairs = new HashMap<Block,Block>();
        for (var element : GsonHelper.getAsJsonArray(json,"also_convert")) {
            var pair = GsonHelper.convertToJsonObject(element,"also_convert entry");
            var from = ResourceLocation.parse(GsonHelper.getAsString(pair,"replace"));
            var to = ResourceLocation.parse(GsonHelper.getAsString(pair,"block"));
            boolean required = GsonHelper.getAsBoolean(pair,"required",true);
            boolean known = true;
            for (var id : new ResourceLocation[] {from, to}) if (!BuiltInRegistries.BLOCK.containsKey(id)) {
                if (required) throw new IllegalArgumentException("Unknown also_convert block " + id);
                known = false;
            }
            if (from.equals(to)) throw new IllegalArgumentException("also_convert changes nothing: " + from);
            if (!known) continue;
            var block = BuiltInRegistries.BLOCK.get(from);
            if (from.equals(input) || pairs.put(block,BuiltInRegistries.BLOCK.get(to)) != null)
                throw new IllegalArgumentException("Block listed twice as a deposition input: " + from);
        }
        return Map.copyOf(pairs);
    }

    boolean matchesInput(BlockState state, ResourceLocation input) {
        Block block = BuiltInRegistries.BLOCK.get(input);
        return (block == Blocks.AIR ? state.isAir() : state.is(block)) || alsoConvert.containsKey(state.getBlock());
    }

    /** The output for this input: its own pair's block, or the rule's main one. */
    Block output(BlockState input, Block main) {
        return alsoConvert.getOrDefault(input.getBlock(), main);
    }

    /**
     * {@code vaporFullness} is the vapor sharing the rule's cell, asked for only when moisture matters and no
     * water touches the block.
     */
    boolean matchesSite(ServerLevel level, BlockPos pos, DoubleSupplier vaporFullness) {
        if (minTemp != -Double.MAX_VALUE || maxTemp != Double.MAX_VALUE) {
            double temperature = LocalTemperature.at(level, pos, dailyVariation);
            if (temperature < minTemp || temperature > maxTemp) return false;
        }
        if (support != null || supportTag != null) {
            var below = level.getBlockState(pos.below());
            if (support != null && !below.is(support) || supportTag != null && !below.is(supportTag)) return false;
        }
        if (exposure == Exposure.ANY && moisture == Moisture.ANY) return true;
        boolean air = false, water = false;
        for (var face : FACES) {
            var neighbor = pos.relative(face);
            if (!level.isInWorldBounds(neighbor) || !level.isLoaded(neighbor)) continue;
            var state = level.getBlockState(neighbor);
            air |= state.isAir();
            water |= state.getFluidState().is(FluidTags.WATER);
            if (moisture == Moisture.ANY && (exposure == Exposure.AIR ? air : water)) return true;
        }
        return matchesNeighbors(air, water, vaporFullness);
    }

    boolean matchesNeighbors(boolean air, boolean water, DoubleSupplier vaporFullness) {
        if (exposure == Exposure.AIR && !air || exposure == Exposure.WATER && !water) return false;
        if (moisture == Moisture.ANY) return true;
        boolean wet = water || (air || maxLayers > 0) && vaporFullness.getAsDouble() >= wetVapor;
        return wet == (moisture == Moisture.WET);
    }

    /** What a layer of {@code layer} would find at {@code pos}, for every rule that lays one. */
    static DirtLayerDeposition.Spot spot(BlockGetter level, BlockPos pos, BlockState state, Block layer) {
        if (!state.getFluidState().isEmpty() || !state.isAir() && !state.is(layer)) return DirtLayerDeposition.Spot.other();
        var below = level.getBlockState(pos.below());
        var held = DirtLayerDeposition.held(below.isAir(), firm(level, below, pos.below(), Direction.UP),
            () -> firm(level, level.getBlockState(pos.above()), pos.above(), Direction.DOWN));
        return state.isAir() ? DirtLayerDeposition.Spot.air(held)
            : DirtLayerDeposition.Spot.dirtLayer(state.getValue(LayeredBlock.ANCHOR), state.getValue(LayeredBlock.LAYERS), held);
    }

    private static boolean firm(BlockGetter level, BlockState state, BlockPos pos, Direction face) {
        return state.getFluidState().isEmpty() && state.isFaceSturdy(level, pos, face);
    }

    BlockState result(BlockState old, Block output) {
        if (layeredSnow) return SnowDeposition.result(old, output, increment != null);
        if (increment != null) {
            int next = old.getValue(increment) + 1;
            return increment.getPossibleValues().contains(next) ? old.setValue(increment,next) : null;
        }
        if (old.is(output)) return null;
        return copyProperties ? output.withPropertiesOf(old) : output.defaultBlockState();
    }
}
