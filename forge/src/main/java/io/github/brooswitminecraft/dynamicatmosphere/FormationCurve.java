package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;

/** Two joined quadratics share a slope at half fullness. Climate has most influence in between the endpoints. */
record FormationCurve(double halfChance, double fullChance, double climateWeight) {
    static FormationCurve parse(JsonObject json) {
        double half = AtmospherePack.decimal(json,"at_half_full",.02,0,1);
        double full = AtmospherePack.decimal(json,"at_full",.25,0,1);
        if (full < 4*half) throw new IllegalArgumentException("at_full must be at least four times at_half_full for an accelerating curve");
        return new FormationCurve(half,full,AtmospherePack.decimal(json,"climate_weight",.25,0,1));
    }

    double probability(double fullness, double climateDifference) {
        double fill = Math.clamp(fullness,0,1);
        double adjusted = fill + climateWeight*fill*(1-fill)*climateDifference;
        double upper = Math.max(0,2*adjusted-1);
        return 4*halfChance*adjusted*adjusted + (fullChance-4*halfChance)*upper*upper;
    }
}
