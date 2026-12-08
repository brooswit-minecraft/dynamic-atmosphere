package io.github.brooswitminecraft.dynamicatmosphere.client;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.function.BiConsumer;

/** Repeatable CPU-only ordering benchmark. Times include submission, sorting/merging,
 * consuming every slice and releasing frame references. Geometry generation is excluded. */
public final class AtmosphereOrderBenchmark {
    record Volume(List<AtmosphereVolumeGeometry.Slice> slices, AtmosphereRenderMaterial material) {}
    record Item(AtmosphereVolumeGeometry.Slice slice, AtmosphereRenderMaterial material) {}
    static final class Cursor {
        final Volume volume;
        final long sequence;
        int index;
        Cursor(Volume volume, long sequence) {
            this.volume = volume;
            this.sequence = sequence;
            index = volume.slices().size() - 1;
        }
        double depth() { return volume.slices().get(index).depth(); }
    }

    static void heapFrame(List<Volume> volumes, BiConsumer<AtmosphereVolumeGeometry.Slice, AtmosphereRenderMaterial> sink) {
        var heap = new PriorityQueue<>(Comparator.comparingDouble(Cursor::depth).reversed()
            .thenComparingLong(cursor -> cursor.sequence));
        long sequence = 0;
        for (var volume : volumes) {
            if (!volume.slices().isEmpty()) heap.add(new Cursor(volume, sequence++));
        }
        while (!heap.isEmpty()) {
            var cursor = heap.remove();
            var item = new Item(cursor.volume.slices().get(cursor.index), cursor.volume.material());
            if (--cursor.index >= 0) heap.add(cursor);
            sink.accept(item.slice(), item.material());
        }
    }

    static List<Volume> fixture(int count, boolean jitter) {
        var random = new Random(47);
        var result = new ArrayList<Volume>();
        for (int i = 0; i < count; i++) {
            double base = random.nextInt(160);
            var slices = new ArrayList<AtmosphereVolumeGeometry.Slice>(4);
            for (int j = 0; j < 4; j++) {
                double depth = base + j + (jitter && (j == 0 || j == 3) ? random.nextDouble() * 0.5 : 0);
                slices.add(new AtmosphereVolumeGeometry.Slice(depth, i * 4 + j, List.of()));
            }
            var material = i % 7 == 0 ? AtmosphereRenderMaterial.VAPOR : AtmosphereRenderMaterial.SMOKE;
            result.add(new Volume(List.copyOf(slices), material));
        }
        return result;
    }

    static void flatFrame(List<Volume> volumes, AtmosphereSliceOrder order,
                          BiConsumer<AtmosphereVolumeGeometry.Slice, AtmosphereRenderMaterial> sink) {
        for (var volume : volumes) order.add(volume.slices(), volume.material());
        order.draw(sink);
        order.clear();
    }

    static void verify(List<Volume> volumes, AtmosphereSliceOrder order) {
        var expected = new ArrayList<Item>();
        heapFrame(volumes, (slice, material) -> expected.add(new Item(slice, material)));
        int[] position = {0};
        flatFrame(volumes, order, (slice, material) -> {
            var e = expected.get(position[0]++);
            if (slice != e.slice() || material != e.material()) throw new AssertionError("order differs at " + (position[0]-1));
        });
        if (position[0] != expected.size()) throw new AssertionError("missing slices");
    }

    private static long checksum;
    private static volatile long blackhole;
    private static final BiConsumer<AtmosphereVolumeGeometry.Slice, AtmosphereRenderMaterial> CONSUME =
        (slice, material) -> checksum = 31 * checksum + Float.floatToRawIntBits(slice.alpha())
            + (material == AtmosphereRenderMaterial.SMOKE ? 1 : 0);

    private static long median(long[] samples) {
        Arrays.sort(samples);
        return samples[samples.length / 2];
    }

    private static void run(int count, boolean jitter) {
        var volumes = fixture(count, jitter);
        var order = new AtmosphereSliceOrder();
        verify(volumes, order);
        Runnable[] routines = {() -> heapFrame(volumes,CONSUME), () -> flatFrame(volumes,order,CONSUME)};
        int rounds = 31;
        long[][] times = new long[2][rounds];
        long[][] bytes = new long[2][rounds];
        var bean = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        long id = Thread.currentThread().getId();
        for (int round = -18; round < rounds; round++) {
            for (int k=0; k<2; k++) {
                int impl = (round + k) & 1;
                checksum = 0;
                long allocated = bean.getThreadAllocatedBytes(id);
                long start = System.nanoTime();
                routines[impl].run();
                long elapsed = System.nanoTime() - start;
                long used = bean.getThreadAllocatedBytes(id) - allocated;
                blackhole = checksum;
                if (round >= 0) {
                    times[impl][round] = elapsed;
                    bytes[impl][round] = used;
                }
            }
        }
        System.out.printf("%d volumes x4 slices, jitter=%s: heap %.3f ms / %d B, flat %.3f ms / %d B%n",
            count, jitter, median(times[0])/1e6, median(bytes[0]), median(times[1])/1e6, median(bytes[1]));
    }

    public static void main(String[] args) {
        run(128, true);
        run(24500, false);
        run(24500, true);
    }
}
