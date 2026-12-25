package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldLightField.*;

class WorldLightFieldTest {
    private static int at(Map<Section,byte[]> field, BlockPos p) {
        byte[] s=field.get(Section.at(p)); return s==null?0:s[index(p)];
    }
    @Test void nearestSectionsAreOrderedAndBoundedAcrossNegativeCoordinates() {
        Section center=new Section(-3,4,-8); List<Section> ordered=nearest(center,3,0,8);
        assertEquals(center,ordered.getFirst()); long before=-1;
        for(Section s:ordered) { long d=s.distance(center);assertTrue(d>=before&&d<=9);before=d; }
        assertEquals(ordered.size(),new HashSet<>(ordered).size());
        assertEquals(new Section(-1,-1,-2),Section.at(new BlockPos(-1,-1,-17)));
    }
    @Test void realEmitterAttenuatesAndCrossesVerticalHorizontalSections() {
        BlockPos p=new BlockPos(15,15,15); var source=new Source(p,15,0xFF8030);
        var field=propagate(source,ignored->0);
        assertEquals(15,at(field,p));assertEquals(14,at(field,p.offset(1,0,0)));
        assertEquals(12,at(field,p.offset(1,1,1)));assertEquals(1,at(field,p.offset(14,0,0)));
        assertEquals(0,at(field,p.offset(15,0,0)));assertEquals(0,at(field,p.offset(0,0,15)));
        int cells=field.values().stream().mapToInt(a->{int n=0;for(byte b:a)if(b>0)n++;return n;}).sum();
        assertEquals(4089,cells); // exact radius-14 3D Manhattan ball
    }
    @Test void opaquePlaneBlocksContributionAndTranslucencyAttenuates() {
        Source source=new Source(new BlockPos(0,0,0),15,0xFFFFFF);
        var field=propagate(source,p->p.getX()==1?15:0);
        assertEquals(0,at(field,new BlockPos(1,0,0)));assertEquals(0,at(field,new BlockPos(2,0,0)));
        var translucent=propagate(source,p->p.getX()==1?4:0);
        assertEquals(11,at(translucent,new BlockPos(1,0,0)));assertEquals(10,at(translucent,new BlockPos(2,0,0)));
        var face=propagate(source,(from,to,dir)->from.getX()==0&&to.getX()==1?16:0);
        assertEquals(0,at(face,new BlockPos(2,0,0)));
    }
    @Test void rgbIndependentChannelsAndEnhancedHue() {
        assertEquals(0xFF00FF,max(0xFF0000,0x0000FF));
        assertEquals(0x880000,scale(0xFF0000,8));
        int[] colors=new int[4096];byte[] lights=new byte[4096]; lights[5]=15;
        add(colors,lights,0xFF0000);lights[5]=8;add(colors,lights,0x0000FF);
        assertEquals(0xFF0088,colors[5]);assertEquals(0,colors[6]);
        assertEquals(1,hue(0xFF0088,16));assertEquals(.4f,hue(0xFF0088,8));assertTrue(hue(0xFF0088,0)>.4f);
    }
    @Test void ownSkyDirectAndCaveGeometryNotVanillaPackedValues() {
        Section s=new Section(0,0,0);
        byte[] above=sky(s,(x,z)->0,(a,b,d)->0);
        for(byte val:above)assertEquals(15,val);
        byte[] sealed=sky(s,(x,z)->100,(a,b,d)->15);
        for(byte val:sealed)assertEquals(0,val);
        // One shaft in roof y=8; under the roof, light is indirect and attenuated from shaft.
        byte[] shaft=sky(s,(x,z)->x==7&&z==7?0:9,(a,b,d)->b.getY()==8&&!(b.getX()==7&&b.getZ()==7)?15:0);
        assertEquals(15,shaft[index(7,7,7)]);assertEquals(14,shaft[index(8,7,7)]);assertEquals(13,shaft[index(9,7,7)]);
        assertEquals(0,shaft[index(8,8,7)]);
        assertEquals(15,shaft[index(0,9,0)]);
    }
    @Test void moonAndSunUseDifferentRgbAndStrength() {
        int noon=skyColor(15,15,0xFFF1DA,0xA9C4E8), night=skyColor(15,0,0xFFF1DA,0xA9C4E8);
        assertEquals(0xFFF1DA,noon);assertTrue(intensity(night)<intensity(noon));assertTrue((night&255)>(night>>16&255));
        assertEquals(0,skyColor(0,15,0xFFF1DA,0xA9C4E8));
    }
}
