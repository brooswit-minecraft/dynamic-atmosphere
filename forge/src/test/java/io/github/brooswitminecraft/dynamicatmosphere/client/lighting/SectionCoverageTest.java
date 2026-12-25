package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldLightField.Section;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SectionCoverageTest {
    private static final int BOTTOM=-4,TOP=4;

    /** The definition: every neighbour inside the build height is ready. */
    private static Set<Section> rescan(Set<Section> ready) {
        Set<Section> covered=new HashSet<>();
        outer:for(Section s:ready) {
            for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++) {
                Section near=s.offset(dx,dy,dz);
                if(near.y()>=BOTTOM&&near.y()<TOP&&!ready.contains(near))continue outer;
            }
            covered.add(s);
        }
        return covered;
    }

    @Test void randomDiscoveryMatchesAFullRescan() {
        var random=new Random(0xC0);var coverage=new SectionCoverage();
        Set<Section> ready=new HashSet<>(),before=new HashSet<>();int largest=0;
        for(int step=0;step<3000;step++) {
            // Mostly discovery, with a few losses, so covered areas both grow and break up.
            for(int n=random.nextInt(6);n>=0;n--) {
                Section s=new Section(random.nextInt(7),BOTTOM+random.nextInt(TOP-BOTTOM),random.nextInt(7));
                if(random.nextInt(12)==0)ready.remove(s);else ready.add(s);
                coverage.touch(s);
            }
            if(random.nextInt(3)==0)coverage.touch(new Section(random.nextInt(7),0,random.nextInt(7)));
            Set<Section> flipped=coverage.update(BOTTOM,TOP,ready::contains),expected=rescan(ready);
            assertEquals(expected,coverage.covered(),"step "+step);
            Set<Section> difference=new HashSet<>(expected);
            for(Section s:before)if(!difference.remove(s))difference.add(s);
            assertEquals(difference,flipped,"step "+step);
            before=expected;largest=Math.max(largest,expected.size());
        }
        assertTrue(largest>50,"coverage was exercised: "+largest);
    }

    @Test void oneSectionCostsItsNeighbourhoodHoweverMuchIsDiscovered() {
        var coverage=new SectionCoverage();Set<Section> ready=new HashSet<>();
        for(int x=0;x<17;x++)for(int y=BOTTOM;y<TOP;y++)for(int z=0;z<17;z++) { Section s=new Section(x,y,z);ready.add(s);coverage.touch(s); }
        coverage.update(BOTTOM,TOP,ready::contains);
        assertEquals(15*15*(TOP-BOTTOM),coverage.covered().size());

        Section edited=new Section(8,0,8);long start=coverage.neighbourUpdates();
        ready.remove(edited);coverage.touch(edited);
        assertEquals(27,coverage.update(BOTTOM,TOP,ready::contains).size());
        ready.add(edited);coverage.touch(edited);
        assertEquals(27,coverage.update(BOTTOM,TOP,ready::contains).size());
        assertEquals(54,coverage.neighbourUpdates()-start); // a rescan looks at up to 27 for each of 2312 sections, twice

        // Rediscovered before the frame published it, or touched for nothing: no neighbour work at all.
        start=coverage.neighbourUpdates();coverage.touch(edited);
        assertEquals(Set.of(),coverage.update(BOTTOM,TOP,ready::contains));
        assertEquals(Set.of(),coverage.update(BOTTOM,TOP,s->{throw new AssertionError("nothing was touched");}));
        assertEquals(start,coverage.neighbourUpdates());
    }

    @Test void buildHeightEdgesNeedOnlyExistingLayers() {
        var coverage=new SectionCoverage();Set<Section> ready=new HashSet<>();
        for(int x=0;x<3;x++)for(int z=0;z<3;z++) { Section s=new Section(x,0,z);ready.add(s);coverage.touch(s); }
        assertEquals(Set.of(new Section(1,0,1)),coverage.update(0,1,ready::contains)); // a world one section high
        coverage.clear();ready.forEach(coverage::touch);
        assertEquals(Set.of(),coverage.update(0,2,ready::contains)); // the layer above is missing
        for(int x=0;x<3;x++)for(int z=0;z<3;z++) { Section s=new Section(x,1,z);ready.add(s);coverage.touch(s); }
        assertEquals(Set.of(new Section(1,0,1),new Section(1,1,1)),coverage.update(0,2,ready::contains));
    }
}
