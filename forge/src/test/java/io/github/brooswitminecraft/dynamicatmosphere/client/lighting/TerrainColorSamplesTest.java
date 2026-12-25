package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicInteger;
import io.github.brooswitminecraft.dynamicatmosphere.client.lighting.TerrainColorSamples.*;

class TerrainColorSamplesTest {
    @Test void floorAndWallVerticesMatchAcrossSectionBoundaries() {
        Function<BlockPos,Lighting> sample=p->new Lighting(p.getX()<16?0xFF0000:0x0000FF,true);
        for(Direction d:new Direction[]{Direction.UP,Direction.DOWN,Direction.NORTH,Direction.SOUTH}) {
            Face left=new Face(new BlockPos(15,16,0),d,sample),right=new Face(new BlockPos(16,16,0),d,sample);
            assertEquals(left.vertex(1,1,0),right.vertex(0,1,0));
            assertEquals(0x800080,left.vertex(1,1,0).rgb());
            assertEquals(0xFF0000,left.vertex(.5f,1,.5f).rgb());
        }
        Function<BlockPos,Lighting> vertical=p->new Lighting(p.getY()<0?0x008800:0x000088,true);
        for(Direction d:new Direction[]{Direction.WEST,Direction.EAST}) {
            Face below=new Face(new BlockPos(-17,-1,-17),d,vertical),above=new Face(new BlockPos(-17,0,-17),d,vertical);
            assertEquals(below.vertex(0,1,1),above.vertex(0,0,1));
            assertEquals(0x004444,below.vertex(0,1,1).rgb());
        }
    }
    @Test void layeredSlopedSharedVerticesHaveMatchingColorAcrossSectionSeam() {
        Function<BlockPos,Lighting> sample=p->new Lighting(p.getX()<0?0xF04010:0x1070F0,true);
        Face left=new Face(new BlockPos(-1,10,-4),Direction.UP,sample);
        Face right=new Face(new BlockPos(0,10,-4),Direction.UP,sample);
        for(float z:new float[]{0f,.25f,.5f,.75f,1f}) {
            float y=.125f+.75f*z; // common ramp edge heights, not flat full blocks
            var a=left.vertex(1f,y,z);var b=right.vertex(0f,y,z);
            assertEquals(a,b);
            assertTrue(a.complete());
        }
    }
    @Test void incompleteNeighbourFallsBackAndZeroWeightDoesNotPoisonCoverage() {
        Face face=new Face(BlockPos.ZERO,Direction.UP,p->new Lighting(0xFFFFFF,p.getX()>=0));
        assertFalse(face.vertex(0,1,.5f).complete());
        assertTrue(face.vertex(.5f,1,.5f).complete());
    }
    @Test void sourceNeighborhoodIsMemoizedAndExistingAlphaAndTintPreserved() {
        AtomicInteger count=new AtomicInteger(); Face face=new Face(BlockPos.ZERO,Direction.UP,p->{count.incrementAndGet();return new Lighting(0xFF0000,true);});
        for(float x:new float[]{0,1})for(float z:new float[]{0,1})face.vertex(x,1,z);
        assertEquals(18,count.get());
        assertEquals(0x80000040,TerrainColorSamples.multiplyRgba(0x80A08040,0xFF0000,true));
        assertEquals(0x80A08040,TerrainColorSamples.multiplyRgba(0x80A08040,0xFFFFFF,true));
        assertEquals(0x80504020,TerrainColorSamples.multiplyRgba(0x80A08040,0xFFFFFF,false,.5f));
    }
}
