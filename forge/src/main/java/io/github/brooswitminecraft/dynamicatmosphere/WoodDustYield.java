package io.github.brooswitminecraft.dynamicatmosphere;

final class WoodDustYield {
    static double expected(float speed, float stress, float capacity) {
        if (!Float.isFinite(speed) || speed == 0) return 0;
        double load = Float.isFinite(stress) && Float.isFinite(capacity) && capacity > 0
            ? Math.clamp((double) stress / capacity, 0, 1) : 0;
        return 0.25 + 1.75 * load;
    }

    private WoodDustYield() {}
}
