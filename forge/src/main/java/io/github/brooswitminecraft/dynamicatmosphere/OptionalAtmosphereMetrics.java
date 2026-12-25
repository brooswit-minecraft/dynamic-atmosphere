package io.github.brooswitminecraft.dynamicatmosphere;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * A soft integration with Sickos Observability. Discovery/registration is once
 * per prototype, with no linking dependency or class-name probing per tick.
 * All values are existing server-thread aggregates; no world queries, player
 * labels, cells, network transport or SDK types belong here.
 */
final class OptionalAtmosphereMetrics {
    static final int INTERVAL_TICKS = 20;
    static final String SOURCES = "dynamicatmosphere.sources.processed";
    static final String REMAINING = "dynamicatmosphere.work.remaining";
    static final String PENDING = "dynamicatmosphere.pending.imports";
    static final String MOVED = "dynamicatmosphere.material.moved";
    private static final String API = "io.github.brooswitminecraft.observability.ObservabilityApi";

    interface Port {
        boolean enabled();
        void record(String metric, double value);
    }

    private Port port;
    private long previousMoved = -1;
    private long lastSampleTick = -1;

    OptionalAtmosphereMetrics(Port port) {
        this.port = port;
    }

    static OptionalAtmosphereMetrics discover() {
        try {
            return bind(Class.forName(API, false, OptionalAtmosphereMetrics.class.getClassLoader()));
        } catch (ClassNotFoundException | LinkageError | SecurityException unavailable) {
            return new OptionalAtmosphereMetrics(null);
        }
    }

    static OptionalAtmosphereMetrics bind(Class<?> api) {
        try {
            var lookup = MethodHandles.publicLookup();
            var schema = MethodType.methodType(boolean.class, String.class, String.class);
            var histogram = lookup.findStatic(api, "registerHistogram", schema);
            var counter = lookup.findStatic(api, "registerCounter", schema);
            var enabled = lookup.findStatic(api, "enabled", MethodType.methodType(boolean.class));
            var record = lookup.findStatic(api, "record", MethodType.methodType(void.class, String.class, double.class));
            if (!(boolean) histogram.invokeExact(SOURCES, "{source}")
                || !(boolean) histogram.invokeExact(REMAINING, "1")
                || !(boolean) histogram.invokeExact(PENDING, "{chunk}")
                || !(boolean) counter.invokeExact(MOVED, "{unit}")) {
                return new OptionalAtmosphereMetrics(null);
            }
            return new OptionalAtmosphereMetrics(new ReflectivePort(enabled, record));
        } catch (Throwable incompatible) {
            rethrowFatal(incompatible);
            return new OptionalAtmosphereMetrics(null);
        }
    }

    /** Called only after an accepted simulation tick. The disabled path does
     * not even read the atmosphere counters, and never invokes record. */
    boolean shouldSample(long acceptedTick) {
        if (port == null || acceptedTick <= 0 || acceptedTick % INTERVAL_TICKS != 0
            || lastSampleTick == acceptedTick) return false;
        lastSampleTick = acceptedTick;
        try {
            if (port.enabled()) return true;
            previousMoved = -1;
        } catch (RuntimeException | LinkageError incompatible) {
            port = null;
        }
        return false;
    }

    void record(int processedSources, boolean workRemaining, int pendingImports, long cumulativeMoved) {
        if (port == null) return;
        // A newly enabled/started/reset stream does not attribute earlier
        // work to this observation window or fabricate a negative counter.
        long delta = previousMoved >= 0 && cumulativeMoved >= previousMoved
            ? cumulativeMoved - previousMoved : 0;
        previousMoved = cumulativeMoved;
        try {
            port.record(SOURCES, processedSources);
            port.record(REMAINING, workRemaining ? 1 : 0);
            port.record(PENDING, pendingImports);
            port.record(MOVED, delta);
        } catch (RuntimeException | LinkageError incompatible) {
            // A missing/incompatible optional observer must not affect the
            // simulation. Stop trying for this prototype after such failure.
            port = null;
        }
    }

    void reset() {
        previousMoved = -1;
        lastSampleTick = -1;
    }

    private record ReflectivePort(MethodHandle enabledHandle, MethodHandle recordHandle) implements Port {
        @Override public boolean enabled() {
            try {
                return (boolean) enabledHandle.invokeExact();
            } catch (Throwable failure) {
                rethrowFatal(failure);
                throw new IllegalStateException("Optional metrics unavailable");
            }
        }

        @Override public void record(String metric, double value) {
            try {
                recordHandle.invokeExact(metric, value);
            } catch (Throwable failure) {
                rethrowFatal(failure);
                throw new IllegalStateException("Optional metrics unavailable");
            }
        }
    }

    private static void rethrowFatal(Throwable failure) {
        if (failure instanceof VirtualMachineError fatal) throw fatal;
        if (failure instanceof ThreadDeath fatal) throw fatal;
    }
}
