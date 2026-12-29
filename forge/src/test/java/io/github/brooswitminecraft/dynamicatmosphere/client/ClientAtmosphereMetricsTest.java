package io.github.brooswitminecraft.dynamicatmosphere.client;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class ClientAtmosphereMetricsTest {
    public static final class Api {
        static final Map<String,String> schema = new LinkedHashMap<>();
        static final Map<String,Double> records = new LinkedHashMap<>();
        static boolean active, fail;
        static int enabledCalls;
        public static boolean registerHistogram(String name,String unit) { schema.put(name,unit); return true; }
        public static boolean enabled() { enabledCalls++; return active; }
        public static void record(String name,double value) {
            if (fail) throw new IllegalStateException("observer failure");
            records.put(name,value);
        }
        static void reset() { schema.clear(); records.clear(); active=false; fail=false; enabledCalls=0; }
    }
    @Test void samplesIndependentStreamsOnlyWhenObserverEnabled() {
        Api.reset();
        var bridge=ClientAtmosphereMetrics.bind(Api.class);
        assertEquals(7,Api.schema.size());
        assertEquals("ms",Api.schema.get(ClientAtmosphereMetrics.VOLUME_MS));
        assertEquals("{cell}",Api.schema.get(ClientAtmosphereMetrics.CELLS));
        for (int i=0;i<ClientAtmosphereMetrics.INTERVAL;i++) assertEquals(0,bridge.beginVolume());
        assertEquals(1,Api.enabledCalls);
        assertTrue(Api.records.isEmpty());
        Api.active=true;
        for(int i=1;i<ClientAtmosphereMetrics.INTERVAL;i++) assertEquals(0,bridge.beginVolume());
        long start=bridge.beginVolume();
        assertNotEquals(0,start);
        bridge.finishVolume(start,9,18,72);
        assertEquals(9.0,Api.records.get(ClientAtmosphereMetrics.CELLS));
        assertEquals(18.0,Api.records.get(ClientAtmosphereMetrics.SLICES));
        assertEquals(72.0,Api.records.get(ClientAtmosphereMetrics.VERTICES));
        assertTrue(Api.records.get(ClientAtmosphereMetrics.VOLUME_MS)>=0);
        for(int i=1;i<ClientAtmosphereMetrics.INTERVAL;i++) assertEquals(0,bridge.beginLighting());
        start=bridge.beginLighting();
        assertNotEquals(0,start);
        bridge.finishLighting(start,23,12);
        assertEquals(23.0,Api.records.get(ClientAtmosphereMetrics.SKY_PENDING));
        assertEquals(12.0,Api.records.get(ClientAtmosphereMetrics.DIRTY));
        assertTrue(Api.records.get(ClientAtmosphereMetrics.LIGHT_MS)>=0);
        assertEquals(3,Api.enabledCalls);
    }
    @Test void missingOrFailingObserverDoesNotAffectRendering() {
        var absent=ClientAtmosphereMetrics.bind(Object.class);
        for(int i=0;i<100;i++) assertEquals(0,absent.beginLighting());
        assertDoesNotThrow(()->absent.finishLighting(1,1,1));
        Api.reset(); Api.active=true;
        var bridge=ClientAtmosphereMetrics.bind(Api.class);
        for(int i=1;i<ClientAtmosphereMetrics.INTERVAL;i++) bridge.beginLighting();
        long start=bridge.beginLighting(); assertNotEquals(0,start);
        Api.fail=true;
        assertDoesNotThrow(()->bridge.finishLighting(start,1,1));
        for(int i=0;i<100;i++) assertEquals(0,bridge.beginVolume());
        assertEquals(1,Api.enabledCalls);
    }
}
