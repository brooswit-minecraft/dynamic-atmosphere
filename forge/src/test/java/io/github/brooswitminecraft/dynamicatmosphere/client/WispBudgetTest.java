package io.github.brooswitminecraft.dynamicatmosphere.client;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class WispBudgetTest {
    @Test void absentMaterialNeverSpawnsAndHardBudgetCannotBeExceeded() {
        var rng = new Random(37);
        var absent = List.of(new WispBudget.Weighted<>("zero",0),new WispBudget.Weighted<>("bad",-100));
        assertTrue(WispBudget.select(absent,1,100,rng::nextDouble).isEmpty());
        var over = List.of(new WispBudget.Weighted<>("full",Integer.MAX_VALUE),new WispBudget.Weighted<>("zero",0));
        for (int i=0;i<100;i++) {
            var picked = WispBudget.select(over,100,6,rng::nextDouble);
            assertEquals(6,picked.size());
            assertTrue(picked.stream().allMatch("full"::equals));
        }
        assertTrue(WispBudget.select(over,1,0,rng::nextDouble).isEmpty());
    }

    @Test void countsFollowAbsoluteAmountEvenAtTraceDensity() {
        var rng = new Random(18);
        var demand = List.of(new WispBudget.Weighted<>("zero",0), new WispBudget.Weighted<>("trace",1),
            new WispBudget.Weighted<>("medium",32), new WispBudget.Weighted<>("full",512));
        var counts = new HashMap<String,Integer>();
        for (int i=0;i<100000;i++) for (String material: WispBudget.select(demand,.65,12,rng::nextDouble))
            counts.merge(material,1,Integer::sum);
        assertEquals(0,counts.getOrDefault("zero",0));
        assertTrue(counts.getOrDefault("trace",0)>80 && counts.get("trace")<180,counts.toString());
        assertTrue(counts.get("medium")>3700 && counts.get("medium")<4400,counts.toString());
        assertTrue(counts.get("full")>63500 && counts.get("full")<66500,counts.toString());
    }

    @Test void saturatedSharedBudgetPreservesRelativeMaterialAmount() {
        var rng = new Random(55);
        var demand = List.of(new WispBudget.Weighted<>("green",512),new WispBudget.Weighted<>("red",128));
        int green=0,red=0;
        for (int i=0;i<10000;i++) {
            var picked=WispBudget.select(demand,30,6,rng::nextDouble);
            assertEquals(6,picked.size());
            for(String s:picked)if(s.equals("green"))green++;else red++;
        }
        assertTrue(green/(double)red>3.8 && green/(double)red<4.2,green+" : "+red);
    }

    @Test void compressedCellsKeepActualMassRatioInsideSharedCap() {
        var rng = new Random(617);
        var full = io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGridLayout.FULL_CELL;
        var demand = List.of(new WispBudget.Weighted<>("compressed",full*10),
            new WispBudget.Weighted<>("full",full),new WispBudget.Weighted<>("zero",0));
        int compressed=0, normal=0;
        for (int i=0;i<10000;i++) {
            var picked=WispBudget.select(demand,30,6,rng::nextDouble);
            assertEquals(6,picked.size());
            for(String id:picked)if(id.equals("compressed"))compressed++;else if(id.equals("full"))normal++;else fail("zero selected");
        }
        assertTrue(compressed/(double)normal>9.5 && compressed/(double)normal<10.5,compressed+" : "+normal);
        assertEquals(6,WispBudget.select(demand,1,6,rng::nextDouble).size());
    }

    @Test void bundledPaletteParticipatesTogetherAndCustomPaletteRotatesWithinWorkCap() {
        // Every bundled material is eligible in one sample, not merely across alternating windows.
        var bundled=WispBudget.materialWindow(68,0);
        assertEquals(68,bundled.count());
        assertEquals(0,bundled.next());
        var demands=new java.util.ArrayList<WispBudget.Weighted<Integer>>();
        for(int i=0;i<bundled.count();i++) demands.add(new WispBudget.Weighted<>((bundled.first()+i)%68,512));
        var rng=new Random(917);
        var chosen=new java.util.HashSet<Integer>();
        for (int i=0;i<2000;i++) {
            var sample=WispBudget.select(demands,1,6,rng::nextDouble);
            assertEquals(6,sample.size());
            chosen.addAll(sample);
        }
        assertEquals(68,chosen.size());

        // Larger optional palettes cannot enlarge the 27-neighbor demand/allocation ceiling;
        // rotation still visits every material across consecutive samples.
        var custom=WispBudget.materialWindow(137,0);
        var next=WispBudget.materialWindow(137,custom.next());
        assertEquals(96,custom.count());
        assertEquals(96,next.count());
        assertTrue(custom.count()*27<=2592 && next.count()*27<=2592);
        chosen.clear();
        for(var window:List.of(custom,next)) {
            var once=new java.util.HashSet<Integer>();
            for(int i=0;i<window.count();i++) assertTrue(once.add((window.first()+i)%137));
            chosen.addAll(once);
        }
        assertEquals(137,chosen.size());
        assertEquals(0,WispBudget.materialWindow(0,9).count());
    }
}
