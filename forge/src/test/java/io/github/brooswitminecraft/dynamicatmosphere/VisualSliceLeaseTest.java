package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VisualSliceLeaseTest {
    @Test void exclusiveAndBoundedAndReversible() {
        var lease = new VisualSliceLease(4);
        assertEquals(0L, lease.acquire(false));
        long token = lease.acquire(true);
        assertTrue(token > 0);
        assertEquals(0L, lease.acquire(true));
        assertEquals(4, lease.value(token));
        assertFalse(lease.set(token,0));
        assertFalse(lease.set(token,65));
        assertTrue(lease.set(token,1));
        assertEquals(1, lease.effective());
        assertTrue(lease.set(token,64));
        assertFalse(lease.release(token+1));
        assertEquals(64, lease.value(token));
        assertTrue(lease.release(token));
        assertEquals(-1, lease.value(token));
        assertEquals(4, lease.effective());
        long next = lease.acquire(true);
        assertNotEquals(token,next);
        assertFalse(lease.set(token,2));
        assertFalse(lease.release(token));
        assertEquals(4, lease.value(next));
    }
    @Test void reloadRevokesTokenEvenWhenManualValueIsUnchanged() {
        var lease = new VisualSliceLease(4);
        long old = lease.acquire(true);
        assertTrue(lease.set(old,2));
        lease.reset(4);
        assertEquals(-1, lease.value(old));
        assertFalse(lease.set(old,3));
        long fresh = lease.acquire(true);
        assertEquals(4, lease.value(fresh));
        assertTrue(lease.set(fresh,16));
        lease.reset(8);
        assertEquals(-1, lease.value(fresh));
        assertEquals(8, lease.effective());
    }
    @Test void presentationOverridesComposeAndReleaseIndependently() {
        var original = DynamicAtmosphereClientConfig.snapshot();
        var distance = new VisualDistanceLease(original.maxDistanceMultiplier());
        var slices = new VisualSliceLease(original.slicesPerBaseCell());
        long d = distance.acquire(true), s = slices.acquire(true);
        assertTrue(distance.set(d,1.25));
        assertTrue(slices.set(s,2));
        var both = DynamicAtmosphereClientConfig.composePresentation(original,distance.effective(),slices.effective());
        assertEquals(1.25,both.maxDistanceMultiplier());
        assertEquals(2,both.slicesPerBaseCell());
        assertEquals(original,both.withPresentation(original.maxDistanceMultiplier(),original.slicesPerBaseCell()));
        assertTrue(distance.release(d));
        var remainingSlices = DynamicAtmosphereClientConfig.composePresentation(original,distance.effective(),slices.effective());
        assertEquals(original.maxDistanceMultiplier(),remainingSlices.maxDistanceMultiplier());
        assertEquals(2,remainingSlices.slicesPerBaseCell());
        long nextDistance = distance.acquire(true);
        assertTrue(distance.set(nextDistance,.75));
        assertTrue(slices.release(s));
        var remainingDistance = DynamicAtmosphereClientConfig.composePresentation(original,distance.effective(),slices.effective());
        assertEquals(.75,remainingDistance.maxDistanceMultiplier());
        assertEquals(original.slicesPerBaseCell(),remainingDistance.slicesPerBaseCell());
        distance.reset(original.maxDistanceMultiplier());
        slices.reset(original.slicesPerBaseCell());
        assertSame(original,DynamicAtmosphereClientConfig.composePresentation(original,distance.effective(),slices.effective()));
    }
}
