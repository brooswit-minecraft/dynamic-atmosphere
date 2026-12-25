package io.github.brooswitminecraft.dynamicatmosphere;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class BucketThrowTest {
    @Test
    void lavaNeverBecomesMoreFogThanItWouldRainBackAs() {
        for (int cost = 1; cost <= 512; cost++) for (int units = 1; units <= LiquidLoad.MAX_UNITS; units++) {
            assertTrue(BucketThrow.fogFor(units, cost, true) * NetherLavaRain.DROP_AMOUNT <= units * cost);
            assertTrue(BucketThrow.fogFor(units, cost, false) * LiquidLoad.MAX_UNITS <= units * cost);
        }
        assertEquals(4, BucketThrow.fogFor(3, 4, true));
        assertEquals(10, BucketThrow.fogFor(8, 4, true));
        assertEquals(4, BucketThrow.fogFor(8, 4, false));
        assertEquals(0, BucketThrow.fogFor(1, 4, false));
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
