package io.github.brooswitminecraft.dynamicatmosphere.client;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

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
        long key;
        long frame = Long.MIN_VALUE;
        P palette;
        long filled;
        final int[] colors = new int[64];
    }

    private final Long2ObjectOpenHashMap<Section<P>> sections;
    private final long[] insertionOrder;
    private int next;
    private Section<P> last;
    private long frame;

    BiomeFogCache(int capacity) {
        sections = new Long2ObjectOpenHashMap<>(capacity);
        insertionOrder = new long[capacity];
    }

    void beginFrame() {
        frame++;
    }

    void clear() {
        sections.clear();
        next = 0;
        last = null;
    }

    int color(int blockX, int blockY, int blockZ, PaletteSource<P> palettes, ColorSource<P> colors) {
        int x = blockX >> 4, y = blockY >> 4, z = blockZ >> 4;
        // Same coordinate widths as Minecraft's SectionPos.
        long key = ((long) x & 0x3fffffL) << 42 | ((long) z & 0x3fffffL) << 20 | ((long) y & 0xfffffL);
        Section<P> section = last;
        if (section == null || section.key != key) {
            section = sections.get(key);
            if (section == null) {
                section = sections.size() == insertionOrder.length
                    ? sections.remove(insertionOrder[next]) : new Section<>();
                section.key = key;
                section.frame = Long.MIN_VALUE;
                sections.put(key, section);
                insertionOrder[next] = key;
                if (++next == insertionOrder.length) next = 0;
            }
            last = section;
        }
        if (section.frame != frame) {
            // Full chunk and biome-only packets replace the section biome palette. Also
            // recheck absent sections each frame so newly loaded terrain takes effect.
            P palette = palettes.get(x, y, z);
            if (palette != section.palette) {
                section.palette = palette;
                section.filled = 0;
            }
            section.frame = frame;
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
