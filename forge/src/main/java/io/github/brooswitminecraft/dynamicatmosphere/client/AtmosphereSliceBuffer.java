package io.github.brooswitminecraft.dynamicatmosphere.client;

import java.util.Arrays;

/** Camera-relative positions are converted to the GPU's float format after clipping. */
final class AtmosphereSliceBuffer {
    float[] xyz = new float[384];
    int[] offsets = new int[65]; // In floats, including an end sentinel.
    int[] rgb = new int[64];
    int[] alpha = new int[64];
    double[] depths = new double[64];
    int size;
    int skipped;

    void begin(int count, double depth, int opacity) {
        if (size == alpha.length) {
            int capacity = size + size / 2;
            rgb = Arrays.copyOf(rgb, capacity);
            alpha = Arrays.copyOf(alpha, capacity);
            depths = Arrays.copyOf(depths, capacity);
            offsets = Arrays.copyOf(offsets, capacity + 1);
        }
        int end = Math.addExact(offsets[size], 3 * count);
        if (end > xyz.length) xyz = Arrays.copyOf(xyz, Math.max(end, xyz.length + xyz.length / 2));
        depths[size] = depth;
        alpha[size] = opacity;
        offsets[++size] = end;
    }

    void vertex(int offset, double x, double y, double z) {
        xyz[offset] = (float) x;
        xyz[offset + 1] = (float) y;
        xyz[offset + 2] = (float) z;
    }

    void clear() {
        size = 0;
        skipped = 0;
    }
}
