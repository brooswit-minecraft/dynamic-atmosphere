package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ChunkResult;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LoadedWriteNeighborhoodTest {
    @Test void aNeighborOfANeighborMustBeLoadedBeforeMutation() {
        LoadedWriteNeighborhood.FullChunkReady single = (x,z) -> x==0 && z==0;
        // The old one-block guard accepted x=14 and x=1, but Sable can look across the edge.
        assertFalse(LoadedWriteNeighborhood.allReady(14,8,single));
        assertFalse(LoadedWriteNeighborhood.allReady(1,8,single));
        assertTrue(LoadedWriteNeighborhood.allReady(2,8,single));
        assertTrue(LoadedWriteNeighborhood.allReady(13,8,single));
        assertFalse(LoadedWriteNeighborhood.allReady(-15,-8,(x,z) -> x==-1 && z==-1));
        var visited = new HashSet<String>();
        assertTrue(LoadedWriteNeighborhood.allReady(14,14,(x,z) -> {visited.add(x+","+z); return true;}));
        assertEquals(Set.of("0,0","0,1","1,0","1,1"), visited);
    }
    @Test void onlyACompletedSuccessfulFullChunkIsReady() {
        var pending = new CompletableFuture<ChunkResult<String>>();
        assertFalse(LoadedWriteNeighborhood.fullReady(pending));
        pending.complete(ChunkResult.of("full"));
        assertTrue(LoadedWriteNeighborhood.fullReady(pending));
        assertFalse(LoadedWriteNeighborhood.fullReady(CompletableFuture.completedFuture(ChunkResult.error("unavailable"))));
        var failed=new CompletableFuture<ChunkResult<String>>();
        failed.completeExceptionally(new IllegalStateException("failed"));
        assertFalse(LoadedWriteNeighborhood.fullReady(failed));
        var cancelled=new CompletableFuture<ChunkResult<String>>();
        cancelled.cancel(false);
        assertFalse(LoadedWriteNeighborhood.fullReady(cancelled));
    }
}
