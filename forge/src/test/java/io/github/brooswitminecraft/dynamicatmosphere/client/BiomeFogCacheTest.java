package io.github.brooswitminecraft.dynamicatmosphere.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BiomeFogCacheTest {
    @Test
    void resolvesOncePerFrameAndReusesColorsUntilPaletteChanges() {
        var cache = new BiomeFogCache<int[]>(8);
        int[][] current = {new int[64]};
        int[] counts = new int[2];
        current[0][63] = 0x121212;
        BiomeFogCache.PaletteSource<int[]> palettes = (sx, sy, sz) -> {
            counts[0]++;
            assertEquals(-1, sx);
            assertEquals(-2, sy);
            assertEquals(3, sz);
            return current[0];
        };
        BiomeFogCache.ColorSource<int[]> colors = (palette, x, y, z) -> {
            counts[1]++;
            return palette[y << 4 | z << 2 | x];
        };
        cache.beginFrame();
        assertEquals(0x121212, cache.color(-1, -17, 63, palettes, colors));
        assertEquals(0x121212, cache.color(-3, -19, 61, palettes, colors));
        assertEquals(0, cache.color(-16, -32, 48, palettes, colors));
        assertArrayEquals(new int[]{1, 2}, counts);

        cache.beginFrame();
        assertEquals(0x121212, cache.color(-1, -17, 63, palettes, colors));
        assertArrayEquals(new int[]{2, 2}, counts);

        current[0] = current[0].clone();
        current[0][63] = 0x345678;
        cache.beginFrame();
        assertEquals(0x345678, cache.color(-1, -17, 63, palettes, colors));
        current[0] = null;
        cache.beginFrame();
        assertEquals(BiomeFogCache.UNLOADED_COLOR, cache.color(-1, -17, 63, palettes, colors));
        current[0] = new int[64];
        cache.beginFrame();
        assertEquals(0, cache.color(-1, -17, 63, palettes, colors));
        assertArrayEquals(new int[]{5, 4}, counts);

        current[0][63] = 17;
        cache.clear();
        assertEquals(17, cache.color(-1, -17, 63, palettes, colors));
        assertArrayEquals(new int[]{6, 5}, counts);
    }

    @Test
    void slotCollisionsRespectSectionCoordinatesAndPaletteIdentity() {
        var cache = new BiomeFogCache<int[]>(1);
        var first = new int[]{1};
        var second = new int[]{42};
        BiomeFogCache.PaletteSource<int[]> palettes = (x, y, z) -> x == 0 ? first : second;
        BiomeFogCache.ColorSource<int[]> colors = (p, x, y, z) -> p[0];
        cache.beginFrame();
        assertEquals(1, cache.color(0, 0, 0, palettes, colors));
        assertEquals(42, cache.color(16, 0, 0, palettes, colors));
        assertEquals(1, cache.color(0, 0, 0, palettes, colors));
    }
}
