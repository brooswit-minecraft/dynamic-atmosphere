package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.Arrays;
import java.util.function.Supplier;

/**
 * Fixed-size transient terrain facts for one loaded chunk: empty-block count,
 * downward-barrier presence and liquid-block count per structural cell. Shared by Vapor, Smoke and every
 * {@link AtmosphereMaterial} grid, all of which use the same structural cell layout
 * ({@link AtmosphereGridLayout#CELL_SIZE}); each grid derives its own capacity from
 * these facts with its own formula instead of keeping a separate identical scan/cache.
 */
final class TerrainFactsCache {
    /** One terrain scan's raw result: empty blocks, whether it blocks downward transfer, liquid blocks. */
    record Scan(int emptyBlocks, boolean downwardBarrier, int liquidBlocks) {
        Scan(int emptyBlocks, boolean downwardBarrier) { this(emptyBlocks, downwardBarrier, 0); }
    }

    private static final int SIDE = 16 / AtmosphereGridLayout.CELL_SIZE;
    private static final int VOLUME =
        AtmosphereGridLayout.CELL_SIZE * AtmosphereGridLayout.CELL_SIZE * AtmosphereGridLayout.CELL_SIZE;
    private final int minCellY;
    private final byte[] emptyBlockCount;
    private final byte[] downwardBarrier;
    private final byte[] liquidBlockCount;
    /**
     * MINECRAFT-436: bumped whenever a block change actually invalidates any cell in this chunk
     * (never on a no-op block change that doesn't affect classification), and on {@link #clear()}.
     * Lets a caller outside this cache (a cross-tick cell snapshot cache keyed by chunk) detect
     * "did this chunk's capacity possibly change" cheaply -- a single long comparison -- instead
     * of re-deriving capacity for every cell to find out, without needing its own hook into block
     * events. Capacity invalidation is already unified across Vapor/Smoke/every material through
     * this one shared cache, so one counter per chunk covers all of them.
     */
    private long generation;

    TerrainFactsCache(int minBlockY, int maxBlockY) {
        if (maxBlockY <= minBlockY) throw new IllegalArgumentException("Empty chunk height");
        minCellY = AtmosphereGridLayout.cellCoordinate(minBlockY);
        int maxCellY = AtmosphereGridLayout.cellCoordinate(maxBlockY - 1);
        emptyBlockCount = new byte[Math.multiplyExact(maxCellY - minCellY + 1, SIDE * SIDE)];
        downwardBarrier = new byte[emptyBlockCount.length];
        liquidBlockCount = new byte[emptyBlockCount.length];
        clear();
    }

    /** Monotonically increasing; never decreases. Only equality/inequality is meaningful. */
    long generation() { return generation; }

    /** -1 means unknown and needs a terrain scan. */
    int emptyBlockCount(int x, int y, int z) {
        int index = index(x, y, z);
        return index < 0 ? -1 : emptyBlockCount[index];
    }

    /**
     * Returns the cell's empty-block count, scanning and caching it via {@code scan} on first
     * use. The production seam every grid (Vapor, Smoke, every material) calls through: whichever
     * grid asks first pays for the scan, and the rest reuse the cached facts untouched.
     */
    int emptyBlockCount(int x, int y, int z, Supplier<Scan> scan) {
        int known = emptyBlockCount(x, y, z);
        if (known >= 0) return known;
        Scan result = scan.get();
        put(x, y, z, result.emptyBlocks(), result.downwardBarrier(), result.liquidBlocks());
        return result.emptyBlocks();
    }

    /** -1 means unknown; otherwise 0/1. */
    int downwardBarrier(int x, int y, int z) {
        int index = index(x, y, z);
        return index < 0 || emptyBlockCount[index] < 0 ? -1 : downwardBarrier[index];
    }

    /** Blocks holding any fluid; -1 means unknown. Never causes a scan. */
    int liquidBlockCount(int x, int y, int z) {
        int index = index(x, y, z);
        return index < 0 || emptyBlockCount[index] < 0 ? -1 : liquidBlockCount[index];
    }

    void put(int x, int y, int z, int emptyBlocks, boolean containsDownwardBarrier) {
        put(x, y, z, emptyBlocks, containsDownwardBarrier, 0);
    }

    void put(int x, int y, int z, int emptyBlocks, boolean containsDownwardBarrier, int liquidBlocks) {
        if (emptyBlocks < 0 || emptyBlocks > VOLUME) {
            throw new IllegalArgumentException("Invalid empty-block count");
        }
        if (liquidBlocks < 0 || liquidBlocks > VOLUME) {
            throw new IllegalArgumentException("Invalid liquid-block count");
        }
        int index = index(x, y, z);
        if (index >= 0) {
            emptyBlockCount[index] = (byte) emptyBlocks;
            downwardBarrier[index] = (byte) (containsDownwardBarrier ? 1 : 0);
            liquidBlockCount[index] = (byte) liquidBlocks;
        }
    }

    void blockChanged(int blockX, int blockY, int blockZ, boolean previousEmptySpace, boolean nextEmptySpace,
                      boolean previousDownwardBarrier, boolean nextDownwardBarrier,
                      boolean previousLiquid, boolean nextLiquid) {
        if (previousEmptySpace == nextEmptySpace && previousDownwardBarrier == nextDownwardBarrier
            && previousLiquid == nextLiquid) return;
        int index = index(AtmosphereGridLayout.cellCoordinate(blockX), AtmosphereGridLayout.cellCoordinate(blockY),
            AtmosphereGridLayout.cellCoordinate(blockZ));
        if (index >= 0) {
            emptyBlockCount[index] = -1;
            generation++;
        }
    }

    void blockChanged(int blockX, int blockY, int blockZ, boolean previousEmptySpace, boolean nextEmptySpace,
                      boolean previousDownwardBarrier, boolean nextDownwardBarrier) {
        blockChanged(blockX, blockY, blockZ, previousEmptySpace, nextEmptySpace,
            previousDownwardBarrier, nextDownwardBarrier, false, false);
    }

    void blockChanged(int blockX, int blockY, int blockZ, boolean previousEmptySpace, boolean nextEmptySpace) {
        blockChanged(blockX, blockY, blockZ, previousEmptySpace, nextEmptySpace, false, false);
    }

    void clear() {
        Arrays.fill(emptyBlockCount, (byte) -1);
        Arrays.fill(downwardBarrier, (byte) 0);
        generation++;
    }

    private int index(int x, int y, int z) {
        long row = (long) y - minCellY;
        if (row < 0 || row >= emptyBlockCount.length / (SIDE * SIDE)) return -1;
        return (int) row * SIDE * SIDE + Math.floorMod(z, SIDE) * SIDE + Math.floorMod(x, SIDE);
    }
}
