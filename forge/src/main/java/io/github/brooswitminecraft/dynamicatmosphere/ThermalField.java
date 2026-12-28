package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid.CellKey;

/** Server-owned sparse signed energy; expensive facts and neighbor probes are scheduler-only. */
final class ThermalField<D> {
    static final double REFERENCE = .5;
    static final int ENERGY_SCALE = 4096;
    static final int FACTS_PERIOD = 100;
    static final int MAX_FACT_SCANS = 32, MAX_VOLUME_PROBES = 256;
    static final int MAX_ACTIVE = 8192, MAX_PENDING = 8192, MAX_AMBIENT = 8192;
    static final int MAX_SOURCE_PENDING=2048, MAX_DIRECT_PENDING=1024,
        MAX_ORDINARY_PENDING=MAX_PENDING-MAX_SOURCE_PENDING-MAX_DIRECT_PENDING;
    static final int IDLE_TICKS = 200;
    static final int[][] FACES = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};

    interface Environment<D> {
        int volume(CellKey<D> key);
        Facts facts(CellKey<D> key, int volume);
        double outdoor(CellKey<D> key, double baseline);
        void capacityChanged(CellKey<D> key);
        default boolean materialPresent(CellKey<D> key){return false;}
    }
    record Facts(double baseline, double exposed, int lava, int ice) {
        Facts {
            if (!Double.isFinite(baseline) || !Double.isFinite(exposed) || exposed < 0 || exposed > 1 || lava < 0 || ice < 0)
                throw new IllegalArgumentException("invalid thermal terrain facts");
        }
    }
    private record Chunk<D>(D dimension, int x, int z) {}
    private record Edge<D>(CellKey<D> first, CellKey<D> second) {}
    private static final class Entry {
        long energy, refresh, lastReservoirTick, lastTouch;
        int volume;
        boolean material, geometryKnown=true;
        Facts facts;
        Entry(int volume, Facts facts, long tick) {
            this.volume=volume; this.facts=facts; refresh=tick+FACTS_PERIOD;
            lastReservoirTick=lastTouch=tick;
            energy=energy(facts.baseline(),volume);
        }
        double temperature() { return REFERENCE + (double) energy/(volume*ENERGY_SCALE); }
        int capacity() { return ThermalCapacity.DEFAULT.apply(volume*AtmosphereGridLayout.UNITS_PER_BLOCK,temperature()); }
        boolean source() { return facts.lava()>0 || facts.ice()>0; }
        boolean gradient() { return Math.abs(temperature()-facts.baseline())>.015; }
        boolean ambient() { return geometryKnown && !source() && !material && energy==energy(facts.baseline(),volume); }
    }
    /** Signed nonbaseline energy remains here even if its entry is parked outside the active queue. */
    private final Map<CellKey<D>,Entry> cells=new HashMap<>();
    private final LinkedHashSet<CellKey<D>> due=new LinkedHashSet<>(), sourceDue=new LinkedHashSet<>(),
        gradientDue=new LinkedHashSet<>(), ambient=new LinkedHashSet<>(),
        ordinaryDue=new LinkedHashSet<>(), nonSourceDue=new LinkedHashSet<>();
    private final LinkedHashSet<CellKey<D>> pending=new LinkedHashSet<>(), urgent=new LinkedHashSet<>(), sourcePending=new LinkedHashSet<>(), directPending=new LinkedHashSet<>();
    private final Map<Chunk<D>,Set<CellKey<D>>> byChunk=new HashMap<>();
    private long budgetTick=Long.MIN_VALUE;
    // Signed energy exchange with the structural reservoir: displaced or added free volume.
    // This is separate from pair conduction and outdoor/lava/ice reservoirs.
    private long structuralExchange;
    private int factScans, volumeProbes;

    static long energy(double temperature,int volume) {
        return Math.round((temperature-REFERENCE)*volume*ENERGY_SCALE);
    }
    static double outdoorTarget(double baseline,long time,double moon) {
        double sun=Math.cos(Math.floorMod(time-6000,24000L)*2*Math.PI/24000);
        return baseline+.5*sun-.25*Math.max(0,-sun)*Math.clamp(moon,0,1);
    }
    static double altitudeBaseline(double biome,int y) { return biome-Math.max(0,y-80)*.05/40; }
    private Chunk<D> chunk(CellKey<D> k) {
        return new Chunk<>(k.dimension(),AtmosphereGridLayout.chunkCoordinate(k.x()),AtmosphereGridLayout.chunkCoordinate(k.z()));
    }
    private void park(CellKey<D> key) { due.remove(key); sourceDue.remove(key); gradientDue.remove(key); ordinaryDue.remove(key); nonSourceDue.remove(key); }
    private void remove(CellKey<D> key) {
        pending.remove(key); urgent.remove(key); sourcePending.remove(key); directPending.remove(key); park(key); ambient.remove(key);
        if(cells.remove(key)==null)return;
        var keys=byChunk.get(chunk(key));
        if(keys!=null){keys.remove(key);if(keys.isEmpty())byChunk.remove(chunk(key));}
    }
    private void clearSolid(CellKey<D> key) {
        Entry e=cells.get(key);
        if(e!=null)structuralExchange-=e.energy;
        remove(key);
    }
    private void parkUnknown(CellKey<D> key) {
        pending.remove(key);urgent.remove(key);sourcePending.remove(key);directPending.remove(key);
        park(key);ambient.remove(key);
        Entry e=cells.get(key);
        if(e!=null){e.geometryKnown=false;e.refresh=0;}
        // Do not erase retained signed energy on a transient unknown geometry/availability result.
    }
    /** Public local-temperature requests never perform structural terrain probes synchronously. */
    void deferProbe(CellKey<D> key,boolean loaded) {
        if(!loaded){parkUnknown(key);return;}
        // Keep an already-queued request in place; repeated consumer reads must not starve it.
        park(key);ambient.remove(key);
        Entry e=cells.get(key);
        if(e!=null){e.geometryKnown=false;e.refresh=0;}
        if(e!=null&&e.source())requestSource(key);else requestDirect(key);
    }
    void removeChunk(D dimension,int x,int z) {
        var keys=byChunk.remove(new Chunk<>(dimension,x,z));
        if(keys!=null)for(var key:keys){cells.remove(key);park(key);ambient.remove(key);pending.remove(key);urgent.remove(key);sourcePending.remove(key);directPending.remove(key);}
        // Pending-only requests contain no thermal state: their loaded-only probe will discard stale coordinates.
    }
    void clear() {
        cells.clear();due.clear();sourceDue.clear();gradientDue.clear();ordinaryDue.clear();nonSourceDue.clear();ambient.clear();pending.clear();urgent.clear();sourcePending.clear();directPending.clear();
        byChunk.clear();budgetTick=Long.MIN_VALUE;factScans=volumeProbes=0;structuralExchange=0;
    }
    private void request(CellKey<D> key,boolean priority) {
        if(urgent.contains(key)||sourcePending.contains(key)||directPending.contains(key))return;
        if(priority) {
            pending.remove(key);
            if(pending.size()+urgent.size()>=MAX_ORDINARY_PENDING) {
                if(pending.isEmpty())return;
                pending.remove(pending.iterator().next());
            }
            urgent.add(key);
        } else if(pending.size()+urgent.size()<MAX_ORDINARY_PENDING)pending.add(key);
    }
    private void requestSource(CellKey<D> key) {
        if(sourcePending.contains(key)||sourcePending.size()>=MAX_SOURCE_PENDING)return;
        pending.remove(key);urgent.remove(key);directPending.remove(key);
        sourcePending.add(key);
    }
    /** Explicit local consumers cannot starve behind bulk capacity probes or material replay. */
    private void requestDirect(CellKey<D> key) {
        if(sourcePending.contains(key)||directPending.contains(key)||directPending.size()>=MAX_DIRECT_PENDING)return;
        pending.remove(key);urgent.remove(key);
        directPending.add(key);
    }
    void materialChanged(CellKey<D> key,boolean present,long tick) {
        Entry e=cells.get(key);
        if(e==null){if(present)request(key,true);return;}
        e.material=present;
        if(present)e.lastTouch=tick;
        touchAmbient(key,e,present);
        if(cells.containsKey(key))activate(key,e,tick);
    }
    /** A real source change schedules the own/face cells, never scans or loads from the mutation hook. */
    void invalidateSource(CellKey<D> key) {
        Entry e=cells.get(key);
        if(e!=null)e.refresh=0;
        requestSource(key);
    }
    private void touchAmbient(CellKey<D> key,Entry e,boolean touched) {
        if(!e.ambient()){ambient.remove(key);return;}
        if(touched)ambient.remove(key);
        ambient.add(key);
        // Only exact-baseline entries are discarded, never signed nonbaseline energy.
        while(ambient.size()>MAX_AMBIENT)remove(ambient.iterator().next());
    }
    private void activate(CellKey<D> key,Entry e,long tick) {
        if(!e.geometryKnown){park(key);return;}
        boolean important=e.source()||e.gradient()||e.material;
        if(!important && tick-e.lastTouch>IDLE_TICKS){park(key);return;}
        if(!due.contains(key)&&due.size()>=MAX_ACTIVE) {
            if(!important)return;
            // Park only the active scheduling slot: retain any nonbaseline energy in cells.
            CellKey<D> victim=!ordinaryDue.isEmpty()?ordinaryDue.iterator().next()
                :e.source()&&!nonSourceDue.isEmpty()?nonSourceDue.iterator().next():null;
            if(victim==null)return;
            park(victim);
        }
        due.add(key);
        if(e.source())sourceDue.add(key);else sourceDue.remove(key);
        if(!e.source()&&(e.gradient()||e.material))gradientDue.add(key);else gradientDue.remove(key);
        if(!e.source())nonSourceDue.add(key);else nonSourceDue.remove(key);
        if(!important)ordinaryDue.add(key);else ordinaryDue.remove(key);
    }
    private void updateVolume(CellKey<D> key,Entry e,int volume,long tick,Environment<D> env) {
        if(volume>64)throw new IllegalArgumentException("invalid free volume");
        if(!e.geometryKnown) {
            e.geometryKnown=true;e.lastReservoirTick=tick;e.refresh=0;
        }
        if(e.volume!=volume) {
            // Geometry adds/removes free volume at the current local temperature.
            // Preserve T but book the exact signed energy difference as a structural reservoir exchange.
            double t=e.temperature();long before=e.energy;
            e.volume=volume;e.energy=energy(t,volume);e.refresh=0;
            structuralExchange+=e.energy-before;
            if(e.source())requestSource(key);else request(key,e.gradient()||e.material);
            env.capacityChanged(key);
        }
        if(tick>=e.refresh){if(e.source())requestSource(key);else request(key,e.gradient()||e.material);}
    }
    /** Ordinary physics uses a neutral provisional capacity, preserving producer grants. No facts/probes here. */
    double temperature(CellKey<D> key,int volume,long tick,Environment<D> env) {
        if(volume<0){parkUnknown(key);return Double.NaN;}
        if(volume==0){clearSolid(key);return Double.NaN;}
        Entry e=cells.get(key);
        boolean material=env.materialPresent(key);
        if(e==null){request(key,material);return REFERENCE;}
        e.material=material;
        updateVolume(key,e,volume,tick,env);
        if(material)e.lastTouch=tick;
        touchAmbient(key,e,material);
        if(cells.containsKey(key))activate(key,e,tick);
        return e.temperature();
    }
    /** Actual temperature consumers and destructive pressure require verified field state. */
    boolean verified(CellKey<D> key){Entry e=cells.get(key);return e!=null&&e.geometryKnown;}
    static int pressureCapacity(int ordinary,boolean verified){return ordinary>0&&!verified?-1:ordinary;}
    double actualTemperature(CellKey<D> key,int volume,long tick,Environment<D> env) {
        double t=temperature(key,volume,tick,env);
        Entry e=cells.get(key);
        if(e==null){if(volume>0)requestDirect(key);return Double.NaN;}
        if(!e.geometryKnown)return Double.NaN;
        e.lastTouch=tick;
        touchAmbient(key,e,true);
        if(cells.containsKey(key))activate(key,e,tick);
        return t;
    }
    private int probe(CellKey<D> key,Environment<D> env) {
        if(volumeProbes>=MAX_VOLUME_PROBES)return Integer.MIN_VALUE;
        volumeProbes++;
        return env.volume(key);
    }
    private void acquireFacts(long tick,Environment<D> env) {
        int sources=0,direct=0,priorities=0;
        while(factScans<MAX_FACT_SCANS && volumeProbes<MAX_VOLUME_PROBES && pendingSize()>0) {
            var queue=!sourcePending.isEmpty()&&sources<MAX_FACT_SCANS/2?sourcePending
                :!directPending.isEmpty()&&direct<MAX_FACT_SCANS/4?directPending
                :!urgent.isEmpty()&&priorities<MAX_FACT_SCANS/8?urgent
                :!pending.isEmpty()?pending
                :!sourcePending.isEmpty()?sourcePending
                :!directPending.isEmpty()?directPending:urgent;
            var key=queue.iterator().next();queue.remove(key);
            if(queue==sourcePending)sources++;
            if(queue==directPending)direct++;
            if(queue==urgent)priorities++;
            int volume=probe(key,env);
            if(volume<0){parkUnknown(key);continue;}
            if(volume==0){clearSolid(key);continue;}
            if(volume>64)throw new IllegalArgumentException("invalid free volume");
            Entry e=cells.get(key);
            if(e!=null && e.geometryKnown && e.volume==volume && tick<e.refresh)continue;
            factScans++;
            Facts facts=env.facts(key,volume);
            if(facts==null){parkUnknown(key);continue;}
            if(e==null) {
                e=new Entry(volume,facts,tick);cells.put(key,e);
                byChunk.computeIfAbsent(chunk(key),ignored->new HashSet<>()).add(key);
                if(e.capacity()!=volume*AtmosphereGridLayout.UNITS_PER_BLOCK)env.capacityChanged(key);
            } else {
                updateVolume(key,e,volume,tick,env);
                e.facts=facts;e.refresh=tick+FACTS_PERIOD;
            }
            pending.remove(key);urgent.remove(key);sourcePending.remove(key);directPending.remove(key);
            e.material=env.materialPresent(key);
            if(e.material)e.lastTouch=tick;
            touchAmbient(key,e,false);
            if(cells.containsKey(key))activate(key,e,tick);
        }
    }
    private void prune(long tick,int budget) {
        for(int i=0;i<budget&&!ambient.isEmpty();i++){
            var key=ambient.iterator().next();Entry e=cells.get(key);
            if(e==null||!e.ambient()){ambient.remove(key);continue;}
            if(tick-e.lastTouch<=IDLE_TICKS)break;
            remove(key);
        }
    }
    private static <D> int compare(CellKey<D> a,CellKey<D> b) {
        int c=Integer.compare(a.x(),b.x());if(c==0)c=Integer.compare(a.y(),b.y());
        return c==0?Integer.compare(a.z(),b.z()):c;
    }
    private CellKey<D> select(LinkedHashSet<CellKey<D>> queue) {
        var key=queue.iterator().next();park(key);return key;
    }
    /** One bounded pass; external reservoir relaxation precedes conservative simultaneous pair transfers. */
    int advance(long tick,int budget,Environment<D> env) {
        if(tick!=budgetTick){budgetTick=tick;factScans=volumeProbes=0;}
        acquireFacts(tick,env);
        prune(tick,budget);
        int count=Math.min(budget,due.size());
        var selected=new ArrayList<CellKey<D>>(count);
        int direct=Math.min(sourceDue.size(),count/2);
        for(int i=0;i<direct;i++)selected.add(select(sourceDue));
        int gradients=Math.min(gradientDue.size(),count/4);
        for(int i=0;i<gradients;i++)selected.add(select(gradientDue));
        while(selected.size()<count)selected.add(select(due));
        var valid=new LinkedHashSet<CellKey<D>>();
        Map<CellKey<D>,Integer> oldCapacity=new LinkedHashMap<>();
        for(var key:selected) {
            Entry e=cells.get(key);if(e==null)continue;
            int volume=probe(key,env);
            if(volume==Integer.MIN_VALUE){activate(key,e,tick);continue;}
            if(volume<0){parkUnknown(key);continue;}
            if(volume==0){clearSolid(key);continue;}
            e.material=env.materialPresent(key);
            if(e.material)e.lastTouch=tick;
            updateVolume(key,e,volume,tick,env);
            valid.add(key);
            oldCapacity.put(key,e.capacity());
            Facts f=e.facts;
            double sky=.05*f.exposed(),hot=.04*Math.min(1.,f.lava()/8.),cold=.04*Math.min(1.,f.ice()/8.);
            double rate=sky+hot+cold;
            long elapsed=Math.clamp(tick-e.lastReservoirTick,0,20);e.lastReservoirTick=tick;
            if(rate>0&&elapsed>0) {
                double target=(sky*env.outdoor(key,f.baseline())+hot*4+cold*(-2))/rate;
                double from=e.temperature();
                // Quantize the step, never across its fixed-point target.
                long shift=Math.round((target-from)*(1-Math.pow(1-rate,elapsed))*e.volume*ENERGY_SCALE);
                long targetEnergy=energy(target,e.volume);
                e.energy+=shift>0?Math.min(shift,Math.max(0,targetEnergy-e.energy)):Math.max(shift,Math.min(0,targetEnergy-e.energy));
            }
        }
        Map<CellKey<D>,Long> delta=new LinkedHashMap<>();
        Set<Edge<D>> edges=new HashSet<>();
        Map<CellKey<D>,Integer> knownVolumes=new HashMap<>();
        for(var key:valid)knownVolumes.put(key,cells.get(key).volume);
        for(var key:valid) {
            Entry a=cells.get(key);if(a==null)continue;
            double t=a.temperature();
            boolean expand=a.source()||a.gradient()||tick-a.lastTouch<=IDLE_TICKS;
            for(int[] offset:FACES) {
                var other=new CellKey<>(key.dimension(),key.x()+offset[0],key.y()+offset[1],key.z()+offset[2]);
                if(!expand&&!cells.containsKey(other))continue;
                int volume=knownVolumes.computeIfAbsent(other,k->probe(k,env));
                if(volume==Integer.MIN_VALUE)continue;
                if(volume<0){parkUnknown(other);continue;}
                if(volume==0){clearSolid(other);continue;}
                Entry b=cells.get(other);
                if(b==null){request(other,a.source()||a.gradient());continue;}
                updateVolume(other,b,volume,tick,env);
                var edge=compare(key,other)<0?new Edge<>(key,other):new Edge<>(other,key);
                if(!edges.add(edge))continue;
                double equilibrium=(t-b.temperature())*a.volume*b.volume/(a.volume+b.volume)*ENERGY_SCALE;
                // Truncate toward zero: cannot overshoot even at one fixed-point unit.
                long flow=(long)(equilibrium/12);
                if(flow==0)continue;
                oldCapacity.putIfAbsent(other,b.capacity());
                delta.merge(key,-flow,Long::sum);delta.merge(other,flow,Long::sum);
            }
        }
        for(var change:delta.entrySet()){
            Entry e=cells.get(change.getKey());if(e!=null)e.energy+=change.getValue();
        }
        for(var change:oldCapacity.entrySet()){
            Entry e=cells.get(change.getKey());if(e==null)continue;
            if(change.getValue()!=e.capacity())env.capacityChanged(change.getKey());
            touchAmbient(change.getKey(),e,false);
            if(cells.containsKey(change.getKey()))activate(change.getKey(),e,tick);
        }
        return count;
    }
    int size(){return cells.size();}
    int activeSize(){return due.size();}
    int pendingSize(){return pending.size()+urgent.size()+sourcePending.size()+directPending.size();}
    int factScans(){return factScans;}
    int volumeProbes(){return volumeProbes;}
    long totalEnergy(){return cells.values().stream().mapToLong(e->e.energy).sum();}
    long structuralExchange(){return structuralExchange;}
}
