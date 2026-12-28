package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid.CellKey;

/** Server-owned, sparse signed energy in free 4^3 cells. No gas amount is stored here. */
final class ThermalField<D> {
    static final double REFERENCE = .5;
    static final int ENERGY_SCALE = 4096;
    static final int FACTS_PERIOD = 100;
    static final int[][] FACES = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};

    /** Volume is the number of free blocks, negative means unloaded/unknown. */
    interface Environment<D> {
        int volume(CellKey<D> key);
        Facts facts(CellKey<D> key, int volume);
        double outdoor(CellKey<D> key, double baseline);
        void capacityChanged(CellKey<D> key);
    }
    record Facts(double baseline, double exposed, int lava, int ice) {
        Facts {
            if (!Double.isFinite(baseline) || exposed < 0 || exposed > 1 || lava < 0 || ice < 0)
                throw new IllegalArgumentException("invalid thermal terrain facts");
        }
    }
    private record Chunk<D>(D dimension, int x, int z) {}
    private record Edge<D>(CellKey<D> first, CellKey<D> second) {}
    private static final class Entry {
        long energy, refresh, lastReservoirTick;
        int volume;
        Facts facts;
        boolean seed;
        Entry(int volume, Facts facts, long tick, boolean seed) {
            this.volume = volume; this.facts = facts; this.refresh = tick + FACTS_PERIOD; this.seed = seed;
            lastReservoirTick = tick;
            energy = energy(facts.baseline(), volume);
        }
        double temperature() { return REFERENCE + (double) energy / (volume * ENERGY_SCALE); }
        int capacity() { return ThermalCapacity.DEFAULT.apply(volume * AtmosphereGridLayout.UNITS_PER_BLOCK, temperature()); }
    }
    private final Map<CellKey<D>, Entry> cells = new HashMap<>();
    private final LinkedHashSet<CellKey<D>> due = new LinkedHashSet<>();
    // Local heat/cold reservoirs should not wait behind every sky/cloud cell on a large server.
    // Reserve half the bounded budget for them, and leave the other half for general FIFO work.
    private final LinkedHashSet<CellKey<D>> sourceDue = new LinkedHashSet<>();
    private final Map<Chunk<D>, Set<CellKey<D>>> byChunk = new HashMap<>();

    static long energy(double temperature, int volume) {
        return Math.round((temperature - REFERENCE) * volume * ENERGY_SCALE);
    }
    static double outdoorTarget(double baseline, long time, double moon) {
        double sun = Math.cos(Math.floorMod(time - 6000, 24000L) * 2 * Math.PI / 24000);
        return baseline + .5 * sun - .25 * Math.max(0, -sun) * Math.clamp(moon, 0, 1);
    }
    static double altitudeBaseline(double biome, int y) {
        return biome - Math.max(0, y - 80) * .05 / 40;
    }

    private Chunk<D> chunk(CellKey<D> k) {
        return new Chunk<>(k.dimension(), AtmosphereGridLayout.chunkCoordinate(k.x()), AtmosphereGridLayout.chunkCoordinate(k.z()));
    }
    private void remove(CellKey<D> k) {
        if (cells.remove(k) == null) return;
        due.remove(k);
        sourceDue.remove(k);
        var keys = byChunk.get(chunk(k));
        if (keys != null) {
            keys.remove(k);
            if (keys.isEmpty()) byChunk.remove(chunk(k));
        }
    }
    void removeChunk(D dimension, int x, int z) {
        var keys = byChunk.remove(new Chunk<>(dimension,x,z));
        if (keys != null) for (var key : keys) { cells.remove(key); due.remove(key); sourceDue.remove(key); }
    }
    void clear() { cells.clear(); due.clear(); sourceDue.clear(); byChunk.clear(); }
    /** A local source edit must be rescanned promptly even when free volume is unchanged. */
    void invalidateSource(CellKey<D> key) {
        Entry e=cells.get(key);
        if (e!=null) { e.refresh=0; sourceDue.add(key); }
    }

    private void schedule(CellKey<D> key, Entry entry) {
        due.add(key);
        if (entry.facts.lava()>0 || entry.facts.ice()>0) sourceDue.add(key);
        else sourceDue.remove(key);
    }

    private Entry entry(CellKey<D> key, int volume, long tick, Environment<D> env, boolean seed) {
        if (volume <= 0) { remove(key); return null; }
        if (volume > 64) throw new IllegalArgumentException("invalid free volume");
        Entry existing = cells.get(key);
        if (existing == null) {
            Facts facts = env.facts(key,volume);
            if (facts == null) return null;
            existing = new Entry(volume,facts,tick,seed);
            cells.put(key,existing);
            schedule(key,existing);
            byChunk.computeIfAbsent(chunk(key), ignored -> new HashSet<>()).add(key);
        } else {
            existing.seed |= seed;
            if (existing.volume != volume) {
                // Geometry changes displace/add ambient free volume, not gas. Preserve temperature.
                double t = existing.temperature();
                existing.volume = volume;
                existing.energy = energy(t,volume);
                existing.refresh = tick;
                env.capacityChanged(key);
            }
            if (tick >= existing.refresh) {
                Facts facts = env.facts(key,volume);
                if (facts == null) { remove(key); return null; }
                existing.facts = facts;
                existing.refresh = tick + FACTS_PERIOD;
                if (due.contains(key)) schedule(key,existing);
            }
        }
        return existing;
    }
    double temperature(CellKey<D> key, int volume, long tick, Environment<D> env) {
        Entry e = entry(key,volume,tick,env,true);
        return e == null ? Double.NaN : e.temperature();
    }
    private static <D> int compare(CellKey<D> a, CellKey<D> b) {
        int c = Integer.compare(a.x(), b.x());
        if (c == 0) c = Integer.compare(a.y(), b.y());
        return c == 0 ? Integer.compare(a.z(), b.z()) : c;
    }
    /** One bounded FIFO pass. Pair transfers are double-entry, based on pre-exchange temperatures. */
    int advance(long tick, int budget, Environment<D> env) {
        int count = Math.min(budget,due.size());
        var selected = new ArrayList<CellKey<D>>(count);
        int direct = Math.min(sourceDue.size(), count/2);
        for (int i=0;i<direct;i++) {
            var key=sourceDue.iterator().next();
            sourceDue.remove(key);
            due.remove(key);
            selected.add(key);
        }
        while (selected.size()<count) {
            var key=due.iterator().next();
            due.remove(key);
            sourceDue.remove(key);
            selected.add(key);
        }
        Map<CellKey<D>,Long> delta = new LinkedHashMap<>();
        Set<Edge<D>> edges = new HashSet<>();
        // Validate all selected cells before considering pairs (a newly solid cell never participates).
        for (var key : selected) {
            Entry e = entry(key,env.volume(key),tick,env,false);
            if (e != null) schedule(key,e);
        }
        for (var key : selected) {
            Entry a = cells.get(key);
            if (a == null) continue;
            double t = a.temperature();
            Facts f = a.facts;
            // Heat reservoirs: explicit, separate from conservative pair transfers.
            double sky=.05*f.exposed(), hot=.04*Math.min(1.,f.lava()/8.), cold=.04*Math.min(1.,f.ice()/8.);
            double rate=sky+hot+cold;
            // Bounded real-time relaxation avoids artificially slow reservoirs when FIFO is backed up.
            long elapsed=Math.clamp(tick-a.lastReservoirTick,1,20);
            a.lastReservoirTick=tick;
            if (rate>0) {
                double target=(sky*env.outdoor(key,f.baseline())+hot*4+cold*(-2))/rate;
                double drive=(target-t)*(1-Math.pow(1-rate,elapsed));
                delta.merge(key,Math.round(drive*a.volume*ENERGY_SCALE),Long::sum);
            }
            boolean expand = a.seed || Math.abs(t-f.baseline()) > .015 || f.lava()>0 || f.ice()>0;
            for (int[] offset : FACES) {
                var other = new CellKey<>(key.dimension(),key.x()+offset[0],key.y()+offset[1],key.z()+offset[2]);
                if (!expand && !cells.containsKey(other)) continue;
                Entry b = entry(other,env.volume(other),tick,env,false);
                if (b == null) continue;
                var edge = compare(key,other)<0 ? new Edge<>(key,other) : new Edge<>(other,key);
                if (!edges.add(edge)) continue;
                // Equilibrium transfer is C1*C2/(C1+C2)*dT; <=1/12 per face prevents overshoot for degree six.
                long flow = Math.round((t-b.temperature()) * a.volume*b.volume/(a.volume+b.volume)
                    * ENERGY_SCALE/12);
                delta.merge(key,-flow,Long::sum);
                delta.merge(other,flow,Long::sum);
            }
        }
        for (var change : delta.entrySet()) {
            Entry e = cells.get(change.getKey());
            if (e == null) continue;
            int old = e.capacity();
            e.energy += change.getValue();
            if (old != e.capacity()) env.capacityChanged(change.getKey());
        }
        return count;
    }
    int size() { return cells.size(); }
    long totalEnergy() { return cells.values().stream().mapToLong(e -> e.energy).sum(); }
}
