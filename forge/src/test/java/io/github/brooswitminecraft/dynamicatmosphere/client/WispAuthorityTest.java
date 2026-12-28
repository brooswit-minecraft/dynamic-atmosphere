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
}
