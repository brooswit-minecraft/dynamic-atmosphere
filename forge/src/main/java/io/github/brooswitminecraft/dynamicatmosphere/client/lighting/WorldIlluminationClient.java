package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.VisualLightMath;
import io.github.brooswitminecraft.dynamicatmosphere.WorldIlluminationConfig;
import io.github.brooswitminecraft.dynamicatmosphere.WorldIlluminationConfig.Settings;
import io.github.brooswitminecraft.dynamicatmosphere.WorldIlluminationConfig.Mode;
import static io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldLightField.*;
import net.minecraft.client.Minecraft;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.LoadedLightView;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Direction;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import java.util.*;

/** Owns discovery/propagation on the client thread, publishes immutable arrays to mesh workers. */
@EventBusSubscriber(modid=DynamicAtmosphereMod.MODID,value=Dist.CLIENT)
public final class WorldIlluminationClient {
    private WorldIlluminationClient() {}
    public record Sample(int blockRgb,int baseBlockRgb,int skyRgb,boolean blockComplete,boolean skyComplete,Mode mode,int day,int sun,int moon,
                         boolean blockColors,boolean skyColors,boolean dynamicColors) {
        public int rgb() { return blockRgb; }
        public boolean complete() { return blockComplete&&skyComplete; }
    }
    private record Snapshot(LevelLightEngine engine, Settings settings, Map<Section,int[]> field,
                            Map<Section,int[]> animated,Map<Section,byte[]> skyField, Set<Section> covered, Set<Section> wanted, int day, boolean visionOverride) {
        private static final Snapshot EMPTY=new Snapshot(null,new Settings(Mode.VANILLA,false,false,false,2,1,1,0xFFFFFF,0xFFFFFF,Map.of()),Map.of(),Map.of(),Map.of(),Set.of(),Set.of(),15,false);
        Sample sample(BlockPos p) {
            Section s=Section.at(p); int[] a=wanted.contains(s)?field.get(s):null; byte[] sky=wanted.contains(s)?skyField.get(s):null;
            int[] effect=wanted.contains(s)?animated.get(s):null;
            return new Sample(effect==null?(a==null?0:a[index(p)]):effect[index(p)],a==null?0:a[index(p)],sky==null?0:skyColor(sky[index(p)],day,settings.sun(),settings.moon()),
                covered.contains(s),sky!=null,settings.mode()==Mode.REPLACEMENT&&visionOverride?Mode.ENHANCED:settings.mode(),day,settings.sun(),settings.moon(),settings.block(),settings.sky(),settings.dynamic());
        }
    }
    private static volatile Snapshot snapshot=Snapshot.EMPTY;
    private static ClientLevel level;
    private static Settings settings;
    private static Section center;
    private static List<Section> order=List.of();
    private static Set<Section> wanted=Set.of();
    private static final Map<Section,List<Source>> discovered=new HashMap<>();
    private static final Set<Section> overflow=new HashSet<>();
    private static final Map<Source,Map<Section,byte[]>> active=new HashMap<>();
    private static Set<Source> desired=Set.of();
    private static final Set<Section> changed=new HashSet<>(), dirty=new HashSet<>();
    private static final Map<Section,int[]> field=new HashMap<>(),animated=new HashMap<>();
    private static final Set<Section> flameSections=new HashSet<>();
    private static final ArrayDeque<Section> flickerPending=new ArrayDeque<>();
    private static int flickerMode; private static long lastFlickerTick=-1;
    private static final Map<Section,byte[]> skyField=new HashMap<>();
    private static final Set<Section> skyPending=new HashSet<>();
    private static boolean coverageDirty=true;
    private static volatile boolean fogDemand;
    public static void setFogDemand(boolean enabled) { fogDemand=enabled; }
    private static boolean selectionDirty, tracking;
    private static int scanCursor, day=-1;
    public static Sample sample(BlockAndTintGetter view,BlockPos pos) {
        Snapshot s=snapshot;
        return s.engine==view.getLightEngine()?s.sample(pos):Snapshot.EMPTY.sample(pos);
    }
    public static Sample sample(BlockPos pos) { return snapshot.sample(pos); }
    public static int color(BlockPos pos) { return sample(pos).rgb(); }

