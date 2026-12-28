package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RecurringBlockSourceCapTest {
    private static RecurringBlockSource capped(double maxFullness) {
        return new RecurringBlockSource("dynamicatmosphere:twisting_spores", Set.of(), List.of(), Map.of(), "",
            false, 300, 1, 4, null, null, false, maxFullness, false);
    }

    @Test
    void emissionStartingOneUnitBelowTheCapStopsExactlyAtIt() {
        var rule = capped(0.3);
        int limit = (int) Math.floor(0.3 * 512);
        assertEquals(1, rule.capped(4, limit - 1, 512));
        assertEquals(limit, limit - 1 + rule.capped(4, limit - 1, 512));
    }

    @Test
    void capNeverLetsAFullRollCrossTheLimit() {
        var rule = capped(0.3);
        int limit = (int) Math.floor(0.3 * 512);
        for (int amount = 0; amount <= limit + 4; amount++)
            for (int units = 0; units <= 8; units++)
                assertEquals(true, amount + rule.capped(units, amount, 512) <= Math.max(limit, amount),
                    "amount " + amount + " units " + units);
    }

    @Test
    void atOrAboveTheCapNothingIsEmitted() {
        var rule = capped(0.3);
        assertEquals(0, rule.capped(4, 153, 512));
        assertEquals(0, rule.capped(4, 300, 512));
        assertEquals(0, rule.capped(4, 0, 0), "no capacity, no emission");
    }

    @Test
    void aLayerIsPaidOutWholeOrNotAtAll() {
        var rule = capped(0.5);
        assertEquals(true, rule.fits(64, 192, 512), "ends exactly at the limit");
        assertEquals(false, rule.fits(64, 193, 512), "would lose one unit");
        assertEquals(false, rule.fits(64, 0, 0), "no capacity");
        assertEquals(false, rule.fits(0, 0, 512), "nothing to pay");
        assertEquals(false, rule.fits(Integer.MAX_VALUE, Integer.MAX_VALUE, 512), "no overflow");
    }

    @Test
    void uncappedRulesPassUnitsThrough() {
        assertEquals(4, capped(1).capped(4, 511, 512));
    }
}
