package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VisualDistanceLeaseTest {
    @Test void leaseIsExclusiveBoundedAndReversible() {
        var state=new VisualDistanceLease(2.0);
        assertEquals(0L,state.acquire(false));
        long token=state.acquire(true);assertTrue(token>0);
        assertEquals(0L,state.acquire(true));
        assertEquals(2.0,state.value(token));
        assertFalse(state.set(token,Double.NaN));
        assertFalse(state.set(token,Double.POSITIVE_INFINITY));
        assertFalse(state.set(token,0.24));
        assertFalse(state.set(token,4.01));
        assertTrue(state.set(token,1.0));assertEquals(1.0,state.value(token));
        assertFalse(state.release(token+1));assertEquals(1.0,state.value(token));
        assertTrue(state.release(token));assertTrue(Double.isNaN(state.value(token)));
        long next=state.acquire(true);assertNotEquals(token,next);
        assertEquals(2.0,state.value(next));
        assertFalse(state.set(token,0.25));assertFalse(state.release(token));
    }
    @Test void manualReloadInvalidatesLeaseEvenIfConfigValueDoesNotChange() {
        var state=new VisualDistanceLease(2.0);
        long token=state.acquire(true);assertTrue(state.set(token,0.75));
        state.reset(2.0);
        assertTrue(Double.isNaN(state.value(token)));assertFalse(state.set(token,1.0));
        long after=state.acquire(true);assertEquals(2.0,state.value(after));
        assertFalse(state.release(token));assertTrue(state.set(after,1.0));
        state.reset(3.25);assertTrue(Double.isNaN(state.value(after)));
        long fresh=state.acquire(true);assertEquals(3.25,state.value(fresh));
    }
    @Test void snapshotChangesOnlyTheVisualDistance() {
        var original=DynamicAtmosphereClientConfig.snapshot();
        var adjusted=original.withDistance(1.0);
        assertEquals(1.0,adjusted.maxDistanceMultiplier());
        assertEquals(original,adjusted.withDistance(original.maxDistanceMultiplier()));
    }
}
