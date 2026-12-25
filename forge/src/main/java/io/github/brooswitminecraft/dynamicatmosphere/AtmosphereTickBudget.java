package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.function.IntConsumer;
import java.util.function.IntPredicate;

/** Deterministic shared round-robin work cap; idle grids do not consume a slice. */
final class AtmosphereTickBudget {
    private AtmosphereTickBudget() { }

    static int run(int count, int cursor, int maxSlices, IntPredicate due, IntConsumer service) {
        if (count == 0) return 0;
        int next = Math.floorMod(cursor, count);
        int slices = 0;
        for (int examined = 0; examined < count && slices < maxSlices; examined++) {
            int selected = next;
            next = (next + 1) % count;
            if (!due.test(selected)) continue;
            service.accept(selected);
            slices++;
        }
        return next;
    }
}
