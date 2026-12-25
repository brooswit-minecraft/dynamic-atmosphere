package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereServerConfig;
import io.github.brooswitminecraft.dynamicatmosphere.WorldIlluminationConfig;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.DynamicIllumination;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.LightSourceIndex;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.IlluminationVisualPolicy;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.VisualLightMath;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import java.util.*;

/** Publish an immutable sparse field for worker-thread chunk lighting. Rebuild only affected sections, nearest first. */
@EventBusSubscriber(modid=DynamicAtmosphereMod.MODID,value=Dist.CLIENT)
public final class DynamicIlluminationClient {
    private static final int DIRTY_PER_TICK=12, MAX_PENDING=1024;
    private record Snapshot(ClientLevel level,Long2ByteOpenHashMap values,Long2IntOpenHashMap colors,
            Long2ByteOpenHashMap previousValues,Long2IntOpenHashMap previousColors,double fraction) {
        Snapshot(ClientLevel level,Long2ByteOpenHashMap values,Long2IntOpenHashMap colors) {this(level,values,colors,values,colors,1);}
        int light(long key) {return fraction>=1?values.get(key):VisualLightMath.lerp(previousValues.get(key),values.get(key),fraction);}
        int color(long key) {return fraction>=1?colors.get(key):VisualLightMath.mix(previousColors.get(key),colors.get(key),fraction);}
        Snapshot fraction(double next) {return next>=1?new Snapshot(level,values,colors):new Snapshot(level,values,colors,previousValues,previousColors,next);}
        Snapshot displayed() {
            if(fraction>=1)return this;
            var b=new Long2ByteOpenHashMap();var c=new Long2IntOpenHashMap();
            for(long k:previousValues.keySet())if(light(k)>0)b.put(k,(byte)light(k));
            for(long k:values.keySet())if(light(k)>0)b.put(k,(byte)light(k));
            for(long k:previousColors.keySet())if(color(k)!=0)c.put(k,color(k));
            for(long k:colors.keySet())if(color(k)!=0)c.put(k,color(k));
            return new Snapshot(level,b,c);
        }
    }
    private static volatile Snapshot snapshot=new Snapshot(null,new Long2ByteOpenHashMap(),new Long2IntOpenHashMap());
    private static final LongOpenHashSet dirty=new LongOpenHashSet(),transitionSections=new LongOpenHashSet();
    private static long transitionTick; private static int transitionDuration=1;
    private static DynamicAtmosphereClientConfig.LightInterpolation interpolation=DynamicAtmosphereClientConfig.LightInterpolation.OFF;
    private static int flickerMode;
    private static volatile int nativeSkyDarken;
    private static boolean terrainColors;
    private static WorldIlluminationConfig.Mode worldMode;
    private static List<LightSourceIndex.Source> selected=List.of();
    private static long revision=-1;
    private static boolean complete, terrainEnabled;
    private static long ticks;
    private static int refreshCursor;

