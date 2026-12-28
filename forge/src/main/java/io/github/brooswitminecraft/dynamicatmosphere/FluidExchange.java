package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;

/** Finite liquid levels shared with Flowing Fluids: 1..7 flowing, 8 source. */
record FluidExchange(int units, double minTemperature, double maxTemperature, double dailyVariation,
                     double maxFullness, CondensationChance condensation, FormationCurve formationCurve) {
    static FluidExchange parse(JsonObject json, AtmospherePack.Family family, String trigger, ResourceLocation block) {
        CondensationChance condensation = null;
        FormationCurve formationCurve = null;
        if (json.has("condensation_chance")) {
            if (family != AtmospherePack.Family.ATMOSPHERE_TO_BLOCK || !json.has("fluid_units"))
                throw new IllegalArgumentException("condensation_chance requires a fluid output rule");
            for (String limit : java.util.List.of("min_temperature","max_temperature","min_fullness","max_fullness"))
                if (json.has(limit)) throw new IllegalArgumentException("condensation_chance conflicts with " + limit);
            var model = json.getAsJsonObject("condensation_chance");
            condensation = CondensationChance.parse(model);
            if (model.has("formation_curve")) formationCurve = FormationCurve.parse(model.getAsJsonObject("formation_curve"));
        }
        if (!json.has("fluid_units")) return null;
        boolean adding = family == AtmospherePack.Family.ATMOSPHERE_TO_BLOCK;
        if (!(adding || (family == AtmospherePack.Family.BLOCK_TO_ATMOSPHERE || family == AtmospherePack.Family.BLOCK_TO_CLOUD_ATMOSPHERE) && (trigger.startsWith("sampled") || trigger.equals("fluid_flow"))))
            throw new IllegalArgumentException("fluid_units requires a cell output, sampled block input or fluid_flow input");
        if (!(BuiltInRegistries.BLOCK.get(block) instanceof LiquidBlock))
            throw new IllegalArgumentException("fluid_units requires a liquid block: " + block);
        if (json.has("replace")) throw new IllegalArgumentException("fluid_units uses air and matching liquid as targets");
        double min = AtmospherePack.decimal(json,"min_temperature",-Double.MAX_VALUE,-Double.MAX_VALUE,Double.MAX_VALUE);
        double max = AtmospherePack.decimal(json,"max_temperature",Double.MAX_VALUE,-Double.MAX_VALUE,Double.MAX_VALUE);
        double maxFill = AtmospherePack.decimal(json,"max_fullness",Double.MAX_VALUE,0,Double.MAX_VALUE);
        if (min > max || AtmospherePack.decimal(json,"min_fullness",0,0,Double.MAX_VALUE) > maxFill)
            throw new IllegalArgumentException("Inverted temperature or fullness range");
        boolean all = "all".equals(json.get("fluid_units").getAsString());
        if (all && (family != AtmospherePack.Family.BLOCK_TO_CLOUD_ATMOSPHERE || json.has("amount")))
            throw new IllegalArgumentException("fluid_units=all requires a cloud rule with amount determined by the source");
        return new FluidExchange(all ? 0 : AtmospherePack.integer(json,"fluid_units",1,1,8),min,max,
            AtmospherePack.decimal(json,"daily_temperature_variation",0.25,0,Double.MAX_VALUE),maxFill,condensation,formationCurve);
    }

    double formationChance(ServerLevel level, BlockPos center, double fullness) {
        return condensation.formationAt(level,center,fullness,dailyVariation,formationCurve);
    }

    boolean drainsWholeBlock() { return units == 0; }

    int unitsToRemove(BlockState source) {
        return drainsWholeBlock() ? source.getFluidState().getAmount() : units;
    }

    double temperature(double biome, long dayTime) {
        return LocalTemperature.adjusted(biome,dayTime,dailyVariation);
    }

    boolean matches(ServerLevel level, BlockPos pos) {
        double temperature = LocalTemperature.at(level,pos,dailyVariation);
        return acceptsTemperature(temperature);
    }

    boolean acceptsTemperature(double temperature) {
        return temperature >= minTemperature && temperature <= maxTemperature;
    }

    /** Returns null when the whole signed transfer cannot fit or the block is ineligible. */
    static BlockState change(BlockState old, Block liquid, int delta) {
        if (!(liquid instanceof LiquidBlock) || !(liquid.defaultBlockState().getFluidState().getType() instanceof FlowingFluid fluid))
            return null;
        if (!old.is(liquid) && !old.isAir()) return null;
        int current = old.isAir() ? 0 : old.getFluidState().getAmount();
        int next = current + delta;
        if (next < 0 || next > 8 || next == current) return null;
        if (next == 0) return Blocks.AIR.defaultBlockState();
        return (next == 8 ? fluid.getSource(false) : fluid.getFlowing(next,false)).createLegacyBlock();
    }

    static boolean write(ServerLevel level, BlockPos pos, BlockState next) {
        if (!LoadedWriteNeighborhood.ready(level,pos)) return false;
        AtmosphereFluidTransport.enter();
        try {
            return level.setBlockAndUpdate(pos,next);
        } finally {
            AtmosphereFluidTransport.exit();
        }
    }

    /** Whether a drop could not fall into {@code pos}: something solid or liquid is there. */
    static boolean holds(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return !state.isAir() && (!state.getFluidState().isEmpty() || !state.getCollisionShape(level,pos).isEmpty());
    }

    /**
     * Turns {@code paid} material into {@link #units} levels of liquid. Liquid already in the cell with
     * room takes them at once, and so does air on top of something that holds it. From anywhere else
     * they fall as one {@link FallingCondensation}. False, with nothing changed, when none of that works.
     */
    boolean deposit(ServerLevel level, BlockPos origin, AtmospherePack.Rule rule, int paid) {
        Block liquid = BuiltInRegistries.BLOCK.get(rule.target());
        if (liquid == Blocks.WATER && level.dimensionType().ultraWarm()) return false;
        if (!LoadedWriteNeighborhood.sourceReady(level,origin)) return false;
        int offset = level.random.nextInt(64);
        BlockPos air = null;
        for (int i=0; i<64; i++) {
            int index = (offset+i)%64;
            BlockPos pos = origin.offset(index%4,index/16,index/4%4);
            if (!level.isInWorldBounds(pos)) continue;
            var old = level.getBlockState(pos);
            if (air != null && old.isAir()) continue;
            var next = change(old,liquid,units);
            if (next == null || !level.hasChunksAt(pos.offset(-1,-1,-1),pos.offset(1,1,1))
                || !LoadedWriteNeighborhood.ready(level,pos) || (condensation == null && !matches(level,pos))) continue;
            if (old.isAir()) air = pos;
            else return write(level,pos,next);
        }
        if (air == null) return false;
        if (DynamicAtmosphereServerConfig.snapshot().fallingLiquid().enabled() && !holds(level,air.below())) {
            return liquid instanceof LiquidBlock falling && FallingCondensation.spawn(level,air,falling,
                new LiquidLoad(units,paid),rule.material(),rule.id().toString());
        }
        var next = change(level.getBlockState(air),liquid,units);
        return next != null && write(level,air,next);
    }
}
