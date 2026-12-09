package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.BitSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VaporColumnIndexTest {
    @Test
    void matchesVerticalScanAcrossBoundsAndMembershipChanges() {
        var index = new VaporColumnIndex();
        int[] heights = {-20, -16, -11, 0, 7, 79, 80};
        for (int y : heights) {
            index.add(-1, y, 17);
            index.add(-1, y, 17);
        }
        index.add(17, 12, -1);
        index.remove(-1, -11, 17);
        for (int minY = -65; minY <= -60; minY++) {
            var expected = new BitSet();
            for (int offset = 0; offset < 384; offset += 4) {
                int sampled = Math.floorDiv(minY + offset + 2, 4);
                for (int y : heights) if (y != -11 && sampled == y) expected.set(offset / 4);
            }
            var actual = new BitSet();
            index.collect(-1, 17, minY, 384, actual);
            assertEquals(expected, actual);
        }
        for (int y : heights) index.remove(-1, y, 17);
        assertFalse(index.isEmpty());
        index.remove(17, 12, -1);
        assertTrue(index.isEmpty());
    }
}
