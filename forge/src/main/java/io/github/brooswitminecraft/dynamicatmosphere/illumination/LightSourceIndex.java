package io.github.brooswitminecraft.dynamicatmosphere.illumination;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import java.util.*;

/** Transient, single-level spatial index. Only the level thread computes fields; client workers read a separate immutable snapshot. */
public final class LightSourceIndex {
    public record Source(long pos, int brightness, int rgb, boolean flame) {
        public Source(long pos,int brightness,int rgb) {this(pos,brightness,rgb,false); }
        public Source(long pos,int brightness) {this(pos,brightness,DynamicLightColor.WHITE);}
        public BlockPos block() { return BlockPos.of(pos); }
        long section() { return SectionPos.asLong(block()); }
    }
    private static final int CACHE_CAP = 128;
    private final Map<Integer, Source> entities = new HashMap<>();
    private final Map<Source,Set<Integer>> counts = new HashMap<>();
    private final Map<Long,Set<Source>> buckets = new HashMap<>();
    private final LinkedHashMap<Source, Long2ByteOpenHashMap> fields = new LinkedHashMap<>(16,.75f,true);
    private long revision;
    private int budget = 2;
    private long solveNanos;
    private long fieldRevision;
    private int propagation=1; // distance=0, native face obstruction=1, partial face detail=2
    private static final long WORK_NANOS=4_000_000L;

    public synchronized void beginTick(int maxBuilds) { budget = maxBuilds; solveNanos=0; }
    public synchronized long fieldRevision() {return fieldRevision;}
    /** Only the client-owned index changes this; server indexes always use the default true. */
    public synchronized void visualPropagation(boolean obstructionAware) {
        visualPropagation(obstructionAware?1:0);
    }
    public synchronized void visualPropagation(int mode) {
        if(mode<0||mode>2)throw new IllegalArgumentException("Invalid light propagation mode");
        if(propagation!=mode) {propagation=mode;fields.clear();fieldRevision++;}
    }
    public synchronized boolean detailed() {return propagation==2;}
    public synchronized long revision() { return revision; }
    public synchronized void update(int entity, Source next) {
        Source previous = entities.get(entity);
        if (Objects.equals(previous,next)) return;
        if (previous != null) {
            entities.remove(entity);
            Set<Integer> owners=counts.get(previous);
            owners.remove(entity);
            if (owners.isEmpty()) {
                counts.remove(previous);
                fields.remove(previous);
                Set<Source> cell = buckets.get(previous.section());
                cell.remove(previous);
                if (cell.isEmpty()) buckets.remove(previous.section());
                revision++;
                if(next==null)fieldRevision++; // extinguished/discarded source must not ghost through interpolation
            }
        }
        if (next != null) {
            entities.put(entity,next);
            Set<Integer> owners=counts.computeIfAbsent(next,k->new HashSet<>());
            boolean first=owners.isEmpty();
            owners.add(entity);
            if (first) {
                buckets.computeIfAbsent(next.section(),k -> new HashSet<>()).add(next);
                revision++;
            }
        }
    }

    public synchronized boolean cachedNear(BlockPos changed) { return fields.keySet().stream().anyMatch(source -> distance(source,changed)<source.brightness()); }
    public synchronized void invalidate(BlockPos changed) {
        // An obstruction can alter a field even if that cell was previously unlit.
        // Only cached sources whose full radius reaches the change need rebuilding.
        if (propagation!=0 && fields.keySet().removeIf(source -> distance(source,changed) < source.brightness())) {revision++;fieldRevision++;}
    }
    public synchronized void invalidateChunk(int chunkX, int chunkZ) {
        if (fields.keySet().removeIf(s -> Math.abs(SectionPos.blockToSectionCoord(s.block().getX())-chunkX)<=1 &&
            Math.abs(SectionPos.blockToSectionCoord(s.block().getZ())-chunkZ)<=1)) {revision++;fieldRevision++;}
    }
    public synchronized void clear() {
        if (entities.isEmpty() && fields.isEmpty()) return;
        entities.clear(); counts.clear(); buckets.clear(); fields.clear(); revision++;fieldRevision++;
    }
    public synchronized List<Source> nearest(BlockPos pos,int range,int maximum) {
        var best = new ArrayList<Source>();
        int radius = (range+15)/16, sx=SectionPos.blockToSectionCoord(pos.getX()), sy=SectionPos.blockToSectionCoord(pos.getY()), sz=SectionPos.blockToSectionCoord(pos.getZ());
        Comparator<Source> comparison=Comparator.comparingInt((Source s)->distance(s,pos)).thenComparing(Comparator.comparingInt(Source::brightness).reversed()).thenComparingLong(Source::pos).thenComparingInt(Source::rgb).thenComparing(Source::flame);
        for(int x=sx-radius;x<=sx+radius;x++) for(int y=sy-radius;y<=sy+radius;y++) for(int z=sz-radius;z<=sz+radius;z++) {
            Set<Source> bucket = buckets.get(SectionPos.asLong(x,y,z));
            if(bucket==null) continue;
            for(Source source:bucket) {
                if(distance(source,pos)>range) continue;
                int i=Collections.binarySearch(best,source,comparison);
                if(i<0)i=-i-1;
                if(i>=maximum) continue;
                best.add(i,source);
                if(best.size()>maximum)best.removeLast();
            }
        }
        return best;
    }
    static int distance(Source source, BlockPos pos) { return source.block().distManhattan(pos); }