    @SubscribeEvent public static void frame(RenderFrameEvent.Pre e) {
        Minecraft mc=Minecraft.getInstance(); ClientLevel next=mc.level;
        if(next!=level) { clear(); level=next; }
        if(next==null || mc.player==null || mc.levelRenderer==null) return;
        Settings current=WorldIlluminationConfig.settings();
        boolean demanded=current.mode()!=Mode.VANILLA||fogDemand;
        boolean settingsChanged=!current.equals(settings);
        if(settingsChanged||demanded!=tracking) {
            // A mode change may leave compiled RGB vertices; retain their dirty queue.
            if(settingsChanged) {
                snapshot.covered.forEach(WorldIlluminationClient::markNeighborMeshes);field.keySet().forEach(WorldIlluminationClient::markNeighborMeshes);skyField.keySet().forEach(WorldIlluminationClient::markNeighborMeshes);
            }
            // No discovery survives a dormant interval. Re-enabling fog at the same
            // camera section must discover the current geometry, not an old torch/sky field.
            resetDiscovery();settings=current;tracking=demanded;
        }
        Section newCenter=Section.at(mc.getCameraEntity()==null?mc.player.blockPosition():mc.getCameraEntity().blockPosition());
        if(!tracking) {center=newCenter;flushDirty(mc,current.work());return;}
        if(!newCenter.equals(center)) {
            center=newCenter; scanCursor=0; selectionDirty=true; coverageDirty=true;
            order=nearest(center,current.radius(),next.getMinSection(),next.getMaxSection()-1);
            Set<Section> previousWanted=wanted; wanted=Set.copyOf(order);
            for(Section s:field.keySet()) if(previousWanted.contains(s)!=wanted.contains(s)) markDirty(s);
            discovered.keySet().removeIf(s->!wanted.contains(s)); overflow.retainAll(wanted);
            for(Iterator<Section> it=skyField.keySet().iterator();it.hasNext();) { Section s=it.next(); if(!wanted.contains(s)) {markDirty(s);it.remove();} }
            skyPending.retainAll(wanted);
        }
        int currentFlicker=DynamicAtmosphereClientConfig.lightFlicker().ordinal();
        boolean flickerChanged=currentFlicker!=flickerMode;
        if(flickerChanged) {animated.keySet().forEach(WorldIlluminationClient::markDirty);animated.clear();flickerPending.clear();lastFlickerTick=-1;flickerMode=currentFlicker;}
        long deadline=System.nanoTime()+4_000_000; // soft wall-time cap: always finish one atomic section/source
        scan(current.work(),deadline);
        if(selectionDirty) select();
        int count=Math.max(1,current.work()/8); boolean propagated=false;
        for(Source source:desired) if(!active.containsKey(source)) {
            if(count--<=0 || (propagated&&System.nanoTime()>deadline)) break;
            var view=new LoadedLightView(level);
            Map<Section,byte[]> result=propagate(source,(a,b,dir)->opacity(view,a,b,dir));
            active.put(source,result); changed.addAll(result.keySet()); coverageDirty=true; propagated=true;
        }
        // At least one sky section each frame when pending, even after a slow source scan.
        int skyCount=Math.max(1,current.work()/4); boolean skyUpdated=false;
        for(Section s:order) if(skyPending.contains(s)) {
            if(!discovered.containsKey(s)||!hasSkyColumns(s)) continue;
            if(skyCount--<=0 || (skyUpdated&&System.nanoTime()>deadline)) break;
            var view=new LoadedLightView(level);
            byte[] result=level.dimensionType().hasSkyLight()?sky(s,WorldIlluminationClient::lowestSky,(a,b,dir)->opacity(view,a,b,dir)):new byte[4096];
            skyField.put(s,result); skyPending.remove(s); markDirty(s); skyUpdated=true;
        }
        boolean fieldUpdated=!changed.isEmpty(); if(fieldUpdated) rebuild();
        boolean animationUpdated=animate(next.getGameTime(),e.getPartialTick().getGameTimeDeltaPartialTick(false),current.work(),deadline)||flickerChanged;
        int newDay=Math.max(0,Math.min(15,Math.round((next.getSkyDarken(1)-.2f)/.8f*3)*5));
        Snapshot previous=snapshot; Set<Section> covered=coverageDirty?coverage():previous.covered;
        if(coverageDirty) {
            for(Section s:previous.covered) if(!covered.contains(s)) markDirty(s);
            for(Section s:covered) if(!previous.covered.contains(s)) markDirty(s);
        }
        boolean vision=current.mode()==Mode.REPLACEMENT&&(next.effects().forceBrightLightmap()||
            mc.player.hasEffect(net.minecraft.world.effect.MobEffects.NIGHT_VISION)||
            mc.player.hasEffect(net.minecraft.world.effect.MobEffects.CONDUIT_POWER));
        boolean visionChanged=previous.visionOverride!=vision;
        if(visionChanged)covered.forEach(WorldIlluminationClient::markNeighborMeshes); // fullbright vertices need normal lightmap or vice versa
        boolean dayChanged=day!=newDay;
        if(dayChanged) { if(current.mode()!=Mode.VANILLA)skyField.keySet().forEach(WorldIlluminationClient::markNeighborMeshes); day=newDay; }
        if(previous.engine==null||fieldUpdated||animationUpdated||skyUpdated||coverageDirty||dayChanged||visionChanged||previous.wanted!=wanted) {
            snapshot=new Snapshot(next.getLightEngine(),current,Map.copyOf(field),Map.copyOf(animated),Map.copyOf(skyField),Set.copyOf(covered),wanted,day,vision);
        }
        coverageDirty=false;
        flushDirty(mc,current.work());
    }
    private static void markDirty(Section s) { if(settings!=null&&settings.mode()!=Mode.VANILLA)markNeighborMeshes(s); }
    private static void markNeighborMeshes(Section s) {
        // Each mesh's corner samples can depend on face/edge/corner-adjacent sections.
        for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++)dirty.add(s.offset(dx,dy,dz));
    }
    private static void resetDiscovery() {
        snapshot=Snapshot.EMPTY;center=null;order=List.of();wanted=Set.of();desired=Set.of();
        discovered.clear();overflow.clear();active.clear();field.clear();clearFlicker();skyField.clear();skyPending.clear();changed.clear();day=-1;scanCursor=0;coverageDirty=true;selectionDirty=true;
    }
    private static void clear() {
        resetDiscovery();settings=null;tracking=false;dirty.clear();
    }
    private static LevelChunk chunk(Section s) { return level.getChunkSource().getChunkNow(s.x(),s.z()); }
    private static void scan(int work,long deadline) {
        boolean scanned=false;
        while(scanCursor<order.size() && work>0 && (!scanned||System.nanoTime()<deadline)) {
            Section s=order.get(scanCursor++); if(discovered.containsKey(s)) continue;
            LevelChunk chunk=chunk(s); if(chunk==null) continue;
            work--; scanned=true; var section=chunk.getSection(level.getSectionIndexFromSectionY(s.y()));
            ArrayList<Source> sources=new ArrayList<>();var view=new LoadedLightView(level);
            if(!section.hasOnlyAir()) {
                // Context-specific light emission allows modded blocks to consult their state/position.
                for(int y=0;y<16;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    var state=section.getBlockState(x,y,z);
                    if(state.isAir()) continue;
                    BlockPos p=new BlockPos(s.x()*16+x,s.y()*16+y,s.z()*16+z);
                    int brightness=state.getLightEmission(view,p); if(brightness<=0) continue;
                    String id=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    sources.add(new Source(p,Math.min(15,brightness),WorldIlluminationConfig.emitterColor(id,settings.colors()),VisualLightMath.flame(id)));
                }
            }
            BlockPos cp=new BlockPos(center.x()*16+8,center.y()*16+8,center.z()*16+8);
            sources.sort(Comparator.comparingDouble(a->a.pos().distSqr(cp)));
            if(sources.size()>settings.sources()) { overflow.add(s); sources.subList(settings.sources(),sources.size()).clear(); }
            discovered.put(s,List.copyOf(sources)); selectionDirty=true; coverageDirty=true; skyPending.add(s);
        }
    }
    private static void select() {
        selectionDirty=false; coverageDirty=true;
        BlockPos cp=new BlockPos(center.x()*16+8,center.y()*16+8,center.z()*16+8);
        Comparator<Source> rank=Comparator.comparingDouble((Source s)->s.pos().distSqr(cp)).thenComparingLong(s->s.pos().asLong());
        PriorityQueue<Source> nearest=new PriorityQueue<>(rank.reversed());
        for(var sources:discovered.values()) for(Source s:sources) {
            if(nearest.size()<settings.sources()) nearest.add(s);
            else if(rank.compare(s, nearest.peek())<0) { nearest.poll(); nearest.add(s); }
        }
        List<Source> sorted=new ArrayList<>(nearest); sorted.sort(rank); desired=new LinkedHashSet<>(sorted);
        for(Iterator<Map.Entry<Source,Map<Section,byte[]>>> it=active.entrySet().iterator();it.hasNext();) {
            var entry=it.next(); if(!desired.contains(entry.getKey())) { changed.addAll(entry.getValue().keySet()); it.remove(); }
        }
    }
    private static int opacity(LoadedLightView view,BlockPos from,BlockPos p,Direction dir) {
        if(level.isOutsideBuildHeight(p)) return p.getY()>=level.getMaxBuildHeight()?1:15;
        if(!view.loaded(p))return 15;
        var state=view.getBlockState(p); int cost=Math.max(1,state.getLightBlock(view,p));
        if(cost>=15)return cost;
        if(from.getY()>=level.getMaxBuildHeight())return LightEngine.getLightBlockInto(view,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),from,state,p,dir,cost);
        if(!view.loaded(from))return 15;
        return LightEngine.getLightBlockInto(view,view.getBlockState(from),from,state,p,dir,cost);
    }
    private static boolean hasSkyColumns(Section section) {
        if(!level.dimensionType().hasSkyLight()) return true;
        for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) if(chunk(section.offset(x,0,z))==null)return false;
        return true;
    }
    private static int lowestSky(int x,int z) {
        LevelChunk chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        return chunk==null?Integer.MAX_VALUE:chunk.getSkyLightSources().getLowestSourceY(x&15,z&15);
    }
    private static void rebuild() {
        for(Section section:changed) {
            int[] rgb=new int[4096]; boolean any=false,flame=false;
            for(var e:active.entrySet()) {
                byte[] values=e.getValue().get(section); if(values==null) continue;
                any=true;flame|=e.getKey().flame();add(rgb,values,e.getKey().rgb());
            }
            if(flame)flameSections.add(section);else flameSections.remove(section);
            // Never retain animation from an outdated obstruction or source layout.
            if(animated.remove(section)!=null)markDirty(section);
            int[] old=field.get(section);
            if(any) { if(!Arrays.equals(old,rgb)) { field.put(section,rgb); markDirty(section); } }
            else if(field.remove(section)!=null) markDirty(section);
        }
        changed.clear();
    }
    private static void clearFlicker() {animated.clear();flameSections.clear();flickerPending.clear();lastFlickerTick=-1;}
    private static boolean animate(long tick,float fraction,int work,long deadline) {
        boolean updated=false;
        // Turning off is a real immediate restoration even if no field changed this frame.
        if(flickerMode==0)return !snapshot.animated.isEmpty();
        if(flickerPending.isEmpty()&&lastFlickerTick!=tick) {
            lastFlickerTick=tick;
            var ranked=new ArrayList<>(flameSections);ranked.removeIf(s->!wanted.contains(s));
            ranked.sort(Comparator.comparingLong(s->s.distance(center)));flickerPending.addAll(ranked);
        }
        int remaining=Math.max(1,work/4);
        while(!flickerPending.isEmpty()&&remaining-->0&&(!updated||System.nanoTime()<deadline)) {
            Section section=flickerPending.removeFirst();if(!flameSections.contains(section)||!wanted.contains(section))continue;
            int[] rgb=new int[4096];
            for(var entry:active.entrySet()) {
                byte[] values=entry.getValue().get(section);if(values==null)continue;
                Source source=entry.getKey();double scale=source.flame()?VisualLightMath.flicker(flickerMode,source.pos().asLong(),tick+fraction):1;
                add(rgb,values,source.rgb(),scale);
            }
            if(!Arrays.equals(animated.get(section),rgb)) {animated.put(section,rgb);markDirty(section);updated=true;}
        }
        return updated;
    }
    private static Set<Section> coverage() {
        // An emitter can affect a neighbour section at distance <=14, so all 27 must be
        // discovered and fully represented before replacement is permitted here.
        Set<Section> incomplete=new HashSet<>(overflow);
        for(var e:discovered.entrySet()) for(Source s:e.getValue()) if(!active.containsKey(s)) { incomplete.add(e.getKey()); break; }
        Set<Section> complete=new HashSet<>();
        outer:for(Section s:discovered.keySet()) {
            for(int dx=-1;dx<=1;dx++) for(int dy=-1;dy<=1;dy++) for(int dz=-1;dz<=1;dz++) {
                Section near=s.offset(dx,dy,dz);
                if(near.y()<level.getMinSection() || near.y()>=level.getMaxSection()) continue;
                if(!discovered.containsKey(near)||incomplete.contains(near)) continue outer;
            }
            complete.add(s);
        }
        return complete;
    }
    private static void flushDirty(Minecraft mc,int limit) {
        var area=ResidentTerrainSection.area(mc);
        if(area==null)return;
        dirty.removeIf(s->!ResidentTerrainSection.contains(area,level,s.x(),s.y(),s.z()));
        List<Section> ranked=new ArrayList<>(dirty); ranked.sort(Comparator.comparingLong(s->s.distance(center)));
        for(Section s:ranked) { if(limit--<=0) break; mc.levelRenderer.setSectionDirty(s.x(),s.y(),s.z()); dirty.remove(s); }
    }
    static boolean emitterIdentityChanged(int previousEmission,int nextEmission,boolean sameBlock) {return !sameBlock&&(previousEmission>0||nextEmission>0);}
    /** Client block packets invalidate both emitter discovery and all nearby source propagation. */
    public static void blockChanged(ClientLevel changedLevel,BlockPos p,BlockState oldState,BlockState newState) {
        if(changedLevel!=level||settings==null||!tracking) return;
        var view=new LoadedLightView(level);
        // Vanilla considers equal-brightness emitters interchangeable. RGB and flame
        // identity are additional properties: e.g. all froglights emit 15, but differ in hue.
        if(!LightEngine.hasDifferentLightProperties(view,p,oldState,newState)&&
            !emitterIdentityChanged(oldState.getLightEmission(view,p),newState.getLightEmission(view,p),oldState.getBlock()==newState.getBlock()))return;
        Section s=Section.at(p);
        if(wanted.contains(s)) { discovered.remove(s); overflow.remove(s); selectionDirty=true; coverageDirty=true; scanCursor=0; }
        invalidateSky(s.x(),s.z());
        for(var it=active.entrySet().iterator();it.hasNext();) {
            var e=it.next(); if(e.getKey().pos().distManhattan(p)<=15) { changed.addAll(e.getValue().keySet()); it.remove(); coverageDirty=true; }
        }
    }
    @SubscribeEvent public static void chunkLoaded(ChunkEvent.Load event) { chunkChanged(event); }
    @SubscribeEvent public static void chunkUnloaded(ChunkEvent.Unload event) { chunkChanged(event); }
    private static void chunkChanged(ChunkEvent event) {
        if(event.getLevel()!=level||settings==null||!tracking)return;
        int x=event.getChunk().getPos().x,z=event.getChunk().getPos().z;
        discovered.keySet().removeIf(s->s.x()==x&&s.z()==z); overflow.removeIf(s->s.x()==x&&s.z()==z);
        for(var it=active.entrySet().iterator();it.hasNext();) {
            var e=it.next(); Section s=Section.at(e.getKey().pos());
            if(Math.abs(s.x()-x)<=1&&Math.abs(s.z()-z)<=1) { changed.addAll(e.getValue().keySet()); it.remove(); }
        }
        invalidateSky(x,z); selectionDirty=true; coverageDirty=true; scanCursor=0;
    }
    private static void invalidateSky(int x,int z) {
        for(Iterator<Section> it=skyField.keySet().iterator();it.hasNext();) {
            Section s=it.next(); if(Math.abs(s.x()-x)<=1&&Math.abs(s.z()-z)<=1) { it.remove();skyPending.add(s);markDirty(s);coverageDirty=true; }
        }
        for(Section s:discovered.keySet()) if(Math.abs(s.x()-x)<=1&&Math.abs(s.z()-z)<=1) skyPending.add(s);
    }
}
