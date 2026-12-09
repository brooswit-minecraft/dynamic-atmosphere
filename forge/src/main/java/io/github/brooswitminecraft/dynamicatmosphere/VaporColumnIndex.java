package io.github.brooswitminecraft.dynamicatmosphere;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.BitSet;

/** Occupied cell heights only. Rain eligibility is evaluated at query time. */
public final class VaporColumnIndex {
    private final Long2ObjectOpenHashMap<IntArrayList> columns = new Long2ObjectOpenHashMap<>();

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    public void add(int x, int y, int z) {
        long key = key(x, z);
        var heights = columns.get(key);
        if (heights == null) {
            heights = new IntArrayList(4);
            columns.put(key, heights);
        }
        if (!heights.contains(y)) heights.add(y);
    }

    public void remove(int x, int y, int z) {
        long key = key(x, z);
        var heights = columns.get(key);
        if (heights == null) return;
        heights.rem(y);
        if (heights.isEmpty()) columns.remove(key);
    }

    public boolean isEmpty() { return columns.isEmpty(); }

    public void clear() { columns.clear(); }

    public void collect(int x, int z, int minBlockY, int height, BitSet target) {
        var heights = columns.get(key(x, z));
        if (heights == null || height <= 0) return;
        int step = AtmosphereGridLayout.CELL_SIZE;
        int first = Math.floorDiv(minBlockY + step / 2, step);
        int lastOffset = (height - 1) / step;
        for (int i = 0; i < heights.size(); i++) {
            int offset = heights.getInt(i) - first;
            if (offset >= 0 && offset <= lastOffset) target.set(offset);
        }
    }
}
