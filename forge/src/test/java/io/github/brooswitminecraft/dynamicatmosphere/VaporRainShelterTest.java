package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VaporRainShelterTest {
    @Test void cellsEightBlocksUnderTheSurfaceNeverStartRain() {
        assertTrue(VaporRain.sheltered(56, 64));
        assertTrue(VaporRain.sheltered(-20, 70));
    }

    @Test void cloudsAndShallowCellsStillRain() {
        assertFalse(VaporRain.sheltered(57, 64));
        assertFalse(VaporRain.sheltered(196, 64));
        // An unloaded column reports the bottom of the world, so nothing is sheltered.
        assertFalse(VaporRain.sheltered(-60, -64));
    }
}
