package io.github.brooswitminecraft.dynamicatmosphere.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class VaporShadeColorTest {
    @Test void physicalFormationOddsAttenuateEachLitChannel() {
        assertEquals(0xc86432,VaporShadeColor.apply(0xc86432,0));
        assertEquals(0xc06030,VaporShadeColor.apply(0xc86432,.02));
        assertEquals(0x643219,VaporShadeColor.apply(0xc86432,.25));
        assertEquals(0x32190d,VaporShadeColor.apply(0xc86432,1));
    }
}
