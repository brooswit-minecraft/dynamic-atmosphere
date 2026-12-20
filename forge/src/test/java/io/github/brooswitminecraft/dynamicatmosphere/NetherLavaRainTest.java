package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;

import static io.github.brooswitminecraft.dynamicatmosphere.NetherLavaRain.Column.AIR;
import static io.github.brooswitminecraft.dynamicatmosphere.NetherLavaRain.Column.BLOCKED;
import static io.github.brooswitminecraft.dynamicatmosphere.NetherLavaRain.Column.FLOOR;
import static io.github.brooswitminecraft.dynamicatmosphere.NetherLavaRain.NO_LANDING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetherLavaRainTest {
    /** A column with a sturdy floor block at {@code floorY} and air above it. */
    private static NetherLavaRain.ColumnProbe floorAt(int floorY) {
        return y -> y == floorY ? FLOOR : y > floorY ? AIR : BLOCKED;
    }

    @Test
    void rainsOnlyInNetherDimensionsOrNetherBiomes() {
        assertTrue(NetherLavaRain.eligible(true, false));
        assertTrue(NetherLavaRain.eligible(false, true));
        assertFalse(NetherLavaRain.eligible(false, false));
    }

    @Test
    void cellIsReadyOnlyAboveMinimumFullnessAndWithFogToSpend() {
        assertFalse(NetherLavaRain.ready(100, 512, .35, 4));
        assertTrue(NetherLavaRain.ready(180, 512, .35, 4));
        assertFalse(NetherLavaRain.ready(3, 8, .1, 4));
        assertFalse(NetherLavaRain.ready(500, 0, .35, 4));
    }

    @Test
    void landsOnTheAirBlockAboveTheFirstSturdyFloor() {
        assertEquals(61, NetherLavaRain.landing(70, 0, 32, floorAt(60)));
    }

    @Test
    void wallsFluidsAndLedgesStopTheShower() {
        NetherLavaRain.ColumnProbe ledge = y -> y == 65 ? BLOCKED : y > 65 ? AIR : FLOOR;
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 32, ledge));
        NetherLavaRain.ColumnProbe solidStart = y -> y >= 70 ? FLOOR : AIR;
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 32, solidStart));
    }

    @Test
    void floorMustBeAtLeastTheMinimumDropBelow() {
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 32, floorAt(69)));
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 32, floorAt(68)));
        assertEquals(68, NetherLavaRain.landing(70, 0, 32, floorAt(67)));
    }

    @Test
    void longDropsAndTheWorldBottomFindNoFloor() {
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 8, floorAt(60)));
        assertEquals(NO_LANDING, NetherLavaRain.landing(10, 5, 32, y -> AIR));
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 0, floorAt(60)));
    }

    @Test
    void depositBudgetRefillsPerMinuteWithoutAStartBurst() {
        var budget = new NetherLavaRain.Budget<String>();
        assertFalse(budget.tryTake("nether", 0, 12), "no burst on the first call");
        assertTrue(budget.tryTake("nether", 100, 12), "one token per 100 ticks at 12 per minute");
        assertFalse(budget.tryTake("nether", 150, 12));
        int taken = 0;
        for (long tick = 200; tick < 200 + 10 * NetherLavaRain.TICKS_PER_MINUTE; tick += 10)
            if (budget.tryTake("nether", tick, 12)) taken++;
        assertTrue(taken <= 10 * 12 + 1, "never more than the per-minute rate over ten minutes: " + taken);
        assertTrue(taken >= 10 * 12 - 1, "but the rate is reachable: " + taken);
        assertFalse(budget.tryTake("overworld", 5_000_000, 0), "zero disables deposits");
    }

    @Test
    void idleBudgetCapsAtOneMinuteOfTokens() {
        var budget = new NetherLavaRain.Budget<String>();
        budget.tryTake("nether", 0, 12);
        int burst = 0;
        while (budget.tryTake("nether", 1_000_000, 12)) burst++;
        assertEquals(12, burst);
    }
}
