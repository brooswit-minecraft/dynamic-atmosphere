package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LightingWorkLeaseTest {
    @Test void exclusiveBoundedAndReversible() {
        var lease = new LightingWorkLease(16);
        assertEquals(0,lease.acquire(false));
        long token=lease.acquire(true);
        assertNotEquals(0,token); assertEquals(0,lease.acquire(true));
        assertFalse(lease.set(token,0)); assertFalse(lease.set(token,33));
        assertTrue(lease.set(token,1));assertEquals(1,lease.effective());
        assertTrue(lease.set(token,32));assertEquals(32,lease.value(token));
        assertTrue(lease.release(token));assertEquals(16,lease.effective());
        assertEquals(-1,lease.value(token));assertFalse(lease.set(token,8));
    }
    @Test void unloadedProviderDoesNotIssueOrAcceptTokens() {
        assertFalse(WorldIlluminationConfig.SPEC.isLoaded());
        assertEquals(0,WorldIlluminationConfig.acquireOptimizerLightingWorkV1());
        assertEquals(-1,WorldIlluminationConfig.optimizerLightingWorkValueV1(1));
        assertFalse(WorldIlluminationConfig.setOptimizerLightingWorkV1(1,4));
        WorldIlluminationConfig.releaseOptimizerLightingWorkV1(1);
        assertEquals(16,WorldIlluminationConfig.settings().work());
    }
    @Test void manualChangeAndReloadInvalidateOldTokens() {
        var lease=new LightingWorkLease(16);
        long first=lease.acquire(true);assertTrue(lease.set(first,4));
        lease.observeManual(16);assertEquals(4,lease.value(first));
        lease.observeManual(12);assertEquals(-1,lease.value(first));assertEquals(12,lease.effective());
        long second=lease.acquire(true);assertNotEquals(first,second);
        lease.reset(12);assertEquals(-1,lease.value(second));assertEquals(12,lease.effective());
        assertFalse(lease.release(first));assertFalse(lease.release(second));
    }
}
