package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Add the environmental contributions in log-odds space for one continuous probability. */
record CondensationChance(double baseLogOdds, double fullnessWeight, double coolingWeight,
                          double altitudeWeight, double humidityWeight) {
    static CondensationChance parse(JsonObject json) {
        double base = AtmospherePack.decimal(json,"base_chance",.22,0,1);
        if (base == 0 || base == 1) throw new IllegalArgumentException("base_chance must lie strictly between 0 and 1");
        return new CondensationChance(Math.log(base / (1-base)),
            AtmospherePack.decimal(json,"fullness_weight",5.5,-32,32),
            AtmospherePack.decimal(json,"cooling_weight",2.8,-32,32),
            AtmospherePack.decimal(json,"altitude_weight",.45,-32,32),
            AtmospherePack.decimal(json,"humidity_weight",.8,-32,32));
    }

    double at(ServerLevel level, BlockPos pos, double fullness, double dailyVariation) {
        var climate = level.getBiome(pos).value().getModifiedClimateSettings();
        long time = level.dimensionType().fixedTime().orElse(level.getDayTime());
        double temperature = LocalTemperature.adjusted(climate.temperature(),time,dailyVariation);
        return probability(fullness,temperature,pos.getY()-level.getSeaLevel(),climate.downfall());
    }

    double probability(double fullness, double temperature, int aboveSeaLevel, double downfall) {
        double logOdds = baseLogOdds + fullnessWeight*(fullness-.5) + coolingWeight*(.5-temperature)
            + altitudeWeight*(aboveSeaLevel/64.0) + humidityWeight*(downfall-.5);
        return 1/(1+Math.exp(-logOdds));
    }
}
