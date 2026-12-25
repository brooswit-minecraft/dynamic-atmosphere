package io.github.brooswitminecraft.dynamicatmosphere;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class LiquidLoadTest {
    @Test
    void whatIsStillHeldNeverClaimsMoreThanWasPaidForIt() {
        for (int units = 1; units <= LiquidLoad.MAX_UNITS; units++) {
            for (int paid : new int[] {0, 1, 7, 64, 511, Integer.MAX_VALUE}) {
                var load = new LiquidLoad(units, paid);
                assertEquals(load, load.without(0));
                assertSame(LiquidLoad.EMPTY, load.without(units));
                for (int placed = 1; placed < units; placed++) {
                    var left = load.without(placed);
                    assertEquals(units - placed, left.units());
                    assertTrue((long) left.paid() * units <= (long) paid * left.units());
                    // Placing the same amount one unit at a time never leaves more to hand back.
                    var stepped = load;
                    for (int i = 0; i < placed; i++) stepped = stepped.without(1);
                    assertEquals(left.units(), stepped.units());
                    assertTrue(stepped.paid() <= left.paid());
                }
            }
        }
    }

    @Test
    void dropsMergeOnlyWhileOneCanHoldBothExactly() {
        assertEquals(new LiquidLoad(8, 30), new LiquidLoad(3, 10).plus(new LiquidLoad(5, 20)));
        assertNull(new LiquidLoad(4, 1).plus(new LiquidLoad(5, 1)));
        assertNull(new LiquidLoad(1, Integer.MAX_VALUE).plus(new LiquidLoad(1, 1)));
    }

    @Test
    void impossibleLoadsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new LiquidLoad(9, 0));
        assertThrows(IllegalArgumentException.class, () -> new LiquidLoad(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> new LiquidLoad(1, -1));
        assertThrows(IllegalArgumentException.class, () -> new LiquidLoad(2, 5).without(3));
        assertThrows(IllegalArgumentException.class, () -> new LiquidLoad(2, 5).without(-1));
    }

    @Test
    void fallingLiquidIsOnAndBoundedByDefault() {
        var config = DynamicAtmosphereServerConfig.snapshot().fallingLiquid();
        assertTrue(config.enabled());
        assertEquals(512, config.maxPerDimension());
        assertEquals(200, config.timeoutTicks());
    }
}
