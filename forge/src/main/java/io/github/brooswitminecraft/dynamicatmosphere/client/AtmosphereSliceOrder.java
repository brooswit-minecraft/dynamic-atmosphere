package io.github.brooswitminecraft.dynamicatmosphere.client;

import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;

/** Frame-local references in a reusable buffer. Stable order for ties is volume submission order,
 * then reverse index within that volume, matching the previous back-to-front cursor merge. */
final class AtmosphereSliceOrder {
    private AtmosphereVolumeGeometry.Slice[] slices = new AtmosphereVolumeGeometry.Slice[16];
    private AtmosphereRenderMaterial[] materials = new AtmosphereRenderMaterial[16];
    private long[] keys = new long[16];
    private int[] indices = new int[16];
    private int[] scratch = new int[16];
    private final int[] counts = new int[256];
    private int size;
    private long varyingBits;

    void add(List<AtmosphereVolumeGeometry.Slice> volume, AtmosphereRenderMaterial material) {
        ensureCapacity(Math.addExact(size, volume.size()));
        for (int i = volume.size() - 1; i >= 0; i--) {
            var slice = volume.get(i);
            // Canonicalize NaNs and preserve the distinction between signed zeros, as Double.compare does.
            long bits = Double.doubleToLongBits(slice.depth());
            long descendingKey = ~(bits ^ ((bits >> 63) | Long.MIN_VALUE));
            slices[size] = slice;
            materials[size] = material;
            keys[size] = descendingKey;
            indices[size] = size;
            varyingBits |= descendingKey ^ keys[0];
            size++;
        }
    }

    boolean isEmpty() { return size == 0; }

    void draw(BiConsumer<AtmosphereVolumeGeometry.Slice, AtmosphereRenderMaterial> sink) {
        if (size < 32) {
            for (int i = 1; i < size; i++) {
                int index = indices[i];
                int j = i;
                while (j > 0 && Long.compareUnsigned(keys[index], keys[indices[j - 1]]) < 0) {
                    indices[j] = indices[j - 1];
                    j--;
                }
                indices[j] = index;
            }
        } else {
            // Stable byte-wise radix sort of indices. Aligned slice planes often have many
            // constant key bytes; those passes cannot change the order.
            for (int shift = 0; shift < Long.SIZE; shift += Byte.SIZE) {
                if (((varyingBits >>> shift) & 255) == 0) continue;
                Arrays.fill(counts, 0);
                for (int i = 0; i < size; i++) counts[digit(indices[i], shift)]++;
                int offset = 0;
                for (int i = 0; i < counts.length; i++) {
                    int count = counts[i];
                    counts[i] = offset;
                    offset += count;
                }
                for (int i = 0; i < size; i++) {
                    int index = indices[i];
                    scratch[counts[digit(index, shift)]++] = index;
                }
                int[] swap = indices;
                indices = scratch;
                scratch = swap;
            }
        }
        for (int i = 0; i < size; i++) {
            int index = indices[i];
            sink.accept(slices[index], materials[index]);
        }
    }

    void clear() {
        Arrays.fill(slices, 0, size, null);
        Arrays.fill(materials, 0, size, null);
        size = 0;
        varyingBits = 0;
    }

    private int digit(int index, int shift) {
        return (int) (keys[index] >>> shift) & 255;
    }

    private void ensureCapacity(int required) {
        if (required <= keys.length) return;
        int capacity = Math.max(required, keys.length + keys.length / 2);
        slices = Arrays.copyOf(slices, capacity);
        materials = Arrays.copyOf(materials, capacity);
        keys = Arrays.copyOf(keys, capacity);
        indices = Arrays.copyOf(indices, capacity);
        scratch = new int[capacity];
    }
}
