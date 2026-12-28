package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import java.util.function.Consumer;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid.CellKey;

/** Server-owned sparse signed energy; expensive facts and neighbor probes are scheduler-only. */
final class ThermalField<D> {
    static final double REFERENCE = .5;
    static final int ENERGY_SCALE = 4096;
    static final int FACTS_PERIOD = 100;
    static final int MAX_FACT_SCANS = 16, MAX_VOLUME_PROBES = 128, MAX_ACQUIRE_PROBES=32;
    static final int MAX_ACTIVE = 8192, MAX_PENDING = 8192, MAX_AMBIENT = 8192;
    static final int MAX_SOURCE_PENDING=2048, MAX_DIRECT_PENDING=1024,
        MAX_ORDINARY_PENDING=MAX_PENDING-MAX_SOURCE_PENDING-MAX_DIRECT_PENDING;
    static final int IDLE_TICKS = 200;
    private static final int BLOCKED_TTL=20, MAX_BLOCKED=8192, MISSING_QUERY_SLOTS=8192;
    static final boolean PROFILE=Boolean.getBoolean("dynamicatmosphere.thermalProfile");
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
    record Chunk<D>(D dimension, int x, int z) {}
    private record Edge<D>(CellKey<D> first, CellKey<D> second) {}
    private static final class Entry {
        long energy, refresh, lastReservoirTick, lastTouch, lastQueryTick=Long.MIN_VALUE, lastExplicitTick=Long.MIN_VALUE;
        int volume, cachedVolume=-1, cachedCapacity;
        long cachedEnergy;
        boolean material, geometryKnown=true, factsKnown=true;
        Facts facts;
        Entry(int volume, Facts facts, long tick) {
            this.volume=volume; this.facts=facts; refresh=tick+FACTS_PERIOD;
            lastReservoirTick=lastTouch=tick;
            energy=energy(facts.baseline(),volume);
        }
        double temperature() { return REFERENCE + (double) energy/(volume*ENERGY_SCALE); }
        int capacity() {
            if(cachedVolume!=volume||cachedEnergy!=energy){
                cachedVolume=volume;cachedEnergy=energy;
                cachedCapacity=ThermalCapacity.DEFAULT.apply(volume*AtmosphereGridLayout.UNITS_PER_BLOCK,temperature());
            }
            return cachedCapacity;
        }
        boolean source() { return facts.lava()>0 || facts.ice()>0; }
        boolean gradient() { return Math.abs(temperature()-facts.baseline())>.015; }
        boolean ambient() { return geometryKnown && factsKnown && !source() && !material && energy==energy(facts.baseline(),volume); }
    }
    /** Signed nonbaseline energy remains here even if its entry is parked outside the active queue. */
    private final Map<CellKey<D>,Entry> cells=new HashMap<>();
    private final LinkedHashSet<CellKey<D>> due=new LinkedHashSet<>(), sourceDue=new LinkedHashSet<>(),
        gradientDue=new LinkedHashSet<>(), ambient=new LinkedHashSet<>(),
        ordinaryDue=new LinkedHashSet<>(), nonSourceDue=new LinkedHashSet<>();
    private final LinkedHashSet<CellKey<D>> pending=new LinkedHashSet<>(), urgent=new LinkedHashSet<>(), sourcePending=new LinkedHashSet<>(), directPending=new LinkedHashSet<>();
    private final Map<Chunk<D>,Set<CellKey<D>>> byChunk=new HashMap<>();
    private final LinkedHashMap<Chunk<D>,Long> dirtyChunks=new LinkedHashMap<>();
    private final Consumer<CellKey<D>> markUnsaved;
    ThermalField(){this(k->{});}
    ThermalField(Consumer<CellKey<D>> markUnsaved){this.markUnsaved=Objects.requireNonNull(markUnsaved);}
    private void dirty(CellKey<D> key){if(dirtyChunks.putIfAbsent(chunk(key),Math.max(0,budgetTick))==null)markUnsaved.accept(key);}
    boolean dirtyChunk(D dimension,int x,int z){return dirtyChunks.containsKey(new Chunk<>(dimension,x,z));}
    /** FIFO of first-dirty times; repeated mutations do not restart batching delay or starve a chunk. */
    List<Chunk<D>> dirtyBatch(int limit,long now,int minimumAge){
        var batch=new ArrayList<Chunk<D>>(Math.min(limit,dirtyChunks.size()));
        for(var entry:dirtyChunks.entrySet()){
            if(batch.size()>=limit||minimumAge>0&&now-entry.getValue()<minimumAge)break;
            batch.add(entry.getKey());
        }
        return batch;
    }
    void saved(D dimension,int x,int z){dirtyChunks.remove(new Chunk<>(dimension,x,z));}
    List<ThermalChunkData.Cell> snapshot(D dimension,int x,int z){
        var keys=byChunk.get(new Chunk<>(dimension,x,z));if(keys==null)return List.of();
        var result=new ArrayList<ThermalChunkData.Cell>(keys.size());
        for(var key:keys){var e=cells.get(key);if(e!=null)result.add(new ThermalChunkData.Cell(key.x(),key.y(),key.z(),e.volume,e.energy));}
        return result;
    }
    /** Never apply stored capacity or run a reservoir until loaded terrain facts revalidate it. */
    void restore(D dimension,List<ThermalChunkData.Cell> saved,long tick){
        for(var cell:saved){
            var key=new CellKey<>(dimension,cell.x(),cell.y(),cell.z());
            if(cells.containsKey(key))throw new IllegalStateException("duplicate thermal restore");
            var e=new Entry(cell.volume(),new Facts(REFERENCE,0,0,0),tick);
            e.energy=cell.energy();e.geometryKnown=false;e.factsKnown=false;e.refresh=0;e.lastQueryTick=Long.MIN_VALUE;
            cells.put(key,e);byChunk.computeIfAbsent(chunk(key),ignored->new HashSet<>()).add(key);
            request(key,true);
        }
    }
    // Short-lived no-transfer hints, not thermal state. Mutations and actual positive queries invalidate.
    private final LinkedHashMap<CellKey<D>,Long> blocked=new LinkedHashMap<>();
    // Same-tick negative query memo: direct-mapped, fixed size; collisions only cause redundant work.
    // Source/material/explicit-consumer scheduling bypasses this ordinary-query hint.
    private final CellKey<?>[] missingQueries=new CellKey<?>[MISSING_QUERY_SLOTS];
    private final long[] missingQueryTicks=new long[MISSING_QUERY_SLOTS];
    private long queryCalls,queryNanos,queryHits,materialCalls,materialNanos,advanceCalls,advanceNanos,
        acquireNanos,factCalls,factNanos,probeCalls,probeNanos,reservoirNanos,pairNanos,bookkeepingNanos,
        pairTransfers,negativeHits,missingHits,storageCalls,storageNanos;
    record Profile(long queryCalls,long queryNanos,long queryHits,long materialCalls,long materialNanos,
        long advanceCalls,long advanceNanos,long acquireNanos,long factCalls,long factNanos,long probeCalls,
        long probeNanos,long reservoirNanos,long pairNanos,long bookkeepingNanos,long pairTransfers,long negativeHits,long missingHits,long storageCalls,long storageNanos){}
    Profile profile(){return new Profile(queryCalls,queryNanos,queryHits,materialCalls,materialNanos,advanceCalls,
        advanceNanos,acquireNanos,factCalls,factNanos,probeCalls,probeNanos,reservoirNanos,pairNanos,
        bookkeepingNanos,pairTransfers,negativeHits,missingHits,storageCalls,storageNanos);}
    void recordStorage(long nanos){if(PROFILE){storageCalls++;storageNanos+=nanos;}}
    private static long startProfile(){return PROFILE?System.nanoTime():0;}
    private static long endProfile(long start){return PROFILE?System.nanoTime()-start:0;}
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
        dirty(key);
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
        if(e!=null){e.geometryKnown=false;e.factsKnown=false;e.refresh=0;e.lastQueryTick=Long.MIN_VALUE;}
        // Do not erase retained signed energy on a transient unknown geometry/availability result.
    }
    /** Public local-temperature requests never perform structural terrain probes synchronously. */
    void deferProbe(CellKey<D> key,boolean loaded) {
        if(!loaded){parkUnknown(key);return;}
        // Keep an already-queued request in place; repeated consumer reads must not starve it.
        park(key);ambient.remove(key);
        Entry e=cells.get(key);
        if(e!=null){e.geometryKnown=false;e.factsKnown=false;e.refresh=0;e.lastQueryTick=Long.MIN_VALUE;}
        if(e!=null&&e.source())requestSource(key);else requestDirect(key);
    }
    void removeChunk(D dimension,int x,int z) {
        var chunk=new Chunk<>(dimension,x,z);dirtyChunks.remove(chunk);
        var keys=byChunk.remove(chunk);
        if(keys!=null)for(var key:keys){cells.remove(key);park(key);ambient.remove(key);pending.remove(key);urgent.remove(key);sourcePending.remove(key);directPending.remove(key);}
        // Pending-only requests contain no thermal state: their loaded-only probe will discard stale coordinates.
    }
    void clear() {
        cells.clear();due.clear();sourceDue.clear();gradientDue.clear();ordinaryDue.clear();nonSourceDue.clear();ambient.clear();pending.clear();urgent.clear();sourcePending.clear();directPending.clear();
        byChunk.clear();dirtyChunks.clear();blocked.clear();Arrays.fill(missingQueries,null);budgetTick=Long.MIN_VALUE;factScans=volumeProbes=0;structuralExchange=0;
    }
    private boolean recentlyBlocked(CellKey<D> key) {
        Long until=blocked.get(key);
        if(until==null)return false;
        if(budgetTick>=until){blocked.remove(key);return false;}
        if(PROFILE)negativeHits++;
        return true;
    }
    private void rememberBlocked(CellKey<D> key) {
        blocked.remove(key);blocked.put(key,budgetTick+BLOCKED_TTL);
        while(blocked.size()>MAX_BLOCKED)blocked.remove(blocked.keySet().iterator().next());
    }
    private void forgetMissingQuery(CellKey<D> key) {
        int slot=key.hashCode()&(MISSING_QUERY_SLOTS-1);
        if(key.equals(missingQueries[slot]))missingQueries[slot]=null;
    }
    /** Structural edits invalidate only known field/frontier state, never acquire facts on the hook. */
    void geometryChanged(CellKey<D> key) {
        forgetMissingQuery(key);blocked.remove(key);
        Entry e=cells.get(key);
        if(e!=null){
            e.geometryKnown=false;e.factsKnown=false;e.refresh=0;e.lastQueryTick=Long.MIN_VALUE;park(key);ambient.remove(key);
            if(e.source())requestSource(key);else request(key,e.material||e.gradient());
        }
    }
    private void request(CellKey<D> key,boolean priority) {
        if(recentlyBlocked(key)||urgent.contains(key)||sourcePending.contains(key)||directPending.contains(key))return;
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
        blocked.remove(key);
        if(sourcePending.contains(key)||sourcePending.size()>=MAX_SOURCE_PENDING)return;
        pending.remove(key);urgent.remove(key);directPending.remove(key);
        sourcePending.add(key);
    }
    /** Explicit local consumers cannot starve behind bulk capacity probes or material replay. */
    private void requestDirect(CellKey<D> key) {
        blocked.remove(key);
        if(sourcePending.contains(key)||directPending.contains(key)||directPending.size()>=MAX_DIRECT_PENDING)return;
        pending.remove(key);urgent.remove(key);
        directPending.add(key);
    }
    void materialChanged(CellKey<D> key,boolean present,long tick) {
        long started=startProfile();
        try {
            if(present)blocked.remove(key);
            Entry e=cells.get(key);
            if(e==null){if(present)request(key,true);return;}
            e.material=present;
            if(present)e.lastTouch=tick;
            touchAmbient(key,e,present);
            if(cells.containsKey(key))activate(key,e,tick);
        } finally {if(PROFILE){materialCalls++;materialNanos+=endProfile(started);}}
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
        if(!e.geometryKnown||!e.factsKnown){park(key);return;}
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
            structuralExchange+=e.energy-before;dirty(key);
            if(e.source())requestSource(key);else request(key,e.gradient()||e.material);
            env.capacityChanged(key);
        }
        if(tick>=e.refresh){if(e.source())requestSource(key);else request(key,e.gradient()||e.material);}
    }
    /** Ordinary physics uses a neutral provisional capacity, preserving producer grants. No facts/probes here. */
    private Entry resolve(CellKey<D> key,int volume,long tick,Environment<D> env) {
        long started=startProfile();
        try {
            Entry e=cells.get(key);
            if(volume<0){if(e!=null)parkUnknown(key);return null;}
            if(volume==0){forgetMissingQuery(key);if(e!=null)clearSolid(key);return null;}
            // A verified positive structural volume supersedes any stale negative hint.
            if(e==null){
                int slot=key.hashCode()&(MISSING_QUERY_SLOTS-1);
                if(missingQueryTicks[slot]==tick&&key.equals(missingQueries[slot])){
                    if(PROFILE)missingHits++;
                    return null;
                }
                missingQueries[slot]=key;missingQueryTicks[slot]=tick;
                blocked.remove(key);request(key,env.materialPresent(key));return null;
            }
            if(!e.geometryKnown||!e.factsKnown){
                if(e.lastQueryTick!=tick){
                    e.lastQueryTick=tick;blocked.remove(key);request(key,env.materialPresent(key)||e.gradient());
                }
                return null;
            }
            if(e.geometryKnown&&e.volume==volume&&e.lastQueryTick==tick){
                if(PROFILE)queryHits++;
                return e;
            }
            e.lastQueryTick=tick;
            boolean sameGeometry=e.geometryKnown&&e.volume==volume;
            boolean oldMaterial=e.material;
            e.material=env.materialPresent(key);
            updateVolume(key,e,volume,tick,env);
            if(e.material)e.lastTouch=tick;
            // Already scheduled, unchanged entries have correct queue membership from the preceding
            // scheduler or material event; only actual geometry/material transitions need bookkeeping.
            if(sameGeometry&&oldMaterial==e.material&&due.contains(key))return e;
            touchAmbient(key,e,e.material);
            if(cells.containsKey(key))activate(key,e,tick);
            return e;
        } finally {if(PROFILE){queryCalls++;queryNanos+=endProfile(started);}}
    }
    double temperature(CellKey<D> key,int volume,long tick,Environment<D> env) {
        Entry e=resolve(key,volume,tick,env);
        return e!=null?e.temperature():volume>0?REFERENCE:Double.NaN;
    }
    /** Hot path: the curve is evaluated only when verified energy or volume actually changes. */
    int capacity(CellKey<D> key,int base,long tick,Environment<D> env) {
        int volume=base<0?-1:base/AtmosphereGridLayout.UNITS_PER_BLOCK;
        Entry e=resolve(key,volume,tick,env);
        if(e==null)return base;
        return base==volume*AtmosphereGridLayout.UNITS_PER_BLOCK?e.capacity():ThermalCapacity.DEFAULT.apply(base,e.temperature());
    }
    /** Actual temperature consumers and destructive pressure require verified field state. */
    boolean verified(CellKey<D> key){Entry e=cells.get(key);return e!=null&&e.geometryKnown&&e.factsKnown;}
    static int pressureCapacity(int ordinary,boolean verified){return ordinary>0&&!verified?-1:ordinary;}
    double actualTemperature(CellKey<D> key,int volume,long tick,Environment<D> env) {
        Entry e=resolve(key,volume,tick,env);
        if(e==null){if(volume>0)requestDirect(key);return Double.NaN;}
        if(!e.geometryKnown)return Double.NaN;
        if(e.lastExplicitTick!=tick){
            e.lastExplicitTick=tick;e.lastTouch=tick;
            touchAmbient(key,e,true);
            if(cells.containsKey(key))activate(key,e,tick);
        }
        return e.temperature();
    }
    private int probe(CellKey<D> key,Environment<D> env) {
        if(volumeProbes>=MAX_VOLUME_PROBES)return Integer.MIN_VALUE;
        volumeProbes++;
        long started=startProfile();
        try{return env.volume(key);}finally{if(PROFILE){probeCalls++;probeNanos+=endProfile(started);}}
    }
    private void acquireFacts(long tick,Environment<D> env) {
        int sources=0,direct=0,priorities=0;
        while(factScans<MAX_FACT_SCANS && volumeProbes<MAX_ACQUIRE_PROBES && pendingSize()>0) {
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
            if(volume<0){parkUnknown(key);rememberBlocked(key);continue;}
            if(volume==0){clearSolid(key);rememberBlocked(key);continue;}
            if(volume>64)throw new IllegalArgumentException("invalid free volume");
            Entry e=cells.get(key);
            if(e!=null && e.geometryKnown && e.factsKnown && e.volume==volume && tick<e.refresh)continue;
            factScans++;
            long started=startProfile();
            Facts facts=env.facts(key,volume);
            if(PROFILE){factCalls++;factNanos+=endProfile(started);}
            if(facts==null){parkUnknown(key);rememberBlocked(key);continue;}
            if(e==null) {
                e=new Entry(volume,facts,tick);cells.put(key,e);
                byChunk.computeIfAbsent(chunk(key),ignored->new HashSet<>()).add(key);dirty(key);
                if(e.capacity()!=volume*AtmosphereGridLayout.UNITS_PER_BLOCK)env.capacityChanged(key);
            } else {
                boolean provisional=!e.factsKnown||!e.geometryKnown;
                updateVolume(key,e,volume,tick,env);
                e.facts=facts;e.factsKnown=true;e.refresh=tick+FACTS_PERIOD;
                if(provisional&&e.capacity()!=volume*AtmosphereGridLayout.UNITS_PER_BLOCK)env.capacityChanged(key);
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
        long advanceStarted=startProfile(),stage=startProfile();
        if(tick!=budgetTick){budgetTick=tick;factScans=volumeProbes=0;}
        acquireFacts(tick,env);
        if(PROFILE)acquireNanos+=endProfile(stage);
        stage=startProfile();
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
        if(PROFILE)bookkeepingNanos+=endProfile(stage);
        stage=startProfile();
        for(var key:selected) {
            Entry e=cells.get(key);if(e==null)continue;
            int volume=probe(key,env);
            if(volume==Integer.MIN_VALUE){activate(key,e,tick);continue;}
            if(volume<0){parkUnknown(key);rememberBlocked(key);continue;}
            if(volume==0){clearSolid(key);rememberBlocked(key);continue;}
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
                long before=e.energy;
                e.energy+=shift>0?Math.min(shift,Math.max(0,targetEnergy-e.energy)):Math.max(shift,Math.min(0,targetEnergy-e.energy));
                if(e.energy!=before)dirty(key);
            }
        }
        if(PROFILE)reservoirNanos+=endProfile(stage);
        stage=startProfile();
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
                Entry b=cells.get(other);
                // An unverified neighbor cannot exchange energy yet: enqueue once, then let the
                // acquisition budget probe it. Do not synchronously probe it here as well.
                if(b==null||!b.factsKnown){if(expand||b!=null)request(other,a.source()||a.gradient()||b!=null);continue;}
                Integer found=knownVolumes.get(other);
                int volume=found==null?probe(other,env):found;
                if(found==null)knownVolumes.put(other,volume);
                if(volume==Integer.MIN_VALUE)continue;
                if(volume<0){parkUnknown(other);rememberBlocked(other);continue;}
                if(volume==0){clearSolid(other);rememberBlocked(other);continue;}
                updateVolume(other,b,volume,tick,env);
                var edge=compare(key,other)<0?new Edge<>(key,other):new Edge<>(other,key);
                if(!edges.add(edge))continue;
                double equilibrium=(t-b.temperature())*a.volume*b.volume/(a.volume+b.volume)*ENERGY_SCALE;
                // Truncate toward zero: cannot overshoot even at one fixed-point unit.
                long flow=(long)(equilibrium/12);
                if(flow==0)continue;
                if(PROFILE)pairTransfers++;
                oldCapacity.putIfAbsent(other,b.capacity());
                delta.merge(key,-flow,Long::sum);delta.merge(other,flow,Long::sum);
            }
        }
        if(PROFILE)pairNanos+=endProfile(stage);
        stage=startProfile();
        for(var change:delta.entrySet()){
            Entry e=cells.get(change.getKey());if(e!=null&&change.getValue()!=0){e.energy+=change.getValue();dirty(change.getKey());}
        }
        for(var change:oldCapacity.entrySet()){
            Entry e=cells.get(change.getKey());if(e==null)continue;
            if(change.getValue()!=e.capacity())env.capacityChanged(change.getKey());
            touchAmbient(change.getKey(),e,false);
            if(cells.containsKey(change.getKey()))activate(change.getKey(),e,tick);
        }
        if(PROFILE){bookkeepingNanos+=endProfile(stage);advanceCalls++;advanceNanos+=endProfile(advanceStarted);}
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
