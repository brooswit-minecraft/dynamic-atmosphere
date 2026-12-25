package io.github.brooswitminecraft.dynamicatmosphere;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class BucketThrowTest {
    @Test
    void returnedLavaAddsUpToExactlyTheFogItRainsFrom() {
        for (boolean showers : new boolean[]{true, false}) {
            int levels = showers ? NetherLavaRain.DROP_AMOUNT : LiquidLoad.MAX_UNITS;
            for (int cost = 1; cost <= 64; cost++) {
                var share = new FogShare();
                long units = 0, fog = 0;
                for (int drop = 0; drop < 48; drop++) {
                    int carried = 1 + drop * 5 % LiquidLoad.MAX_UNITS;
                    long parts = FogShare.parts(carried, cost, showers);
                    fog += share.whole(parts);
                    share.settle(parts);
                    units += carried;
                    assertEquals(units * cost * FogShare.WHOLE, (fog * FogShare.WHOLE + share.left()) * levels);
                }
                assertEquals(0, share.left(), "48 drops of every size carry a multiple of 24 levels");
            }
        }
    }

    @Test
    void aFogFractionWaitsUntilItsLavaHasReallyReturned() {
        var share = new FogShare();
        long one = FogShare.parts(1, 4, true); // one level is worth a third of four fog units
        assertEquals(1, share.whole(one));
        assertEquals(1, share.whole(one), "asking changes nothing");
        assertFalse(share.isDirty());
        share.settle(one);
        assertTrue(share.isDirty());
        assertEquals(1, share.whole(one));
        share.settle(one);
        assertEquals(2, share.whole(one), "the third level brings the missing unit");
        share.settle(one);
        assertEquals(0, share.left());
    }

    @Test
    void throwingIsOnAndBoundedByDefault() {
        var config = DynamicAtmosphereServerConfig.snapshot().bucketThrow();
        assertTrue(config.enabled());
        assertTrue(config.dispensers());
        assertEquals(0.75, config.speed());
        assertEquals(256, config.maxPerDimension());
    }
}