    /** Actual blend fraction used by the current presentation, also available to opt-in diagnostics. */
    public static double interpolationFraction() {return snapshot.fraction;}
    public static int light(Level level,BlockPos pos) {
        Snapshot current=snapshot;
        return level==current.level?current.light(pos.asLong()):0;
    }
    /** Packed RGB contributions for the shared client lighting path. Zero when absent. */
    public static int color(Level level,BlockPos pos) {
        Snapshot current=snapshot;return level==current.level?current.color(pos.asLong()):0;
    }
    public static boolean hasTerrainColor(net.minecraft.world.level.BlockAndTintGetter view) {
        Snapshot s=snapshot;return DynamicAtmosphereClientConfig.dynamicLightRendering()&&WorldIlluminationConfig.dynamicColorsEnabled()&&s.level!=null&&view.getLightEngine()==s.level.getLightEngine()&&(!s.colors.isEmpty()||!s.previousColors.isEmpty());
    }
    public static int nativeSkyDarken() {return nativeSkyDarken;}
    public static int terrainColor(net.minecraft.world.level.BlockAndTintGetter view,BlockPos pos) {
        Snapshot current=snapshot;
        if(!DynamicAtmosphereClientConfig.dynamicLightRendering() || current.level==null || view.getLightEngine()!=current.level.getLightEngine())return 0;
        return current.color(pos.asLong());
    }
    public static int packed(Level level,BlockPos pos,int original) {
        if(!DynamicAtmosphereClientConfig.dynamicLightRendering())return original;
        int block=(original>>4)&15, dynamic=light(level,pos);
        return dynamic<=block?original:(original&~0xf0)|(dynamic<<4);
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        Minecraft minecraft=Minecraft.getInstance(); ClientLevel level=minecraft.level;
        io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldIlluminationClient.setFogDemand(DynamicAtmosphereClientConfig.staticFogIlluminationEnabled());
        if(snapshot.level!=level) {
            snapshot=new Snapshot(level,new Long2ByteOpenHashMap(),new Long2IntOpenHashMap()); dirty.clear();transitionSections.clear();transitionTick=0; selected=List.of(); revision=-1; complete=false; terrainEnabled=false; ticks=0; refreshCursor=0;
        }
        if(level==null||minecraft.player==null)return;
        BlockPos eye= minecraft.gameRenderer.getMainCamera().isInitialized()?minecraft.gameRenderer.getMainCamera().getBlockPosition():minecraft.player.blockPosition();
        var index=DynamicIllumination.index(level);
        int interval=DynamicAtmosphereClientConfig.dynamicLightInterval(); long tick=++ticks;
        boolean terrain=DynamicAtmosphereClientConfig.dynamicLightRendering();
        var nextInterpolation=DynamicAtmosphereClientConfig.dynamicLightInterpolation();
        int nextFlicker=DynamicAtmosphereClientConfig.lightFlicker().ordinal();
        boolean styleChanged=interpolation!=nextInterpolation||flickerMode!=nextFlicker;
        interpolation=nextInterpolation;flickerMode=nextFlicker;
        if(snapshot.fraction<1||!transitionSections.isEmpty()) {
            double f=interpolation==DynamicAtmosphereClientConfig.LightInterpolation.OFF?1:(tick-transitionTick)/(double)transitionDuration;
            snapshot=snapshot.fraction(Math.min(1,f));
            if(terrain)dirty.addAll(transitionSections);
            if(snapshot.fraction>=1)transitionSections.clear();
        }
        boolean fog=DynamicAtmosphereClientConfig.dynamicAtmosphereIllumination()!=DynamicAtmosphereClientConfig.AtmosphereIllumination.OFF;
        boolean enabled=(terrain||fog) && DynamicAtmosphereServerConfig.dynamicLightsEnabled();
        boolean colors=WorldIlluminationConfig.dynamicColorsEnabled();var mode=WorldIlluminationConfig.mode();int darken=level.getSkyDarken();
        if(terrainEnabled!=terrain||terrainColors!=colors||worldMode!=mode||nativeSkyDarken!=darken) {
            for(long key:snapshot.values.keySet())changed(key);for(long key:snapshot.previousValues.keySet())changed(key);
            terrainEnabled=terrain;terrainColors=colors;worldMode=mode;nativeSkyDarken=darken;
        }
        if (styleChanged||revision!=index.fieldRevision() || IlluminationVisualPolicy.updateDue(tick,interval) || !enabled && !selected.isEmpty()) {
            int range=DynamicAtmosphereClientConfig.dynamicLightDistance(); int limit=DynamicAtmosphereClientConfig.dynamicLightSourceLimit();
            boolean throttle=DynamicAtmosphereClientConfig.dynamicLightThrottle();
            index.visualPropagation(DynamicAtmosphereClientConfig.dynamicLightPropagation().ordinal());
            List<LightSourceIndex.Source> nearest=enabled?index.nearest(eye,range,limit):List.of();
            java.util.function.Predicate<LightSourceIndex.Source> mayBuild=s->IlluminationVisualPolicy.mayBuild(tick,interval,s.block().distManhattan(eye),range,throttle);
            // With caching disabled, refresh a bounded number of *already available* fields, fairly,
            // without invalidating live presentation or delaying a moving/new source's first field.
            if(!DynamicAtmosphereClientConfig.dynamicLightStationaryCache() && !nearest.isEmpty() && index.ready(nearest)) {
                for(int i=0;i<nearest.size();i++) {
                    refreshCursor=Math.floorMod(refreshCursor,nearest.size());var source=nearest.get(refreshCursor++);
                    if(mayBuild.test(source) && !index.refresh(level,source))break;
                }
            }
            long nextRevision=index.fieldRevision();
            boolean flameAnimation=flickerMode>0&&nearest.stream().anyMatch(LightSourceIndex.Source::flame);
            if(styleChanged||revision!=nextRevision || !selected.equals(nearest) || !complete || flameAnimation) {
                var merged=index.merged(level,nearest,mayBuild,source->source.flame()?VisualLightMath.flicker(flickerMode,source.pos(),tick):1);
                var next=merged.brightness();var nextColors=merged.colors();
                var old=snapshot.displayed();
                boolean blend=interpolation!=DynamicAtmosphereClientConfig.LightInterpolation.OFF&&revision==nextRevision&&enabled&&!nearest.isEmpty()&&!styleChanged;
                transitionSections.clear();
                if(terrain) {
                    // Invalidation also dirties target cells still visible in a compiled mesh but
                    // not yet represented in the currently displayed interpolation fraction.
                    for(var e:old.values.long2ByteEntrySet())if(e.getByteValue()!=next.get(e.getLongKey()))changed(e.getLongKey());
                    for(var e:next.long2ByteEntrySet())if(!old.values.containsKey(e.getLongKey()))changed(e.getLongKey());
                    for(var e:old.colors.long2IntEntrySet())if(e.getIntValue()!=nextColors.get(e.getLongKey()))changed(e.getLongKey());
                    for(var e:nextColors.long2IntEntrySet())if(!old.colors.containsKey(e.getLongKey()))changed(e.getLongKey());
                    if(!blend)for(long k:snapshot.values.keySet())changed(k);
                }
                boolean different=!old.values.equals(next)||!old.colors.equals(nextColors);
                if(blend&&different) {
                    transitionTick=tick;transitionDuration=interval;
                    snapshot=new Snapshot(level,next,nextColors,old.values,old.colors,0);
                } else {snapshot=new Snapshot(level,next,nextColors);transitionSections.clear();}
                revision=nextRevision;selected=List.copyOf(nearest);complete=index.ready(nearest);
            }
        }
        // Pending changed sections are dirtied by distance to the camera rather than rebuilding all terrain.
        if(!dirty.isEmpty()) {
            var area=io.github.brooswitminecraft.dynamicatmosphere.client.lighting.ResidentTerrainSection.area(minecraft);
            if(area==null)return;
            // ViewArea uses modulo indices; only the exact resident origin may be rebuilt.
            dirty.removeIf(key->!io.github.brooswitminecraft.dynamicatmosphere.client.lighting.ResidentTerrainSection.contains(
                area,level,SectionPos.x(key),SectionPos.y(key),SectionPos.z(key)));
            Long[] chosen=dirty.stream().toArray(Long[]::new);
            Arrays.sort(chosen,Comparator.comparingInt(key->SectionPos.of(key).center().distManhattan(eye)));
            // Rare backlog overflow flags excess sections for vanilla's own bounded build scheduler;
            // never discard visible stale light, never grow this queue unbounded.
            int advance=Math.max(DIRTY_PER_TICK,chosen.length-MAX_PENDING);
            for(int i=0;i<Math.min(advance,chosen.length);i++) {
                long key=chosen[i];dirty.remove(key);minecraft.levelRenderer.setSectionDirty(SectionPos.x(key),SectionPos.y(key),SectionPos.z(key));
            }
        }
    }
    @SubscribeEvent public static void frame(RenderFrameEvent.Pre event) {
        if(interpolation!=DynamicAtmosphereClientConfig.LightInterpolation.PER_FRAME)return;
        Snapshot s=snapshot;if(s.fraction>=1)return;
        double f=(ticks-transitionTick+event.getPartialTick().getGameTimeDeltaPartialTick(false))/transitionDuration;
        snapshot=s.fraction(Math.max(s.fraction,Math.min(1,f)));
    }
    private static void changed(long key) {
        BlockPos p=BlockPos.of(key);int x=SectionPos.blockToSectionCoord(p.getX()),y=SectionPos.blockToSectionCoord(p.getY()),z=SectionPos.blockToSectionCoord(p.getZ());
        // Boundary vertices can sample the neighbouring section. Include edge/corner neighbours whose samples actually changed.
        int loX=(p.getX()&15)==0?-1:0, hiX=(p.getX()&15)==15?1:0;
        int loY=(p.getY()&15)==0?-1:0, hiY=(p.getY()&15)==15?1:0;
        int loZ=(p.getZ()&15)==0?-1:0, hiZ=(p.getZ()&15)==15?1:0;
        for(int dx=loX;dx<=hiX;dx++)for(int dy=loY;dy<=hiY;dy++)for(int dz=loZ;dz<=hiZ;dz++){long s=SectionPos.asLong(x+dx,y+dy,z+dz);dirty.add(s);transitionSections.add(s);}
    }
    private DynamicIlluminationClient() {}
}
