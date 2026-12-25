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
    void onlyAcceptedMaterialLeavesALoadAndTheRestCanNoLongerBePlaced() {
        var load = new LiquidLoad(3, 40);
        assertSame(load, load.owing(0), "nothing accepted: still liquid, so it may still land");
        assertEquals(new LiquidLoad(0, 39), load.owing(1));
        assertFalse(load.owing(39).isEmpty(), "one unit is still owed");
        assertTrue(load.owing(40).isEmpty());
        assertEquals(new LiquidLoad(0, 4), load.owing(30).owing(6));
        assertThrows(IllegalArgumentException.class, () -> load.owing(41));
        assertThrows(IllegalArgumentException.class, () -> load.owing(-1));
        assertNull(load.owing(1).plus(new LiquidLoad(1, 1)), "what is being handed back never becomes liquid again");
        assertNull(new LiquidLoad(1, 1).plus(load.owing(1)));
    }

    @Test
    void aCellTakesBackOnlyWhatItCanStore() {
        int full = AtmosphereGrid.MAX_STORED_AMOUNT;
        assertEquals(10, ForgeAtmospherePrototype.storable(0, 10));
        assertEquals(10, ForgeAtmospherePrototype.storable(full - 10, 10));
        assertEquals(1, ForgeAtmospherePrototype.storable(full - 1, 10));
        assertEquals(0, ForgeAtmospherePrototype.storable(full, 10));
        assertEquals(full, ForgeAtmospherePrototype.storable(0, Integer.MAX_VALUE));
    }

    @Test
    void unitsPlacedAreCountedFromWhatTheBlockHoldsAfterwards() {
        assertEquals(3, LiquidPlacement.taken(0, 3, 3, true));
        assertEquals(2, LiquidPlacement.taken(6, 2, 8, true));
        assertEquals(1, LiquidPlacement.taken(4, 3, 5, true), "another mod allowed only part of it");
        assertEquals(0, LiquidPlacement.taken(4, 3, 4, true), "some other property changed, not the amount");
        assertEquals(0, LiquidPlacement.taken(4, 3, 2, true));
        assertEquals(3, LiquidPlacement.taken(0, 3, 8, true), "never more than was sent");
        assertEquals(0, LiquidPlacement.taken(0, 3, -1, false), "refused");
        assertEquals(3, LiquidPlacement.taken(0, 3, -1, true), "used up at once by a reaction");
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
