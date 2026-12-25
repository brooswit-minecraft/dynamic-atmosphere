package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldLightField.Section;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.*;
import java.util.function.Predicate;

/**
 * Sections whose whole 3x3x3 neighbourhood is ready (discovered, no source left out). An emitter
 * can affect a neighbour section at distance <=14, so replacement is only permitted there. Layers
 * outside the build height do not count.
 *
 * <p>Each section keeps the number of ready neighbours. Only a section reported through
 * {@link #touch} whose readiness really flipped costs its 27 neighbours any work.
 */
final class SectionCoverage {
    private final Set<Section> touched=new HashSet<>(),ready=new HashSet<>(),covered=new HashSet<>();
    private final Object2IntOpenHashMap<Section> readyNeighbours=new Object2IntOpenHashMap<>();
    private long neighbourUpdates;

    /** The readiness of this section may have changed since the last update. */
    void touch(Section section) { touched.add(section); }

    /** Applies touched sections and returns those which entered or left {@link #covered}. */
    Set<Section> update(int bottom,int top,Predicate<Section> isReady) {
        if(touched.isEmpty()) return Set.of();
        Set<Section> flipped=new HashSet<>();
        for(Section section:touched) {
            boolean now=isReady.test(section);
            if(!(now?ready.add(section):ready.remove(section))) continue;
            for(int dy=-1;dy<=1;dy++) {
                int y=section.y()+dy;
                if(y<bottom||y>=top) continue;
                int needed=9*(3-(y==bottom?1:0)-(y==top-1?1:0));
                for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
                    Section near=section.offset(dx,dy,dz);
                    neighbourUpdates++;
                    int count=readyNeighbours.addTo(near,now?1:-1)+(now?1:-1);
                    if(count==0) readyNeighbours.removeInt(near);
                    // Leaving and re-entering within one update is no change.
                    if(count==needed?covered.add(near):covered.remove(near)) { if(!flipped.remove(near)) flipped.add(near); }
                }
            }
        }
        touched.clear();
        return flipped;
    }

    Set<Section> covered() { return covered; }
    long neighbourUpdates() { return neighbourUpdates; }
    void clear() { touched.clear();ready.clear();covered.clear();readyNeighbours.clear(); }
}
