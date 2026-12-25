package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AtmosphereBacklogStressTest {
    private static AtmosphereGrid.CellKey<String> key(int x, int y, int z) {
        return new AtmosphereGrid.CellKey<>("overworld", x, y, z);
    }

    @Test
    void denseDirtyBacklogDrainsInBoundedBatchesAndEvictsOnlyItsOwnChunk() {
        var grid = new AtmosphereGrid<String>(tick -> tick + 1);
        var expected = new HashMap<AtmosphereGrid.CellKey<String>, Integer>();
        // Deliberately dense integer coordinates: the previous record hash + Set.copyOf
        // caused catastrophic clustering on open-addressed immutable sets.
        for (int x = -64; x < 64; x++) for (int z = -64; z < 64; z++) for (int y = 0; y < 16; y++) {
            var key = key(x,y,z);
            grid.set(key, 10, 0, 512);
            expected.put(key, 10);
        }
        assertEquals(262144, expected.size());
        var target = grid.drainDirtyChunk("overworld", -1, -1);
        assertEquals(256, target.size());
        for (var key : target) {
            assertTrue(key.x() >= -4 && key.x() < 0 && key.z() >= -4 && key.z() < 0);
            assertEquals(10, grid.get(key).amount());
            expected.remove(key);
            grid.remove(key);
        }
        assertEquals(target, grid.drainDirtyChunk("overworld", -1, -1)); // eviction tombstones can be discarded
        var first = grid.drainDirtyKeys(512);
        assertEquals(512, first.size());
        for (var key : first) assertNotNull(expected.remove(key));
        // A dirty key changed again after service must enter the next batch with its newest value.
        var requeued = first.iterator().next();
        grid.set(requeued, 99, 1, 512);
        expected.put(requeued, 99);
        while (grid.hasDirtyKeys()) {
            var batch = grid.drainDirtyKeys(512);
            assertFalse(batch.isEmpty()); assertTrue(batch.size() <= 512);
            for (var key : batch) assertEquals(expected.remove(key), grid.get(key).amount());
        }
        assertTrue(expected.isEmpty());
        assertEquals(262144 - 256, grid.size());
    }

    @Test
    void sharedSlicesEventuallyServiceAllMaterialsAndConserveAmountsUnderBacklog() {
        var grids = new ArrayList<AtmosphereGrid<String>>();
        for (int material=0; material<11; material++) {
            var grid = new AtmosphereGrid<String>(tick -> tick + 1);
            for (int i=0; i<4096; i++) grid.set(key(i % 64, 0, i / 64), 20+(i%9), 0, 512);
            grids.add(grid);
        }
        var initial = grids.stream().map(g -> g.cells().stream().mapToInt(AtmosphereGrid.Cell::amount).sum()).toList();
        int[] processed = new int[grids.size()];
        int cursor = 0;
        for (int tick=1; tick<=180; tick++) {
            int t=tick;
            int[] slices={0}, sources={0};
            cursor = AtmosphereTickBudget.run(grids.size(), cursor, ForgeAtmospherePrototype.SPREAD_SLICES_PER_TICK,
                i -> grids.get(i).hasDueWork(t), i -> {
                    var grid = grids.get(i);
                    var spread = grid.spread(t, k -> k.y()==0 && k.x()>=0 && k.x()<64 && k.z()>=0 && k.z()<64 ? 512 : 0,
                        k -> {}, k -> true, (a,b) -> true, k -> {}, ForgeAtmospherePrototype.SPREAD_SLICE);
                    processed[i] += spread.sourcesProcessed();
                    sources[0]+=spread.sourcesProcessed(); slices[0]++;
                });
            assertTrue(slices[0] <= 4);
            assertTrue(sources[0] <= 256);
        }
        for (int i=0;i<grids.size();i++) {
            assertTrue(processed[i] >= 4096, "material starved: "+i);
            assertEquals(initial.get(i), grids.get(i).cells().stream().mapToInt(AtmosphereGrid.Cell::amount).sum());
        }
    }

    @Test
    void importExistingAmountAvoidsDirtyQueueButRealChangesRemain() {
        var grid = new AtmosphereGrid<String>();
        var key = key(3, 4, 5);
        assertTrue(grid.restorePersisted(new AtmosphereGrid.Cell<>(key, 45, 0, 0, 0), 0));
        assertFalse(grid.hasDirtyKeys());
        grid.set(key, 46, 1);
        assertEquals(Set.of(key), grid.drainDirtyKeys(1));
    }

    @Test
    void cleanChunkNotifiesOnceOnFirstAmountChangeOrRemovalAndAgainAfterDrain() {
        var grid = new AtmosphereGrid<String>(t -> t+1);
        var first = key(1,0,0); var second = key(2,0,0);
        var marked = new ArrayList<AtmosphereGrid.CellKey<String>>();
        grid.observeDirtyChunks(marked::add);
        grid.restorePersisted(new AtmosphereGrid.Cell<>(first,100,512,0,0),0);
        grid.restorePersisted(new AtmosphereGrid.Cell<>(second,100,512,0,0),0);
        assertTrue(marked.isEmpty());
        grid.set(first,90,1,512); grid.set(second,80,1,512);
        assertEquals(List.of(first), marked);
        assertEquals(Set.of(first,second),grid.drainDirtyChunk("overworld",0,0));
        grid.remove(second);
        assertEquals(List.of(first,second),marked);
        assertEquals(Set.of(second),grid.drainDirtyChunk("overworld",0,0));
    }
}
