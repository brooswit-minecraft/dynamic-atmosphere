package io.github.brooswitminecraft.dynamicatmosphere.illumination;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.Shapes;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VisualLightMathTest {
    @Test void modesHaveDeterministicDistinctNonPeriodicRanges() {
        double subtleMin=1,realMin=1,subtleMax=0,realMax=0;
        for(int i=0;i<500;i++) {
            double time=i*.23,s=VisualLightMath.flicker(1,117,time),r=VisualLightMath.flicker(2,117,time);
            assertEquals(1,VisualLightMath.flicker(0,117,time));assertEquals(r,VisualLightMath.flicker(2,117,time));
            assertTrue(s>=.94&&s<=1);assertTrue(r>=.78&&r<=1);
            subtleMin=Math.min(subtleMin,s);subtleMax=Math.max(subtleMax,s);realMin=Math.min(realMin,r);realMax=Math.max(realMax,r);
        }
        assertTrue(realMax-realMin>2*(subtleMax-subtleMin));assertNotEquals(VisualLightMath.flicker(2,117,4),VisualLightMath.flicker(2,127,4));
        assertTrue(VisualLightMath.flame("minecraft:soul_torch"));assertTrue(VisualLightMath.flame("minecraft:campfire"));assertFalse(VisualLightMath.flame("minecraft:redstone_torch"));assertFalse(VisualLightMath.flame("minecraft:sea_lantern"));
    }
    @Test void interpolationUsesActualRgbAndStrength() {
        assertEquals(0xFF0000,VisualLightMath.mix(0xff0000,0x0000ff,0));assertEquals(0x800080,VisualLightMath.mix(0xff0000,0x0000ff,.5));assertEquals(0x0000ff,VisualLightMath.mix(0xff0000,0x0000ff,1));
        assertEquals(9,VisualLightMath.lerp(4,14,.5));assertEquals(0x804020,VisualLightMath.scale(0xff8040,.5));
    }
    @Test void nativeWorldDynamicTintCannotTintBrighterNativeLight() {
        assertEquals(0xaaaaaa,VisualLightMath.nativeBlend(0x886633,10));
        assertEquals(0xaa6655,VisualLightMath.nativeBlend(0xaa6633,5));
        assertEquals(0x555555,VisualLightMath.nativeBlend(0,5));
        assertEquals(0x886633,VisualLightMath.nativeBlend(0x886633,0));
    }
    @Test void detailedFaceAddsPartialCostWhileFullTransparentAndEmptyRemainNative() {
        var slab=Shapes.box(0,0,0,1,.5,1);int side=PartialLightFace.mask(slab,Direction.EAST);
        assertEquals(8,Integer.bitCount(side));assertEquals(2,PartialLightFace.extra(side,0));
        assertEquals(0,PartialLightFace.mask(slab,Direction.UP));assertEquals(0xffff,PartialLightFace.mask(slab,Direction.DOWN));assertEquals(0,PartialLightFace.extra(0xffff,0));
        int upper=PartialLightFace.mask(Shapes.box(0,.5,0,1,1,1),Direction.WEST);assertEquals(3,PartialLightFace.extra(side,upper));
        assertEquals(0,PartialLightFace.extra(0,0));
    }
}
