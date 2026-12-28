package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGridLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleSupplier;

/** Material mass gives expected births; the hard cap is shared across all cells/materials.
 * Weighted stochastic rounding keeps trace amounts possible without a minimum per material. */
final class WispBudget {
    record Weighted<T>(T value, int amount) {}
    private WispBudget() {}

    static <T> List<T> select(List<Weighted<T>> demands, double ratePerFullCell,
                              int cap, DoubleSupplier random) {
        if (cap <= 0 || !(ratePerFullCell > 0) || !Double.isFinite(ratePerFullCell) || demands.isEmpty()) return List.of();
        long[] cumulative = new long[demands.size()];
        long sum = 0;
        for (int i = 0; i < demands.size(); i++) {
            sum += Math.clamp(demands.get(i).amount(), 0, AtmosphereGridLayout.FULL_CELL);
            cumulative[i] = sum;
        }
        if (sum == 0) return List.of();
        double expected = Math.min(cap, sum * ratePerFullCell / AtmosphereGridLayout.FULL_CELL);
        int n = (int)expected;
        if (n < cap && random.getAsDouble() < expected - n) n++;
        var chosen = new ArrayList<T>(n);
        for (int i = 0; i < n; i++) {
            // Strict upper bound: zero-weight demands can never be selected.
            double target = Math.min(Math.nextDown((double)sum), random.getAsDouble() * sum);
            int lo = 0, hi = cumulative.length - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (cumulative[mid] > target) hi = mid; else lo = mid + 1;
            }
            chosen.add(demands.get(lo).value());
        }
        return chosen;
    }
}
