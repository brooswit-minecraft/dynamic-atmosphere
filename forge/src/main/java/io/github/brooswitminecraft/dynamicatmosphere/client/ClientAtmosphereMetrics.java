package io.github.brooswitminecraft.dynamicatmosphere.client;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Sample client-thread work, never the per-vertex or mesh worker hot path.
 * Registration is optional and once-only; the observer owns consent and export.
 * Durations are CPU-side elapsed wall time, not GPU execution time. */
public final class ClientAtmosphereMetrics {
    static final String VOLUME_MS = "dynamicatmosphere.client.volume_draw_ms";
    static final String CELLS = "dynamicatmosphere.client.volume_cells";
    static final String SLICES = "dynamicatmosphere.client.volume_slices";
    static final String VERTICES = "dynamicatmosphere.client.volume_vertices";
    static final String LIGHT_MS = "dynamicatmosphere.client.illumination_update_ms";
    static final String SKY_PENDING = "dynamicatmosphere.client.sky_pending";
    static final String DIRTY = "dynamicatmosphere.client.mesh_dirty";
    static final int INTERVAL = 32;
    private static final String API = "io.github.brooswitminecraft.observability.ObservabilityApi";

    interface Port {
        boolean enabled();
        void record(String name, double value);
    }

    private static final class Holder {
        static final ClientAtmosphereMetrics INSTANCE = discover();
    }
    public static ClientAtmosphereMetrics instance() { return Holder.INSTANCE; }
    private Port port;
    private int volumeFrame, lightFrame;

    ClientAtmosphereMetrics(Port port) { this.port = port; }

    private static ClientAtmosphereMetrics discover() {
        try {
            return bind(Class.forName(API, false, ClientAtmosphereMetrics.class.getClassLoader()));
        } catch (ClassNotFoundException | LinkageError | SecurityException unavailable) {
            return new ClientAtmosphereMetrics(null);
        }
    }

    static ClientAtmosphereMetrics bind(Class<?> api) {
        try {
            var lookup = MethodHandles.publicLookup();
            var register = lookup.findStatic(api, "registerHistogram",
                MethodType.methodType(boolean.class, String.class, String.class));
            var enabled = lookup.findStatic(api, "enabled", MethodType.methodType(boolean.class));
            var record = lookup.findStatic(api, "record",
                MethodType.methodType(void.class, String.class, double.class));
            if (!(boolean) register.invokeExact(VOLUME_MS,"ms")
                || !(boolean) register.invokeExact(CELLS,"{cell}")
                || !(boolean) register.invokeExact(SLICES,"1")
                || !(boolean) register.invokeExact(VERTICES,"1")
                || !(boolean) register.invokeExact(LIGHT_MS,"ms")
                || !(boolean) register.invokeExact(SKY_PENDING,"1")
                || !(boolean) register.invokeExact(DIRTY,"1")) {
                return new ClientAtmosphereMetrics(null);
            }
            return new ClientAtmosphereMetrics(new ReflectivePort(enabled, record));
        } catch (Throwable incompatible) {
            rethrowFatal(incompatible);
            return new ClientAtmosphereMetrics(null);
        }
    }

    // Separate counters prevent intermittent volume rendering from starving light samples.
    public long beginVolume() { return port != null && (++volumeFrame & (INTERVAL-1)) == 0 ? begin() : 0; }
    public long beginLighting() { return port != null && (++lightFrame & (INTERVAL-1)) == 0 ? begin() : 0; }
    private long begin() {
        try { return port.enabled() ? System.nanoTime() : 0; }
        catch (RuntimeException | LinkageError unavailable) { port=null; return 0; }
    }

    public void finishVolume(long start, int cells, int slices, int vertices) {
        if (start == 0 || port == null) return;
        double elapsed = (System.nanoTime() - start) / 1_000_000.0;
        try {
            port.record(VOLUME_MS, elapsed);
            port.record(CELLS, cells);
            port.record(SLICES, slices);
            port.record(VERTICES, vertices);
        } catch (RuntimeException | LinkageError unavailable) { port=null; }
    }

    public void finishLighting(long start, int skyPending, int dirty) {
        if (start == 0 || port == null) return;
        double elapsed = (System.nanoTime() - start) / 1_000_000.0;
        try {
            port.record(LIGHT_MS, elapsed);
            port.record(SKY_PENDING, skyPending);
            port.record(DIRTY, dirty);
        } catch (RuntimeException | LinkageError unavailable) { port=null; }
    }

    private record ReflectivePort(MethodHandle enabledHandle, MethodHandle recordHandle) implements Port {
        public boolean enabled() {
            try { return (boolean) enabledHandle.invokeExact(); }
            catch (Throwable failure) { rethrowFatal(failure); throw new IllegalStateException("Optional metrics unavailable"); }
        }
        public void record(String name,double value) {
            try { recordHandle.invokeExact(name,value); }
            catch (Throwable failure) { rethrowFatal(failure); throw new IllegalStateException("Optional metrics unavailable"); }
        }
    }

    private static void rethrowFatal(Throwable failure) {
        if (failure instanceof VirtualMachineError fatal) throw fatal;
        if (failure instanceof ThreadDeath fatal) throw fatal;
    }
}
