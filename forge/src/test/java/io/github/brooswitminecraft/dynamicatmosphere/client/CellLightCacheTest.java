package io.github.brooswitminecraft.dynamicatmosphere.client;

import static org.junit.jupiter.api.Assertions.*;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

class CellLightCacheTest {
    @Test void overlappingMaterialsShareSamplesAndVisibleCellsTakeTurns() {
        var cache = new CellLightCache();
        var sampled = new HashSet<Long>();
        int total = CellLightCache.PROBES_PER_FRAME*2;
        for (int frame=0; frame<2; frame++) {
            cache.beginFrame();
            for (long key=0; key<total; key++) {
                cache.visibility(key);
                cache.visibility(key);
            }
            cache.refresh(key -> {
                assertTrue(sampled.add(key));
                return key%2 == 0 ? 30 : 0;
            });
            assertEquals((frame+1)*CellLightCache.PROBES_PER_FRAME,sampled.size());
        }
        assertEquals(30,cache.visibility(0));
        assertEquals(0,cache.visibility(1));
    }
}
