package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class WoodDustYieldTest {
    @Test void rotatingWoodTracksLoadInEitherDirectionAndStopsAtZeroSpeed() {
        assertEquals(0, WoodDustYield.expected(0, 100, 100));
        assertEquals(.25, WoodDustYield.expected(64, 0, 0));
        assertEquals(1.125, WoodDustYield.expected(-32, 50, 100));
        assertEquals(2, WoodDustYield.expected(32, 100, 100));
        assertEquals(2, WoodDustYield.expected(32, 110, 100));
    }
}
