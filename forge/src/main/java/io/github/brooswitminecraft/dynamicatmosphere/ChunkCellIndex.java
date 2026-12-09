package io.github.brooswitminecraft.dynamicatmosphere;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Chunk-owned cell data. Readers receive immutable lists and can serialize them off-thread. */
final class ChunkCellIndex<C extends ChunkCellIndex.Cell> {
    interface Cell {
        int x();
        int y();
        int z();
        int amount();
    }

    private static final Comparator<Cell> ORDER = Comparator.comparingInt(Cell::x)
        .thenComparingInt(Cell::y).thenComparingInt(Cell::z);
    private Long2ObjectOpenHashMap<C> indexed;
    private List<C> sorted;

    ChunkCellIndex(List<C> sortedCells) {
        sorted = sortedCells;
    }

    // x and z identify a cell within this one Minecraft chunk; retain all signed y bits.
    private static long key(Cell cell) {
        return ((long) cell.y() << 8) | ((cell.x() & 15) << 4) | (cell.z() & 15);
    }

    static void checkChanges(List<? extends Cell> changes, int chunkX, int chunkZ,
                             int minBlockY, int maxBlockY, int cellSize) {
        int width = 16 / cellSize;
        int minY = Math.floorDiv(minBlockY, cellSize);
        int maxY = Math.floorDiv(maxBlockY - 1, cellSize);
        for (Cell cell : changes) {
            if (Math.floorDiv(cell.x(), width) != chunkX || Math.floorDiv(cell.z(), width) != chunkZ
                || cell.y() < minY || cell.y() > maxY
                || cell.amount() < 0 || cell.amount() > AtmosphereGrid.MAX_STORED_AMOUNT) {
                throw new IllegalArgumentException("Invalid atmospheric chunk delta");
            }
        }
    }

    /** The caller supplies one final value per changed cell, with zero meaning removal. */
    synchronized void apply(List<C> changes) {
        if (indexed == null) {
            indexed = new Long2ObjectOpenHashMap<>(sorted.size());
            for (C cell : sorted) indexed.put(key(cell), cell);
        }
        for (C cell : changes) {
            if (cell.amount() == 0) indexed.remove(key(cell));
            else indexed.put(key(cell), cell);
        }
        sorted = null;
    }

    synchronized boolean isEmpty() {
        return indexed == null ? sorted.isEmpty() : indexed.isEmpty();
    }

    synchronized List<C> cells() {
        if (sorted == null) {
            var ordered = new ArrayList<C>(indexed.values());
            ordered.sort(ORDER);
            sorted = List.copyOf(ordered);
        }
        return sorted;
    }
}
