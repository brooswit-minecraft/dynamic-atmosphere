package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.HashMap;
import java.util.Map;

/**
 * Pure policy for Nether Fog lava rain: where it may fall, when a fog cell is ready, how far a
 * drop may fall before something stops it, and how many lava drops a dimension may place per
 * minute. Kept free of world types so each rule is unit-testable; the runtime supplies the
 * world reads.
 */
final class NetherLavaRain {
    /** Rain must fall at least this many blocks so it reads as rain, not a puddle forming. */
    static final int MIN_DROP = 2;
    static final int NO_LANDING = Integer.MIN_VALUE;
    static final int TICKS_PER_MINUTE = 1200;

    enum Column { AIR, FLOOR, BLOCKED }

    @FunctionalInterface
    interface ColumnProbe {
        Column at(int y);
    }

    /** Whether the block at height {@code y} of the rain column is in a Nether biome. */
    @FunctionalInterface
    interface NetherProbe {
        boolean at(int y);
    }

    private NetherLavaRain() { }

    /**
     * Where one rain column lands, or {@link #NO_LANDING}. In an ultraWarm dimension this is just
     * {@link #landing}. Anywhere else (the Nether Depths overlay) every block from the start down
     * to the landing must be in a Nether biome, checked on the column itself rather than on the
     * fog cell, so a cell straddling a biome border never rains, or leaves lava, on its non-Nether
     * side or into a non-Nether pocket below it.
     */
    static int rainLanding(boolean ultraWarm, int startY, int minY, int maxFall, ColumnProbe column, NetherProbe nether) {
        if (!ultraWarm && !nether.at(startY)) return NO_LANDING;
        int landing = landing(startY, minY, maxFall, column);
        if (landing == NO_LANDING || ultraWarm) return landing;
        for (int y = startY - 1; y >= landing; y--) {
            if (!nether.at(y)) return NO_LANDING;
        }
        return landing;
    }

    static boolean ready(int amount, int capacity, double minFullness, int cost) {
        return capacity > 0 && amount >= cost && amount >= minFullness * capacity;
    }

    /**
     * Falls from {@code startY} (the bottom block layer of the fog cell) straight down through
     * air. Returns the Y of the air block resting on the first sturdy, non-fluid floor, or
     * {@link #NO_LANDING} when the start is not open, something other than a sturdy floor stops
     * the drop (fluid, a ledge, a slab edge), the floor is closer than {@link #MIN_DROP}, or no
     * floor comes within {@code maxFall} blocks or above {@code minY}.
     */
    static int landing(int startY, int minY, int maxFall, ColumnProbe probe) {
        if (maxFall <= 0 || startY <= minY || probe.at(startY) != Column.AIR) return NO_LANDING;
        for (int fallen = 1; fallen <= maxFall; fallen++) {
            int y = startY - fallen;
            if (y < minY) return NO_LANDING;
            Column column = probe.at(y);
            if (column == Column.AIR) continue;
            if (column == Column.BLOCKED) return NO_LANDING;
            int landing = y + 1;
            return startY - landing >= MIN_DROP ? landing : NO_LANDING;
        }
        return NO_LANDING;
    }

    /** A per-dimension token bucket: at most {@code perMinute} placements in any minute, no burst on start. */
    static final class Budget<K> {
        private record Bucket(double tokens, long tick) { }
        private final Map<K, Bucket> buckets = new HashMap<>();

        boolean tryTake(K key, long tick, int perMinute) {
            if (perMinute <= 0) return false;
            var bucket = buckets.get(key);
            double tokens = bucket == null ? 0
                : Math.min(perMinute, bucket.tokens() + Math.max(0, tick - bucket.tick()) * (double) perMinute / TICKS_PER_MINUTE);
            boolean taken = tokens >= 1;
            buckets.put(key, new Bucket(taken ? tokens - 1 : tokens, tick));
            return taken;
        }

        void clear() {
            buckets.clear();
        }
    }
}
