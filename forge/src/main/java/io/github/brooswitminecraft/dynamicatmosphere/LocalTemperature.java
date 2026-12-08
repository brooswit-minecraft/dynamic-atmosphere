package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

final class LocalTemperature {
    private LocalTemperature() {}

    static double at(ServerLevel level, BlockPos pos, double dailyVariation) {
        return at(level, pos, dailyVariation, level.getDayTime());
    }

    static double at(ServerLevel level, BlockPos pos, double dailyVariation, long dayTime) {
        double biome = level.getBiome(pos).value().getModifiedClimateSettings().temperature();
        long time = level.dimensionType().fixedTime().orElse(dayTime);
        return adjusted(biome, time, dailyVariation);
    }

    static double adjusted(double biome, long time, double dailyVariation) {
        double phase = Math.floorMod(time, 24000L) * (2 * Math.PI / 24000);
        return biome + dailyVariation * Math.sin(phase);
    }
}
