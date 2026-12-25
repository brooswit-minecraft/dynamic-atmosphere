package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.*;

public final class OptionalAtmosphereMetricsTest {
    public static final class FakeApi {
        static final Map<String, String> schema = new LinkedHashMap<>();
        static final List<Double> values = new ArrayList<>();
        static boolean active, reject, throwOnRecord;
        static int enabledCalls;
        public static boolean registerHistogram(String name, String unit) {
            schema.put(name, "histogram:" + unit);
            return !reject;
        }
        public static boolean registerCounter(String name, String unit) {
            schema.put(name, "counter:" + unit);
            return !reject;
        }
        public static boolean enabled() {
            enabledCalls++;
            return active;
        }
        public static void record(String name, double value) {
            assertTrue(schema.containsKey(name));
            if (throwOnRecord) throw new IllegalStateException("test failure");
            values.add(value);
        }
        static void clear() {
            schema.clear(); values.clear(); active = reject = throwOnRecord = false; enabledCalls = 0;
        }
    }

    @Test void absentOrIncompatibleApiNeverSamples() {
        var absent = new OptionalAtmosphereMetrics(null);
        var incompatible = OptionalAtmosphereMetrics.bind(String.class);
        for (long tick = 1; tick <= 100; tick++) {
            assertFalse(absent.shouldSample(tick));
            assertFalse(incompatible.shouldSample(tick));
        }
    }

    @Test void bindsFixedSchemaOnceAndSamplesOnlyEnabledAcceptedCadence() {
        FakeApi.clear();
        var bridge = OptionalAtmosphereMetrics.bind(FakeApi.class);
        assertEquals(Map.of(
            OptionalAtmosphereMetrics.SOURCES, "histogram:{source}",
            OptionalAtmosphereMetrics.REMAINING, "histogram:1",
            OptionalAtmosphereMetrics.PENDING, "histogram:{chunk}",
            OptionalAtmosphereMetrics.MOVED, "counter:{unit}"
        ), FakeApi.schema);
        for (long tick = 1; tick < 20; tick++) assertFalse(bridge.shouldSample(tick));
        assertEquals(0, FakeApi.enabledCalls);
        assertFalse(bridge.shouldSample(20));
        assertFalse(bridge.shouldSample(20));
        assertEquals(1, FakeApi.enabledCalls);
        assertTrue(FakeApi.values.isEmpty());

        FakeApi.active = true;
        assertFalse(bridge.shouldSample(39));
        assertTrue(bridge.shouldSample(40));
        bridge.record(196, true, 3, 1200);
        assertFalse(bridge.shouldSample(40));
        assertTrue(bridge.shouldSample(60));
        bridge.record(180, false, 0, 1500);
        assertEquals(List.of(196.0, 1.0, 3.0, 0.0, 180.0, 0.0, 0.0, 300.0), FakeApi.values);
        assertEquals(3, FakeApi.enabledCalls);
        assertEquals(4, FakeApi.schema.size());
    }

    @Test void rebasesWhenDisabledOrCounterResetAndAcrossWorlds() {
        FakeApi.clear();
        var bridge = OptionalAtmosphereMetrics.bind(FakeApi.class);
        FakeApi.active = true;
        assertTrue(bridge.shouldSample(20)); bridge.record(1, false, 0, 100);
        FakeApi.active = false;
        assertFalse(bridge.shouldSample(40));
        FakeApi.active = true;
        assertTrue(bridge.shouldSample(60)); bridge.record(1, false, 0, 500);
        assertTrue(bridge.shouldSample(80)); bridge.record(1, false, 0, 540);
        assertTrue(bridge.shouldSample(100)); bridge.record(1, false, 0, 4);
        bridge.reset();
        assertTrue(bridge.shouldSample(20)); bridge.record(1, false, 0, 20);
        assertEquals(List.of(0.0, 0.0, 40.0, 0.0, 0.0),
            java.util.stream.IntStream.range(0, 5).mapToObj(i -> FakeApi.values.get(i * 4 + 3)).toList());
    }

    @Test void rejectedSchemaOrBrokenOptionalRecorderFailsOpenOnce() {
        FakeApi.clear();
        FakeApi.reject = true;
        assertFalse(OptionalAtmosphereMetrics.bind(FakeApi.class).shouldSample(20));
        FakeApi.clear();
        var bridge = OptionalAtmosphereMetrics.bind(FakeApi.class);
        FakeApi.active = true; FakeApi.throwOnRecord = true;
        assertTrue(bridge.shouldSample(20));
        assertDoesNotThrow(() -> bridge.record(196, true, 0, 500));
        assertFalse(bridge.shouldSample(40));
        assertEquals(1, FakeApi.enabledCalls);
    }
}
