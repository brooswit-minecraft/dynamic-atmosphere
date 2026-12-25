package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereServerConfig;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.DynamicIllumination;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.LightSourceIndex;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.IlluminationVisualPolicy;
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
    private record Snapshot(ClientLevel level,Long2ByteOpenHashMap values,Long2IntOpenHashMap colors) {}
    private static volatile Snapshot snapshot=new Snapshot(null,new Long2ByteOpenHashMap(),new Long2IntOpenHashMap());
    private static final LongOpenHashSet dirty=new LongOpenHashSet();
    private static List<LightSourceIndex.Source> selected=List.of();
    private static long revision=-1;
    private static boolean complete, terrainEnabled;
    private static long ticks;
    private static int refreshCursor;

    public static int light(Level level,BlockPos pos) {
        Snapshot current=snapshot;
        return level==current.level?current.values.get(pos.asLong()):0;
    }
    /** Packed RGB contributions for the shared client lighting path. Zero when absent. */
    public static int color(Level level,BlockPos pos) {
        Snapshot current=snapshot;return level==current.level?current.colors.get(pos.asLong()):0;
    }
    public static int terrainColor(net.minecraft.world.level.BlockAndTintGetter view,BlockPos pos) {
        Snapshot current=snapshot;
        if(!DynamicAtmosphereClientConfig.dynamicLightRendering() || current.level==null || view.getLightEngine()!=current.level.getLightEngine())return 0;
        return current.colors.get(pos.asLong());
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
            snapshot=new Snapshot(level,new Long2ByteOpenHashMap(),new Long2IntOpenHashMap()); dirty.clear(); selected=List.of(); revision=-1; complete=false; terrainEnabled=false; ticks=0; refreshCursor=0;
        }
        if(level==null||minecraft.player==null)return;
        BlockPos eye= minecraft.gameRenderer.getMainCamera().isInitialized()?minecraft.gameRenderer.getMainCamera().getBlockPosition():minecraft.player.blockPosition();
        var index=DynamicIllumination.index(level);
        int interval=DynamicAtmosphereClientConfig.dynamicLightInterval(); long tick=++ticks;
        boolean terrain=DynamicAtmosphereClientConfig.dynamicLightRendering();
        boolean fog=DynamicAtmosphereClientConfig.dynamicAtmosphereIllumination()!=DynamicAtmosphereClientConfig.AtmosphereIllumination.OFF;
        boolean enabled=(terrain||fog) && DynamicAtmosphereServerConfig.dynamicLightsEnabled();
        if(terrainEnabled!=terrain) {
            for(long key:snapshot.values.keySet())changed(key);
            terrainEnabled=terrain;
        }
        if (revision<0 || IlluminationVisualPolicy.updateDue(tick,interval) || !enabled && !selected.isEmpty()) {
            int range=DynamicAtmosphereClientConfig.dynamicLightDistance(); int limit=DynamicAtmosphereClientConfig.dynamicLightSourceLimit();
            boolean throttle=DynamicAtmosphereClientConfig.dynamicLightThrottle();
            index.visualPropagation(DynamicAtmosphereClientConfig.dynamicLightPropagation()==DynamicAtmosphereClientConfig.DynamicPropagation.OBSTRUCTION_AWARE);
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
            if(revision!=nextRevision || !selected.equals(nearest) || !complete) {
                var merged=index.merged(level,nearest,mayBuild);var next=merged.brightness();var nextColors=merged.colors();
                var before=snapshot.values;var beforeColors=snapshot.colors;
                if(terrain) {
                for(var e:before.long2ByteEntrySet())if(e.getByteValue()!=next.get(e.getLongKey()))changed(e.getLongKey());
                for(var e:next.long2ByteEntrySet())if(!before.containsKey(e.getLongKey()))changed(e.getLongKey());
                for(var e:beforeColors.long2IntEntrySet())if(e.getIntValue()!=nextColors.get(e.getLongKey()))changed(e.getLongKey());
                for(var e:nextColors.long2IntEntrySet())if(!beforeColors.containsKey(e.getLongKey()))changed(e.getLongKey());
                }
                snapshot=new Snapshot(level,next,nextColors); revision=nextRevision; selected=List.copyOf(nearest);complete=index.ready(nearest);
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
    private static void changed(long key) {
        BlockPos p=BlockPos.of(key);int x=SectionPos.blockToSectionCoord(p.getX()),y=SectionPos.blockToSectionCoord(p.getY()),z=SectionPos.blockToSectionCoord(p.getZ());
        // Boundary vertices can sample the neighbouring section. Include edge/corner neighbours whose samples actually changed.
        int loX=(p.getX()&15)==0?-1:0, hiX=(p.getX()&15)==15?1:0;
        int loY=(p.getY()&15)==0?-1:0, hiY=(p.getY()&15)==15?1:0;
        int loZ=(p.getZ()&15)==0?-1:0, hiZ=(p.getZ()&15)==15?1:0;
        for(int dx=loX;dx<=hiX;dx++)for(int dy=loY;dy<=hiY;dy++)for(int dz=loZ;dz<=hiZ;dz++)dirty.add(SectionPos.asLong(x+dx,y+dy,z+dz));
    }
    private DynamicIlluminationClient() {}
}
