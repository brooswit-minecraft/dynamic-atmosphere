package io.github.brooswitminecraft.dynamicatmosphere;

/** Shared world-to-atmosphere-grid coordinate layout. */
public final class AtmosphereGridLayout {

    public static final int CELL_SIZE = 4;
    public static final int UNITS_PER_BLOCK = 8;
    public static final int FULL_CELL = CELL_SIZE * CELL_SIZE * CELL_SIZE * UNITS_PER_BLOCK;

    /** Convert the amount slot of each legacy x/y/z/amount tuple without mutating the input tag. */
    static int[] fromThousandUnitCells(int[] encoded) {
        int[] cells = encoded.clone();
        for (int i = 3; i < cells.length; i += 4) {
            int old = cells[i];
            if (old <= 0 || old > 1_000_000) throw new IllegalArgumentException("invalid legacy cell amount");
            cells[i] = Math.max(1, (int) (((long) old * FULL_CELL + 500) / 1000));
        }
        return cells;
    }

    public static final int SIMULATION_INTERVAL_TICKS = 120;
    public static final int PRODUCER_INTERVAL_TICKS = 300;
    private static final int MINECRAFT_CHUNK_SIZE = 16;
    private static final int CELLS_PER_CHUNK = MINECRAFT_CHUNK_SIZE / CELL_SIZE;

    private AtmosphereGridLayout() {
    }

    public static int cellCoordinate(int blockCoordinate) {
        return Math.floorDiv(blockCoordinate, CELL_SIZE);
    }

    public static int chunkCoordinate(int cellCoordinate) {
        return Math.floorDiv(cellCoordinate, CELLS_PER_CHUNK);
    }

    public static int capacityForAirBlocks(int airBlocks) {
        int volume = CELL_SIZE * CELL_SIZE * CELL_SIZE;
        return Math.clamp(airBlocks, 0, volume) * UNITS_PER_BLOCK;
    }

    public static int simulationIntervalTicks() {
        return AtmospherePack.interval("dynamicatmosphere:vapor", DynamicAtmosphereServerConfig.snapshot().vapor().simulationIntervalTicks());
    }

    public static boolean isSimulationTick(long tick) {
        return tick > 0 && tick % simulationIntervalTicks() == 0;
    }

    public static long nextSimulationTick(long tick) {
        int interval = simulationIntervalTicks();
        return Math.multiplyExact(Math.floorDiv(tick, interval) + 1, (long) interval);
    }
}
