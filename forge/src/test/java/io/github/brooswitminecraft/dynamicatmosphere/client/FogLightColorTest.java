package io.github.brooswitminecraft.dynamicatmosphere.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FogLightColorTest {
    @Test void neutralAndAbsentLightPreserveMaterial() {
        for(boolean absorb:new boolean[]{true,false}) {
            assertEquals(0x3080a0,FogLightColor.apply(0x3080a0,0,absorb));
            assertEquals(0x3080a0,FogLightColor.apply(0x3080a0,0xadadad,absorb));
        }
    }
    @Test void differentMaterialAbsorptionAndScattering() {
        assertEquals(0x300000,FogLightColor.apply(0x3080a0,0xff0000,true));
        assertEquals(0xa00000,FogLightColor.apply(0x3080a0,0xff0000,false));
        assertEquals(0x304050,FogLightColor.apply(0x3080a0,0x800000,true));
    }
}