    private boolean canBuild(Source source) {return budget>0 && solveNanos<WORK_NANOS && counts.containsKey(source);}
    private Long2ByteOpenHashMap build(Level level,Source source) {
        budget--;
        long start=System.nanoTime();
        var built=DynamicLightField.solve(level,source.block(),source.brightness(),propagation);
        solveNanos+=System.nanoTime()-start;
        fields.put(source,built);
        if(fields.size()>CACHE_CAP) fields.remove(fields.keySet().iterator().next());
        return built;
    }
    synchronized Long2ByteOpenHashMap field(Level level,Source source) {return field(level,source,true);}
    private Long2ByteOpenHashMap field(Level level,Source source,boolean allowBuild) {
        var cached=fields.get(source);
        return cached!=null?cached:allowBuild&&canBuild(source)?build(level,source):null;
    }
    /** Refresh a selected stationary field without dropping its prior value while budget is deferred. */
    public synchronized boolean refresh(Level level,Source source) {
        if(!canBuild(source))return false;
        var before=fields.get(source);var after=build(level,source);
        if(!after.equals(before))fieldRevision++;
        return true;
    }
    record Validation(boolean valid,boolean changed) {}
    private record OwnerUpdate(int id,Source next) {}
    /** Validate only owners of an indexed nearby candidate. A changed-held-item, moved,
     * submerged or discarded owner cannot provide stale protection pending its tick callback.
     * Apply owner changes after iteration, retaining any unchanged coincident owner. */
    synchronized Validation validate(Source expected,java.util.function.IntFunction<Source> current) {
        Set<Integer> ids=counts.get(expected);
        if(ids==null)return new Validation(false,false);
        ArrayList<OwnerUpdate> changes=null;
        boolean any=false;
        for(int id:ids) {
            Source actual=current.apply(id);
            if(expected.equals(actual)) {any=true;break;}
            if(changes==null)changes=new ArrayList<>();changes.add(new OwnerUpdate(id,actual));
        }
        if(changes!=null)for(var change:changes)update(change.id,change.next);
        return new Validation(any,changes!=null);
    }
    synchronized boolean active(Source source,java.util.function.IntPredicate live) {
        return validate(source,id->live.test(id)?source:null).valid;
    }
    public synchronized int light(Level level,BlockPos pos) {
        int maximum=0;
        boolean revised=false;
        java.util.function.IntFunction<Source> current=id->DynamicIllumination.currentSource(level.getEntity(id));
        for(Source s:nearest(pos,14,16)) {
            Validation v=validate(s,current);revised|=v.changed;
            if(!v.valid)continue;
            int ceiling=s.brightness()-distance(s,pos);
            if(ceiling<=maximum)continue;
            var field=field(level,s);
            if(field!=null)maximum=Math.max(maximum,field.get(pos.asLong()));
            if(maximum==15)return maximum;
        }
        // Newly positioned/re-equipped owners are reconsidered once in the same query,
        // with the same nearest-source and field-build budgets. No unbounded global refresh.
        if(revised&&maximum<15)for(Source s:nearest(pos,14,16)) {
            int ceiling=s.brightness()-distance(s,pos);
            if(ceiling<=maximum||!validate(s,current).valid)continue;
            var field=field(level,s);
            if(field!=null)maximum=Math.max(maximum,field.get(pos.asLong()));
            if(maximum==15)break;
        }
        return maximum;
    }

    /** Client owns the returned maps; no mutable field reaches the render workers. */
    public record MergedField(Long2ByteOpenHashMap brightness, Long2IntOpenHashMap colors) {}
    public synchronized MergedField merged(Level level,List<Source> nearest,java.util.function.Predicate<Source> allowBuild) {
        return merged(level,nearest,allowBuild,s->1d);
    }
    public synchronized MergedField merged(Level level,List<Source> nearest,java.util.function.Predicate<Source> allowBuild,java.util.function.ToDoubleFunction<Source> visualFactor) {
        var out=new Long2ByteOpenHashMap();var colors=new Long2IntOpenHashMap();
        for(var source:nearest) {
            var field=field(level,source,allowBuild.test(source));
            if(field==null)continue;
            double factor=visualFactor.applyAsDouble(source);
            for(var cell:field.long2ByteEntrySet()) {
                long pos=cell.getLongKey(); byte value=(byte)Math.round(cell.getByteValue()*factor);
                if(value>out.get(pos))out.put(pos,value);
                int contribution=VisualLightMath.scale(DynamicLightColor.atLight(source.rgb(),cell.getByteValue()),factor);
                int rgb=DynamicLightColor.max(colors.get(pos),contribution);
                if(rgb!=0)colors.put(pos,rgb);
            }
        }
        return new MergedField(out,colors);
    }
    public synchronized boolean ready(List<Source> sources) { return sources.stream().allMatch(fields::containsKey); }
}
