package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MomentumTracersTest {
    @Test void allNeighborsRoundTripAcrossNegativeCoordinates() {
        assertEquals(new BlockPos(-1, -2, 1), MomentumTracers.cell(new BlockPos(-1, -5, 7)));
        var slots = new java.util.BitSet();
        for (int z=-1; z<=1; z++) for (int y=-1; y<=1; y++) for (int x=-1; x<=1; x++) {
            var flow = new MomentumTracers.Flow(MomentumTracers.slot(x,y,z), -.25f, .5f, 0);
            assertEquals(x, flow.dx()); assertEquals(y, flow.dy()); assertEquals(z, flow.dz());
            slots.set(flow.slot());
        }
        assertEquals(27, slots.cardinality());
    }
}
