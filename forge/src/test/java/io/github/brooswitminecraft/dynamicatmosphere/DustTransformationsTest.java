package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DustTransformationsTest {
    @Test
    void mudChanceIsLinearFromHalfToFullAndClamped() {
        assertEquals(0, DustTransformations.mudChance(499, 1000));
        assertEquals(0, DustTransformations.mudChance(500, 1000));
        assertEquals(0.5, DustTransformations.mudChance(750, 1000));
        assertEquals(1, DustTransformations.mudChance(1000, 1000));
        assertEquals(1, DustTransformations.mudChance(2000, 1000));
        assertEquals(0, DustTransformations.mudChance(1000, 0));
    }

    @Test
    void successfulMudConversionCostsHalfCurrentDustRoundedUp() {
        assertEquals(0, DustTransformations.mudCost(0));
        assertEquals(50, DustTransformations.mudCost(100));
        assertEquals(51, DustTransformations.mudCost(101));
    }

    @Test
    void dirtLayerRequiresOverfullDustAndConservativeRoll() {
        assertFalse(DustTransformations.depositsDirtLayer(1000, 1000, 0));
        assertTrue(DustTransformations.depositsDirtLayer(1001, 1000, 0));
        assertFalse(DustTransformations.depositsDirtLayer(1001, 1000, DustTransformations.DEPOSIT_CHANCE));
    }

    @Test
    void successfulDirtLayerCostsOneQuarterCurrentDustLikeVapor() {
        assertEquals(0, DustTransformations.depositCost(0));
        assertEquals(1, DustTransformations.depositCost(1));
        assertEquals(1, DustTransformations.depositCost(7));
        assertEquals(2, DustTransformations.depositCost(8));
        assertEquals(250, DustTransformations.depositCost(1001));
    }
}
