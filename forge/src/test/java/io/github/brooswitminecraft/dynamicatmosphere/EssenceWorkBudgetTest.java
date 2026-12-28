package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Essences have slices of their own, so the older gases are served in the same order at the same pace. */
class EssenceWorkBudgetTest {
    private static final int OLDER = 23, ESSENCES = 16;

    /** Which older gas is served, slice by slice, when every gas always has work waiting. */
    private static List<Integer> served(int count, int slices, IntPredicate mayRun) {
        var served = new ArrayList<Integer>();
        int cursor = 0;
        for (int tick = 0; tick < 100; tick++) cursor = AtmosphereTickBudget.run(count, cursor, slices, mayRun, served::add);
        return served;
    }

    @Test void olderGasesKeepTheirOrderAndPaceBesideBusyEssences() {
        int slices = ForgeAtmospherePrototype.SPREAD_SLICES_PER_TICK;
        // The essences stand in the middle of the list, as they do among the materials of the pack.
        IntPredicate essence = next -> next >= 9 && next < 9 + ESSENCES;
        var beside = served(OLDER + ESSENCES, slices, essence.negate()).stream().map(n -> n < 9 ? n : n - ESSENCES).toList();
        assertEquals(served(OLDER, slices, next -> true), beside);
        assertEquals(100 * slices, beside.size());

        int own = ForgeAtmospherePrototype.ESSENCE_SPREAD_SLICES_PER_TICK;
        assertEquals(100 * own, served(OLDER + ESSENCES, own, essence).size(), "essences never pass their own limit");
    }
}
