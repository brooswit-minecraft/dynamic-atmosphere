package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import net.minecraft.core.BlockPos;
import io.github.brooswitminecraft.dynamicatmosphere.WorldIlluminationConfig.Mode;
import io.github.brooswitminecraft.dynamicatmosphere.WorldIlluminationConfig.Settings;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Field;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldLightField.*;

class WorldIlluminationLifecycleTest {
    private static Field field(String name)throws ReflectiveOperationException {
        Field f=WorldIlluminationClient.class.getDeclaredField(name);f.setAccessible(true);return f;
    }
    @Test void dormantDiscoveryResetDiscardsAllFieldsAndCoverage()throws Exception {
        Section s=new Section(0,0,0);Source source=new Source(BlockPos.ZERO,14,0xFFAA55);
        Map<String,Object> entries=Map.of("discovered",List.of(source),"field",new int[4096],"animated",new int[4096],"skyField",new byte[4096]);
        var reset=WorldIlluminationClient.class.getDeclaredMethod("resetDiscovery");reset.setAccessible(true);
        try {
            for(var e:entries.entrySet())((Map<Object,Object>)field(e.getKey()).get(null)).put(s,e.getValue());
            ((Map<Object,Object>)field("active").get(null)).put(source,Map.of(s,new byte[4096]));
            field("wanted").set(null,Set.of(s));field("desired").set(null,Set.of(source));field("center").set(null,s);field("scanCursor").setInt(null,5);
            reset.invoke(null);
            for(String name:entries.keySet())assertTrue(((Map<?,?>)field(name).get(null)).isEmpty(),name);
            assertTrue(((Map<?,?>)field("active").get(null)).isEmpty());assertEquals(Set.of(),field("wanted").get(null));assertEquals(Set.of(),field("desired").get(null));assertNull(field("center").get(null));assertEquals(0,field("scanCursor").getInt(null));
            var sample=WorldIlluminationClient.sample(BlockPos.ZERO);assertFalse(sample.complete());assertEquals(0,sample.blockRgb());assertEquals(0,sample.skyRgb());
        }finally{reset.invoke(null);}
    }
    @Test void workChangeKeepsDiscoveryAndDirtyQueueButRadiusChangeResets()throws Exception {
        Settings initial=new Settings(Mode.ENHANCED,true,true,true,8,256,16,0xFFF1DA,0xA9C4E8,Map.of());
        Settings lower=new Settings(Mode.ENHANCED,true,true,true,8,256,4,0xFFF1DA,0xA9C4E8,Map.of());
        Settings radius=new Settings(Mode.ENHANCED,true,true,true,4,256,4,0xFFF1DA,0xA9C4E8,Map.of());
        Section s=new Section(0,0,0);
        Source source=new Source(BlockPos.ZERO,14,0xFFAA55);
        var reset=WorldIlluminationClient.class.getDeclaredMethod("clear");reset.setAccessible(true);
        try {
            WorldIlluminationClient.applySettings(initial,true);
            var discovered=(Map<Object,Object>)field("discovered").get(null);
            var active=(Map<Object,Object>)field("active").get(null);
            var sky=(Map<Object,Object>)field("skyField").get(null);
            var dirty=(Set<Object>)field("dirty").get(null);
            var wanted=Set.of(s);
            discovered.put(s,List.of(source));active.put(source,Map.of(s,new byte[4096]));
            sky.put(s,new byte[4096]);dirty.add(s);
            field("wanted").set(null,wanted);field("center").set(null,s);field("scanCursor").setInt(null,5);
            WorldIlluminationClient.applySettings(lower,true);
            assertEquals(lower,field("settings").get(null));
            assertSame(wanted,field("wanted").get(null));assertEquals(s,field("center").get(null));
            assertEquals(5,field("scanCursor").getInt(null));
            assertTrue(discovered.containsKey(s));assertTrue(active.containsKey(source));assertTrue(sky.containsKey(s));assertTrue(dirty.contains(s));
            WorldIlluminationClient.applySettings(radius,true);
            assertTrue(discovered.isEmpty());assertTrue(active.isEmpty());assertTrue(sky.isEmpty());
            assertTrue(dirty.contains(s));assertNull(field("center").get(null));assertEquals(0,field("scanCursor").getInt(null));
        } finally {reset.invoke(null);}
    }
    @Test void pendingWorkGuardCoversUnfinishedDiscoveryAndQueues()throws Exception {
        var reset=WorldIlluminationClient.class.getDeclaredMethod("clear");reset.setAccessible(true);
        Section s=new Section(0,0,0);Source source=new Source(BlockPos.ZERO,14,0xFFAA55);
        try {
            reset.invoke(null);
            assertEquals(-1,WorldIlluminationClient.optimizerLightingWorkPendingV1());
            assertFalse(WorldIlluminationClient.hasPendingLightingWork());
            field("tracking").setBoolean(null,true);field("selectionDirty").setBoolean(null,false);
            field("order").set(null,List.of(s));assertTrue(WorldIlluminationClient.hasPendingLightingWork());
            field("scanCursor").setInt(null,1);assertFalse(WorldIlluminationClient.hasPendingLightingWork());
            field("desired").set(null,Set.of(source));assertTrue(WorldIlluminationClient.hasPendingLightingWork());
            ((Map<Object,Object>)field("active").get(null)).put(source,Map.of());
            assertFalse(WorldIlluminationClient.hasPendingLightingWork());
            for(String queue:List.of("skyPending","dirty","changed")) {
                var q=(Set<Object>)field(queue).get(null);q.add(s);
                assertTrue(WorldIlluminationClient.hasPendingLightingWork(),queue);q.clear();
            }
            assertFalse(WorldIlluminationClient.hasPendingLightingWork());
            field("tracking").setBoolean(null,false);
            ((Set<Object>)field("dirty").get(null)).add(s);
            assertTrue(WorldIlluminationClient.hasPendingLightingWork());
        } finally {reset.invoke(null);}
    }
    @Test void equalBrightnessDifferentBlockRequiresCustomRgbInvalidation() {
        assertTrue(WorldIlluminationClient.emitterIdentityChanged(15,15,false));
        assertFalse(WorldIlluminationClient.emitterIdentityChanged(15,15,true));
        assertTrue(WorldIlluminationClient.emitterIdentityChanged(15,0,false));
        assertFalse(WorldIlluminationClient.emitterIdentityChanged(0,0,false));
    }
}
