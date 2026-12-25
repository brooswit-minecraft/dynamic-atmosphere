package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import net.minecraft.core.BlockPos;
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
    @Test void equalBrightnessDifferentBlockRequiresCustomRgbInvalidation() {
        assertTrue(WorldIlluminationClient.emitterIdentityChanged(15,15,false));
        assertFalse(WorldIlluminationClient.emitterIdentityChanged(15,15,true));
        assertTrue(WorldIlluminationClient.emitterIdentityChanged(15,0,false));
        assertFalse(WorldIlluminationClient.emitterIdentityChanged(0,0,false));
    }
}
