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
import net.minecraft.world.level.material.Fluids;

/** Finite liquid levels shared with Flowing Fluids: 1..7 flowing, 8 source. */
record FluidExchange(int units, double minTemperature, double maxTemperature, double dailyVariation,
                     double maxFullness) {
    static FluidExchange parse(JsonObject json, AtmospherePack.Family family, String trigger, ResourceLocation block) {
        if (!json.has("fluid_units")) return null;
        boolean adding = family == AtmospherePack.Family.ATMOSPHERE_TO_BLOCK;
        if (!(adding || family == AtmospherePack.Family.BLOCK_TO_ATMOSPHERE && trigger.startsWith("sampled")))
            throw new IllegalArgumentException("fluid_units requires a cell output or sampled block input");
        if (!(BuiltInRegistries.BLOCK.get(block) instanceof LiquidBlock))
            throw new IllegalArgumentException("fluid_units requires a liquid block: " + block);
        if (json.has("replace")) throw new IllegalArgumentException("fluid_units uses air and matching liquid as targets");
        double min = AtmospherePack.decimal(json,"min_temperature",-Double.MAX_VALUE,-Double.MAX_VALUE,Double.MAX_VALUE);
        double max = AtmospherePack.decimal(json,"max_temperature",Double.MAX_VALUE,-Double.MAX_VALUE,Double.MAX_VALUE);
        double maxFill = AtmospherePack.decimal(json,"max_fullness",Double.MAX_VALUE,0,Double.MAX_VALUE);
        if (min > max || AtmospherePack.decimal(json,"min_fullness",0,0,Double.MAX_VALUE) > maxFill)
            throw new IllegalArgumentException("Inverted temperature or fullness range");
        return new FluidExchange(AtmospherePack.integer(json,"fluid_units",1,1,8),min,max,
            AtmospherePack.decimal(json,"daily_temperature_variation",0.25,0,Double.MAX_VALUE),maxFill);
    }

    double temperature(double biome, long dayTime) {
        double phase = Math.floorMod(dayTime, 24000L) * (2 * Math.PI / 24000);
        return biome + dailyVariation * Math.sin(phase);
    }

    boolean matches(ServerLevel level, BlockPos pos) {
        double biome = level.getBiome(pos).value().getModifiedClimateSettings().temperature();
        long time = level.dimensionType().fixedTime().orElse(level.getDayTime());
        double temperature = temperature(biome,time);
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
        AtmosphereFluidTransport.enter();
        try {
            return level.setBlockAndUpdate(pos,next);
        } finally {
            AtmosphereFluidTransport.exit();
        }
    }

    boolean deposit(ServerLevel level, BlockPos origin, ResourceLocation id) {
        Block liquid = BuiltInRegistries.BLOCK.get(id);
        if (liquid == Blocks.WATER && level.dimensionType().ultraWarm()) return false;
        int offset = level.random.nextInt(64);
        BlockPos air = null;
        for (int i=0; i<64; i++) {
            int index = (offset+i)%64;
            BlockPos pos = origin.offset(index%4,index/16,index/4%4);
            if (!level.isInWorldBounds(pos)) continue;
            var old = level.getBlockState(pos);
            if (air != null && old.isAir()) continue;
            var next = change(old,liquid,units);
            if (next == null || !level.hasChunksAt(pos.offset(-1,-1,-1),pos.offset(1,1,1)) || !matches(level,pos)) continue;
            if (old.isAir()) air = pos;
            else return write(level,pos,next);
        }
        if (air == null) return false;
        var next = change(level.getBlockState(air),liquid,units);
        return next != null && write(level,air,next);
    }
}
