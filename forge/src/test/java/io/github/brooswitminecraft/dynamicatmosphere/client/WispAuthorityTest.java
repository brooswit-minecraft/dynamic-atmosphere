package io.github.brooswitminecraft.dynamicatmosphere.client;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WispAuthorityTest {
    @Test void historicalVaporAndUncommittedSnapshotNeverSpawnWisps() {
        var cache=new AtmosphereClientCache(40);
        var a=new AtmosphereClientCache.Cell(-1,4,0);
        var b=new AtmosphereClientCache.Cell(0,4,0);
        var chunk=new AtmosphereClientCache.Chunk(-1,0);
        cache.changeDimension("world");
        cache.restore(List.of(new AtmosphereClientCache.Update(a,100,512),new AtmosphereClientCache.Update(b,100,512)));
        assertEquals(100,cache.storedAmount(a));
        assertEquals(0,cache.liveWispAmount(a));
        assertEquals(0,cache.liveWispAmount(b));
        cache.apply("world",true,false,List.of(chunk),List.of(new AtmosphereClientCache.Update(a,32,64)));
        assertEquals(0,cache.liveWispAmount(a));
        cache.apply("world",false,true,List.of(),List.of());
        assertEquals(32,cache.liveWispAmount(a)); // absolute amount, not concentration
        assertEquals(0,cache.liveWispAmount(b));
        cache.apply("world",false,false,List.of(chunk),List.of(new AtmosphereClientCache.Update(a,0,64)));
        assertEquals(0,cache.liveWispAmount(a));
        cache.changeDimension("other");
        assertEquals(0,cache.liveWispAmount(a));
    }

    @Test void normalDeltaInNewChunkIsLiveWithoutAuthorizingOtherHistoricalCells() {
        var cache=new AtmosphereClientCache(40);
        var home=new AtmosphereClientCache.Cell(0,4,0);
        var entered=new AtmosphereClientCache.Cell(4,4,0);
        var historical=new AtmosphereClientCache.Cell(5,4,0);
        var identical=new AtmosphereClientCache.Cell(6,4,0);
        cache.changeDimension("world");
        cache.restore(List.of(new AtmosphereClientCache.Update(historical,100,512),
            new AtmosphereClientCache.Update(identical,61,512)));
        cache.apply("world",true,true,List.of(new AtmosphereClientCache.Chunk(0,0)),
            List.of(new AtmosphereClientCache.Update(home,32,64)));
        // Real planner ordinary deltas omit authoritativeChunks, including newly entered chunks.
        cache.apply("world",false,false,List.of(),
            List.of(new AtmosphereClientCache.Update(entered,80,512),new AtmosphereClientCache.Update(identical,61,512)));
        assertEquals(80,cache.liveWispAmount(entered));
        assertEquals(61,cache.liveWispAmount(identical));
        assertEquals(0,cache.liveWispAmount(historical));
        assertEquals(100,cache.storedAmount(historical));
        cache.apply("world",false,false,List.of(),List.of(new AtmosphereClientCache.Update(entered,0,512)));
        assertEquals(0,cache.liveWispAmount(entered));
        cache.changeDimension("new");
        assertEquals(0,cache.liveWispAmount(identical));
    }

    @Test void evictedLiveCellCannotLendAuthorityToRestoredHistory() {
        var cache=new AtmosphereClientCache(1);
        var a=new AtmosphereClientCache.Cell(4,0,0);
        var b=new AtmosphereClientCache.Cell(8,0,0);
        cache.changeDimension("world");
        cache.apply("world",true,true,List.of(),List.of());
        cache.setDetailedView(cell -> cell.equals(b));
        cache.apply("world",false,false,List.of(),List.of(new AtmosphereClientCache.Update(a,20,512)));
        assertEquals(20,cache.liveWispAmount(a));
        cache.apply("world",false,false,List.of(),List.of(new AtmosphereClientCache.Update(b,30,512)));
        assertEquals(0,cache.liveWispAmount(a));
        cache.setDetailedView(cell -> cell.equals(a));
        cache.restore(List.of(new AtmosphereClientCache.Update(a,20,512)));
        assertEquals(20,cache.storedAmount(a));
        assertEquals(0,cache.liveWispAmount(a));
    }

    @Test void scopedResetRetiresOldLiveCellsWithoutDiscardingFogAndReconfirmsByDelta() {
        var cache=new AtmosphereClientCache(40);
        var a=new AtmosphereClientCache.Cell(0,4,0);
        var b=new AtmosphereClientCache.Cell(4,4,0);
        var absent=new AtmosphereClientCache.Cell(5,4,0);
        var c0=new AtmosphereClientCache.Chunk(0,0);
        var c1=new AtmosphereClientCache.Chunk(1,0);
        cache.changeDimension("world");
        cache.apply("world",true,true,List.of(c0,c1),
            List.of(new AtmosphereClientCache.Update(a,30,512),
                new AtmosphereClientCache.Update(b,80,512),
                new AtmosphereClientCache.Update(absent,90,512)));
        assertEquals(80,cache.liveWispAmount(b));
        assertEquals(90,cache.liveWispAmount(absent));
        // Shrink/refresh the snapshot scope. Existing fog outside the scope is retained as
        // history, but the old authoritative stream no longer establishes current mass.
        cache.apply("world",true,false,List.of(c0),List.of(new AtmosphereClientCache.Update(a,30,512)));
        assertEquals(0,cache.liveWispAmount(a));
        assertEquals(0,cache.liveWispAmount(b));
        cache.apply("world",false,false,List.of(),List.of(new AtmosphereClientCache.Update(a,31,512)));
        cache.apply("world",false,true,List.of(),List.of());
        assertEquals(31,cache.liveWispAmount(a));
        assertEquals(80,cache.storedAmount(b));
        assertEquals(90,cache.storedAmount(absent));
        assertEquals(0,cache.liveWispAmount(b));
        assertEquals(0,cache.liveWispAmount(absent));
        // Re-entry sends only actually present values: an absent historical cell gets no
        // tombstone. An unchanged positive delta explicitly confirms only its own cell.
        cache.apply("world",false,false,List.of(),List.of(new AtmosphereClientCache.Update(b,80,512)));
        assertEquals(80,cache.liveWispAmount(b));
        assertEquals(0,cache.liveWispAmount(absent));
        assertEquals(90,cache.storedAmount(absent));
        cache.apply("world",false,false,List.of(),List.of(new AtmosphereClientCache.Update(b,0,512)));
        assertEquals(0,cache.liveWispAmount(b));
    }
}
