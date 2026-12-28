package io.github.brooswitminecraft.dynamicatmosphere;

import java.lang.management.ManagementFactory;
import net.minecraft.server.MinecraftServer;

/** Measurement only, added to a throwaway build by bench/instrument.py. Never part of a release. */
final class BenchTimer {
    static final String[] PHASES = {"import", "drains", "begin_producer", "begin_recurring", "begin_material",
        "scan_producer", "scan_recurring", "scan_material", "natural_spawns", "pack_rules", "seed_generated",
        "fans", "spread", "flush", "sync"};
    private static final int WINDOW = Integer.getInteger("dabench.window", 600);
    private static final com.sun.management.ThreadMXBean THREADS =
        (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final long[] sum = new long[PHASES.length], max = new long[PHASES.length], bytes = new long[PHASES.length];
    private static final long[] totals = new long[WINDOW], serverTicks = new long[WINDOW];
    static long sectionsChecked, sectionsWalked;
    private static long id = -1, last, lastBytes, tickTotal;
    private static int n;

    static void begin() {
        if (id < 0) id = Thread.currentThread().threadId();
        tickTotal = 0;
        lastBytes = THREADS.getThreadAllocatedBytes(id);
        last = System.nanoTime();
    }

    static void mark(int phase) {
        long now = System.nanoTime(), took = now - last;
        long b = THREADS.getThreadAllocatedBytes(id);
        sum[phase] += took;
        max[phase] = Math.max(max[phase], took);
        bytes[phase] += b - lastBytes;
        tickTotal += took;
        lastBytes = b;
        last = System.nanoTime();
    }

    static boolean closing() { return n == WINDOW - 1; }

    static void end(MinecraftServer server, String state) {
        totals[n] = tickTotal;
        long[] recent = server.getTickTimesNanos();
        serverTicks[n] = recent[Math.floorMod(server.getTickCount() - 1, recent.length)];
        if (++n < WINDOW) return;
        var out = new StringBuilder("DABENCH {\"ticks\":").append(WINDOW);
        stats(out, "da", totals);
        stats(out, "server", serverTicks);
        out.append(",\"sections_checked\":").append(sectionsChecked).append(",\"sections_walked\":").append(sectionsWalked);
        out.append(state).append(",\"phases\":{");
        for (int i = 0; i < PHASES.length; i++) {
            if (i > 0) out.append(',');
            out.append('"').append(PHASES[i]).append("\":[").append(sum[i] / 1000.0 / WINDOW).append(',')
                .append(max[i] / 1000.0).append(',').append(bytes[i] / WINDOW).append(']');
            sum[i] = max[i] = bytes[i] = 0;
        }
        System.out.println(out.append("}}"));
        n = 0;
        sectionsChecked = sectionsWalked = 0;
    }

    private static void stats(StringBuilder out, String name, long[] values) {
        long[] sorted = values.clone();
        java.util.Arrays.sort(sorted);
        long total = 0;
        for (long v : sorted) total += v;
        out.append(",\"").append(name).append("\":{\"mean\":").append(total / 1000.0 / sorted.length)
            .append(",\"p50\":").append(sorted[sorted.length / 2] / 1000.0)
            .append(",\"p95\":").append(sorted[sorted.length * 95 / 100] / 1000.0)
            .append(",\"p99\":").append(sorted[sorted.length * 99 / 100] / 1000.0)
            .append(",\"max\":").append(sorted[sorted.length - 1] / 1000.0).append('}');
    }

    private BenchTimer() { }
}
