package io.github.brooswitminecraft.dynamicatmosphere.client;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WispMotionTest {
    @Test void wavyMotionKeepsPositiveProjectionInAllWindDirections() {
        for (Vec3 flow : new Vec3[]{new Vec3(1,0,0),new Vec3(-1,0,0),new Vec3(0,1,0),
            new Vec3(0,-1,0),new Vec3(.2,0,.2),new Vec3(.0001,0,0)}) {
            for(int age=0;age<40;age++) {
                Vec3 v=WispMotion.velocity(flow,.5,age);
                assertTrue(v.dot(flow)>0,v+" for "+flow);
                assertTrue(v.length()<=.071);
            }
        }
    }

    @Test void stillAirOscillatesLocallyAndOpacityHasSoftEnds() {
        Vec3 sum=Vec3.ZERO;
        for(int age=0;age<1000;age++) sum=sum.add(WispMotion.velocity(Vec3.ZERO,.83,age));
        assertTrue(sum.length()<.15,sum.toString());
        assertEquals(0,WispMotion.opacity(.2f,0,24));
        assertEquals(.2f,WispMotion.opacity(.2f,10,24));
        assertTrue(WispMotion.opacity(.2f,23,24)<.03f);
        assertEquals(0,WispMotion.opacity(.2f,24,24));
    }
}
