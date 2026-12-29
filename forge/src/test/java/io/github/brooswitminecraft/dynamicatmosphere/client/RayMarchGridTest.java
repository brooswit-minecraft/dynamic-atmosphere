package io.github.brooswitminecraft.dynamicatmosphere.client;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class RayMarchGridTest {
 @Test void worldAlignedGridConservesOverlapAndMixesMaterial(){
  var g=new RayMarchGrid(32,60,0,0,0);assertEquals(4,g.spacing);
  double x=g.originX+4,y=g.originY+4,z=g.originZ+4;
  g.add(x,y,z,4,1000,1,4,0xFF0000,1);assertEquals(.15,g.extinction(1,1,1),.00001);
  g.add(x,y,z,4,1000,1,4,0x0000FF,1);assertEquals(.30,g.extinction(1,1,1),.00001);int abgr=g.pixel(1,1,1);assertEquals(127.5,abgr&255,.51);assertEquals(127.5,(abgr>>16)&255,.51);assertEquals(0,(abgr>>8)&255);
  g.clear();g.add(x,y,z,2,1000,1,4,0xFFFFFF,1);assertEquals(.15/8,g.extinction(1,1,1),.00001);
  assertEquals(0,g.extinction(0,1,1));assertTrue(g.samePlacement(32,60,1,1,1));assertFalse(g.samePlacement(32,60,4,0,0));
 }
 @Test void atlasPositionsDoNotOverlap(){var g=new RayMarchGrid(96,128,0,0,0);java.util.Set<Integer> ids=new java.util.HashSet<>();for(int z=0;z<g.n;z++)assertTrue(ids.add(g.atlasY(0,z)*g.atlasWidth+g.atlasX(0,z)));assertTrue(g.atlasWidth<4096);assertTrue(g.atlasHeight<4096);}
}
