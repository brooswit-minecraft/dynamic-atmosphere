package io.github.brooswitminecraft.dynamicatmosphere.illumination;

import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereServerConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseTorchBlock;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import java.util.*;

/** Common entity tracking and strictly scoped gameplay brightness. No world light engine mutation. */
@EventBusSubscriber(modid=DynamicAtmosphereMod.MODID)
public final class DynamicIllumination {
    private static final Map<Level,LightSourceIndex> LEVELS=Collections.synchronizedMap(new IdentityHashMap<>());
    private static volatile String configured="";
    private static volatile Map<ResourceLocation,Integer> overrides=Map.of();
    private static volatile String configuredColors="";
    private static volatile Map<ResourceLocation,Integer> colors=Map.of();
    private static final ThreadLocal<Boolean> NATURAL_SPAWN=ThreadLocal.withInitial(()->false);

    public static LightSourceIndex index(Level level) { return LEVELS.computeIfAbsent(level,k->new LightSourceIndex()); }
    public static boolean spawning() { return NATURAL_SPAWN.get(); }
    public static boolean naturalSpawn(boolean active) { boolean previous=spawning(); NATURAL_SPAWN.set(active); return previous; }
    public static int gameplayLight(ServerLevel level,BlockPos pos) {
        if(!DynamicAtmosphereServerConfig.dynamicLightsEnabled())return 0;
        LightSourceIndex index=LEVELS.get(level);
        return index==null?0:index.light(level,pos);
    }
    public static int emission(ItemStack stack,boolean wet) {
        if(stack.isEmpty())return 0;
        var block=stack.getItem() instanceof BlockItem item?item.getBlock():null;
        if(wet && block instanceof BaseTorchBlock)return 0;
        String value=DynamicAtmosphereServerConfig.dynamicLightItems();
        if(!value.equals(configured)) {
            Map<ResourceLocation,Integer> next=new HashMap<>();
            for(String pair:value.split(",")) {
                String[] kv=pair.trim().split("=",-1);
                if(kv.length!=2)continue;
                ResourceLocation id=ResourceLocation.tryParse(kv[0].trim());
                try { int light=Integer.parseInt(kv[1].trim()); if(id!=null && light>=0 && light<=15)next.put(id,light); }
                catch(NumberFormatException ignored) {}
            }
            overrides=Map.copyOf(next);configured=value;
        }
        Integer custom=overrides.get(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        if(custom!=null)return custom;
        return block!=null && (block instanceof BaseTorchBlock || DynamicAtmosphereServerConfig.dynamicEmissiveBlocks())
            ?Math.min(15,block.defaultBlockState().getLightEmission()):0;
    }
    private static int tint(ItemStack stack) {
        if(stack.isEmpty())return DynamicLightColor.WHITE;
        String config=DynamicAtmosphereClientConfig.dynamicItemColors();
        if(!config.equals(configuredColors)) {
            Map<ResourceLocation,Integer> next=new HashMap<>();
            for(String pair:config.split(",")) {
                String[] kv=pair.trim().split("=",-1);if(kv.length!=2)continue;
                ResourceLocation id=ResourceLocation.tryParse(kv[0].trim());String rgb=kv[1].trim();
                if(rgb.startsWith("#"))rgb=rgb.substring(1);
                if(id!=null && rgb.matches("[0-9A-Fa-f]{6}"))next.put(id,Integer.parseInt(rgb,16));
            }
            colors=Map.copyOf(next);configuredColors=config;
        }
        var id=BuiltInRegistries.ITEM.getKey(stack.getItem());
        return colors.getOrDefault(id,id.toString().equals("dynamicterrain:layered_glowstone")?0xFFD09A:DynamicLightColor.WHITE);
    }
    /** Resolve live equipment/location/water using only resident chunks. Spawn queries can
     * validate a changed or removed source even before its next EntityTickEvent callback. */
    static LightSourceIndex.Source currentSource(Entity entity) {
        if(entity==null || (!(entity instanceof LivingEntity)&&!(entity instanceof ItemEntity)) ||
            !DynamicAtmosphereServerConfig.dynamicLightsEnabled() || entity.isRemoved() || !entity.isAlive())return null;
        Level level=entity.level();boolean item=entity instanceof ItemEntity;
        if(item?!DynamicAtmosphereServerConfig.dynamicDroppedLights():!DynamicAtmosphereServerConfig.dynamicHeldLights())return null;
        // Avoid any world reads for the overwhelmingly common empty/non-light item case.
        ItemStack main=item?((ItemEntity)entity).getItem():((LivingEntity)entity).getMainHandItem();
        ItemStack off=item?ItemStack.EMPTY:((LivingEntity)entity).getOffhandItem();
        int mainLight=emission(main,false),offLight=emission(off,false),brightness=Math.max(mainLight,offLight);
        if(brightness<=0)return null;
        BlockPos pos=BlockPos.containing(entity.getX(),item?entity.getY()+.15:entity.getEyeY()-.25,entity.getZ());
        var chunk=LoadedLightView.chunkNow(level,pos);
        if(chunk==null)return null;
        if(chunk.getBlockState(pos).getFluidState().is(FluidTags.WATER)) {
            mainLight=emission(main,true);offLight=emission(off,true);brightness=Math.max(mainLight,offLight);
        }
        if(brightness<=0)return null;
        int tint=level.isClientSide?DynamicLightColor.combinedTint(tint(main),mainLight,tint(off),offLight):DynamicLightColor.WHITE;
        boolean flame=level.isClientSide&&(mainLight==0||VisualLightMath.flame(BuiltInRegistries.ITEM.getKey(main.getItem()).toString()))&&(offLight==0||VisualLightMath.flame(BuiltInRegistries.ITEM.getKey(off.getItem()).toString()));
        return new LightSourceIndex.Source(pos.asLong(),brightness,tint,flame);
    }
    private static void update(Entity entity) {
        if(!(entity instanceof LivingEntity)&&!(entity instanceof ItemEntity))return;
        Level level=entity.level();var existing=LEVELS.get(level);
        var source=currentSource(entity);
        if(source!=null)index(level).update(entity.getId(),source);
        else if(existing!=null)existing.update(entity.getId(),null);
    }
    @SubscribeEvent public static void entityTick(EntityTickEvent.Post event) { update(event.getEntity()); }
    @SubscribeEvent public static void join(EntityJoinLevelEvent event) { update(event.getEntity()); }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) { var i=LEVELS.get(event.getLevel());if(i!=null)i.update(event.getEntity().getId(),null); }
    @SubscribeEvent public static void levelTick(LevelTickEvent.Pre event) {
        var index=LEVELS.get(event.getLevel()); if(index==null)return;
        if(!DynamicAtmosphereServerConfig.dynamicLightsEnabled())index.clear();
        index.beginTick(2);
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload event) { if(event.getLevel() instanceof Level l)LEVELS.remove(l); }
    @SubscribeEvent public static void chunkLoad(ChunkEvent.Load event) { invalidateChunk(event); }
    @SubscribeEvent public static void chunkUnload(ChunkEvent.Unload event) { invalidateChunk(event); }
    private static void invalidateChunk(ChunkEvent event) {
        if(event.getLevel() instanceof Level l) {var i=LEVELS.get(l);if(i!=null)i.invalidateChunk(event.getChunk().getPos().x,event.getChunk().getPos().z);}
    }
    public static void blockChanged(Level level,BlockPos pos,net.minecraft.world.level.block.state.BlockState previous,net.minecraft.world.level.block.state.BlockState next) {
        var i=LEVELS.get(level);
        if(i!=null && i.cachedNear(pos) && ((i.detailed()&&previous!=next)||net.minecraft.world.level.lighting.LightEngine.hasDifferentLightProperties(new LoadedLightView(level),pos,previous,next)))i.invalidate(pos);
    }
    private DynamicIllumination() {}
}
