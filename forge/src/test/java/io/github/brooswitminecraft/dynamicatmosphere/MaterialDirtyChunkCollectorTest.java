package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class MaterialDirtyChunkCollectorTest {
    @Test
    void publishesOnlyNetChangesGroupedByReadableChunk() {
        var a = new ForgeAtmospherePrototype.ChunkKey(null, 0, 0);
        var b = new ForgeAtmospherePrototype.ChunkKey(null, 1, 0);
        var missing = new ForgeAtmospherePrototype.ChunkKey(null, 2, 0);
        var add = key(0);
        var dummy = key(1);
        var delete = key(2);
        var untouched = key(3);
        var change = key(4);
        var untracked = key(8);
        var oldA = new LinkedHashMap<AtmosphereGrid.CellKey<String>, MaterialChunkData.Cell>();
        oldA.put(dummy, cell(1, 80));
        oldA.put(delete, cell(2, 81));
        oldA.put(untouched, cell(3, 82));
        var oldB = new LinkedHashMap<>(Map.of(change, cell(4, 83)));
        var old = Map.of(a, oldA, b, oldB);
        Map<AtmosphereGrid.CellKey<String>, Integer> amounts = Map.of(add, 7, dummy, 80, change, 8);
        var changes = ForgeAtmospherePrototype.collectChangedCells(List.of(add, dummy, delete, change, untracked),
            k -> k.x() < 4 ? a : k.x() == 4 ? b : missing, old::get, k -> amounts.getOrDefault(k, 0),
            MaterialChunkData.Cell::new);
        assertEquals(Map.of(a, List.of(cell(0, 7), cell(2, 0)), b, List.of(cell(4, 8))), changes);
        assertEquals(Map.of(add, cell(0, 7), dummy, cell(1, 80), untouched, cell(3, 82)), oldA);
        assertEquals(Map.of(change, cell(4, 8)), oldB);
    }

    private static AtmosphereGrid.CellKey<String> key(int x) { return new AtmosphereGrid.CellKey<>("d", x, 0, 0); }
    private static MaterialChunkData.Cell cell(int x, int amount) { return new MaterialChunkData.Cell(x, 0, 0, amount); }
}
