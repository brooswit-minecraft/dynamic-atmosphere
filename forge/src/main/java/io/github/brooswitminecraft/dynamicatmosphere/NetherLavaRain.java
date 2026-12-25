package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceLocation;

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

    /** Full netherrack. */
    static final ResourceLocation NETHERRACK = ResourceLocation.withDefaultNamespace("netherrack");
    /**
     * Layered Blocks' netherrack, which Layered Block Generation puts in place of natural netherrack.
     * Matched by exact id so this mod needs no Layered Blocks dependency to recognise it.
     */
    static final ResourceLocation LAYERED_NETHERRACK = ResourceLocation.fromNamespaceAndPath("dynamicterrain", "layered_netherrack");

    /** Falling deposits of a shower keep this policy; the older cycle's falling sources have their own id. */
    static final String DROP_RULE = "dynamicatmosphere:nether_fog_rain", SOURCE_RULE = "dynamicatmosphere:nether_fog_source";

    private NetherLavaRain() { }

    /**
     * The one netherrack source match, shared by the section prefilter and the per-block check:
     * full netherrack and that exact layered material, nothing else (no basalt, no other layered block).
     */
    static boolean isNetherrackSource(ResourceLocation block) {
        return NETHERRACK.equals(block) || LAYERED_NETHERRACK.equals(block);
    }

    /**
     * Whether a chunk section is worth sampling for netherrack fog. {@code blocksMayHave} asks the
     * section's block palette whether any block id may satisfy a test; {@code biomesMayHaveNether}
     * asks its biome palette for a Nether biome, and is only consulted outside ultraWarm dimensions.
     */
    static boolean sectionMayEmit(boolean ultraWarm, Predicate<Predicate<ResourceLocation>> blocksMayHave,
                                  BooleanSupplier biomesMayHaveNether) {
        return blocksMayHave.test(NetherLavaRain::isNetherrackSource) && (ultraWarm || biomesMayHaveNether.getAsBoolean());
    }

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

    /** Fluid amount of one lava deposit: flowing, never a source. */
    static final int DROP_AMOUNT = 3;
    /** Half-width of the area around a deposit that must be floored or walled, so its lava stays put. */
    static final int DROP_RADIUS = 4;
    /** No lava at all, of any origin, may be this close to a new deposit (same height or one up or down). */
    static final int SPACING_RADIUS = DROP_RADIUS + 1;

    /**
     * Whether a shower may condense into a lava deposit. A deposit is finite: {@link #DROP_AMOUNT}
     * flowing levels written into one air block, never a source and never replacing anything.
     * Vanilla dries it on its next fluid tick. Flowing Fluids keeps it as a small finite puddle,
     * and nothing here ever removes it, or any other lava, again. Instead deposits are bounded:
     * one goes only into air whose area is floored or walled, and only where no lava of any origin
     * is within {@link #SPACING_RADIUS}, so a puddle, or lava that arrives later, blocks further
     * deposits there instead of being added to or erased. Anything not known to be safe (an
     * unloaded neighbour, fluid on the floor, an open edge) means no deposit.
     */
    static boolean mayDeposit(boolean landingAir, boolean areaContained, int lavaWithinSpacing) {
        return landingAir && areaContained && lavaWithinSpacing == 0;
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

        /** Returns a placement that was taken but could not be used. */
        void giveBack(K key) {
            buckets.computeIfPresent(key, (dimension, bucket) -> new Bucket(bucket.tokens() + 1, bucket.tick()));
        }

        void clear() {
            buckets.clear();
        }
    }
}
