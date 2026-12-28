package io.github.brooswitminecraft.dynamicatmosphere;

/** First direct, actual palette transition of one attributable FF write, before neighbor callbacks. */
final class WaterConsumptionReceipt {
    private boolean observed;
    private int units;

    boolean capture(int previousWater, int nextWater) {
        if (observed) return false;
        observed = true;
        units = Math.max(0, previousWater-nextWater);
        return units > 0;
    }

    int units() { return units; }
}
