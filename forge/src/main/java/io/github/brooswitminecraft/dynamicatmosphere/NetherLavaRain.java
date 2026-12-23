package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    /** Half-width of the box a tracked drop may spread in under Flowing Fluids, and must be walled or floored in. */
    static final int DROP_RADIUS = 4;
    /** No other lava may be this close to a drop, at placement or at clean-up, so all lava in its box is its own. */
    static final int CLEAR_RADIUS = DROP_RADIUS + 1;
    /** Fluid amount of one drop (flowing, never a source). */
    static final int DROP_AMOUNT = 3;
    /** Most drops one dimension may have tracked at once; a full ledger places no more. */
    static final int MAX_TRACKED_DROPS = 32;

    enum Reclaim { DONE, RECLAIM, ABANDON }

    /**
     * What to do with a tracked drop once its lifetime is over. Vanilla dries a sourceless flowing
     * drop by itself, leaving nothing ({@link Reclaim#DONE}). Flowing Fluids keeps the amount and
     * spreads it, so the lava left in the drop's box is cleared ({@link Reclaim#RECLAIM}), but only
     * while it can all be the drop's own: no source in the box, no lava in the ring just outside it,
     * and no more lava than was placed. Anything else means other lava reached it, and the drop is
     * dropped from tracking without touching a block ({@link Reclaim#ABANDON}).
     */
    static Reclaim reclaim(int placed, int lavaInBox, boolean sourceInBox, boolean lavaInRing) {
        if (lavaInBox <= 0) return Reclaim.DONE;
        if (sourceInBox || lavaInRing || lavaInBox > placed) return Reclaim.ABANDON;
        return Reclaim.RECLAIM;
    }

    /**
     * In-memory record of the drops each dimension placed, oldest first, at most
     * {@link #MAX_TRACKED_DROPS} per dimension. A drop is handed back once its lifetime is over;
     * one whose area is not loaded yet can be kept for later.
     */
    static final class DropLedger<K, P> {
        record Drop<P>(P pos, long placedTick) { }
        private final Map<K, ArrayDeque<Drop<P>>> drops = new HashMap<>();

        boolean hasRoom(K key) {
            var list = drops.get(key);
            return list == null || list.size() < MAX_TRACKED_DROPS;
        }

        boolean track(K key, P pos, long tick) {
            if (!hasRoom(key)) return false;
            drops.computeIfAbsent(key, k -> new ArrayDeque<>()).addLast(new Drop<>(pos, tick));
            return true;
        }

        /** Removes and returns the drops of {@code key} at least {@code lifetime} ticks old ({@code lifetime < 0}: all). */
        List<Drop<P>> due(K key, long tick, int lifetime) {
            var list = drops.get(key);
            var out = new ArrayList<Drop<P>>();
            if (list == null) return out;
            while (!list.isEmpty() && (lifetime < 0 || tick - list.peekFirst().placedTick() >= lifetime))
                out.add(list.pollFirst());
            if (list.isEmpty()) drops.remove(key);
            return out;
        }

        /** Puts a drop that could not be handled yet back at the front, keeping its age. */
        void keep(K key, Drop<P> drop) {
            drops.computeIfAbsent(key, k -> new ArrayDeque<>()).addFirst(drop);
        }

        int size(K key) {
            var list = drops.get(key);
            return list == null ? 0 : list.size();
        }

        Set<K> keys() {
            return Set.copyOf(drops.keySet());
        }

        void clear() {
            drops.clear();
        }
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
