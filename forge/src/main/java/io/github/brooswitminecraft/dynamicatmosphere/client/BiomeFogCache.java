package io.github.brooswitminecraft.dynamicatmosphere.client;

import java.util.Arrays;

/** Base biome fog colors at quart resolution. Render-thread only. */
final class BiomeFogCache<P> {
    static final int UNLOADED_COLOR = 0xc0d8ff;

    @FunctionalInterface
    interface PaletteSource<P> {
        P get(int sectionX, int sectionY, int sectionZ);
    }

    @FunctionalInterface
    interface ColorSource<P> {
        int get(P palette, int x, int y, int z);
    }

    private static final class Section<P> {
        int x, y, z;
        long frame = Long.MIN_VALUE;
        P palette;
        long filled;
        final int[] colors = new int[64];
    }

    private final Section<P>[] slots;
    private long frame;

    @SuppressWarnings("unchecked")
    BiomeFogCache(int capacity) {
        if (Integer.bitCount(capacity) != 1 || capacity <= 0)
            throw new IllegalArgumentException("Capacity must be a positive power of two");
        slots = (Section<P>[]) new Section<?>[capacity];
    }

    void beginFrame() {
        frame++;
    }

    void clear() {
        Arrays.fill(slots, null);
    }

    int color(int blockX, int blockY, int blockZ, PaletteSource<P> palettes, ColorSource<P> colors) {
        int x = blockX >> 4, y = blockY >> 4, z = blockZ >> 4;
        int hash = x * 0x8da6b343 ^ y * 0xd8163841 ^ z * 0xcb1ab31f;
        int slot = (hash ^ (hash >>> 16)) & (slots.length - 1);
        Section<P> section = slots[slot];
        if (section == null) slots[slot] = section = new Section<>();
        if (section.frame != frame || section.x != x || section.y != y || section.z != z) {
            // Full chunk and biome-only packets replace the section biome palette. Also
            // recheck absent sections each frame so newly loaded terrain takes effect.
            P palette = palettes.get(x, y, z);
            if (palette != section.palette) {
                section.palette = palette;
                section.filled = 0;
            }
            section.frame = frame;
            section.x = x;
            section.y = y;
            section.z = z;
        }
        if (section.palette == null) return UNLOADED_COLOR;
        int qx = (blockX >> 2) & 3, qy = (blockY >> 2) & 3, qz = (blockZ >> 2) & 3;
        int index = qy << 4 | qz << 2 | qx;
        long bit = 1L << index;
        if ((section.filled & bit) == 0) {
            section.colors[index] = colors.get(section.palette, qx, qy, qz);
            section.filled |= bit;
        }
        return section.colors[index];
    }
}
