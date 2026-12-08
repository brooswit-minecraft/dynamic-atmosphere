package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

record AtmosphereSpawn(Site site, Sky sky, ResourceLocation dimension, TagKey<Biome> biome,
                       Block support, TagKey<Block> supportTag, int minY, int maxY,
                       int minLight, int maxLight, int startTick, int endTick,
                       boolean rain, int nearbyLimit, int nearbyRadius) {
    enum Site { AIR, GROUND, WATER, LAVA_SURFACE }
    enum Sky { ANY, OPEN, COVERED }

    static AtmosphereSpawn parse(JsonObject json) {
        Site site = Site.valueOf(GsonHelper.getAsString(json,"spawn_site","air").toUpperCase(Locale.ROOT));
        Sky sky = Sky.valueOf(GsonHelper.getAsString(json,"sky","any").toUpperCase(Locale.ROOT));
        ResourceLocation dimension = json.has("dimension") ? ResourceLocation.parse(GsonHelper.getAsString(json,"dimension")) : null;
        TagKey<Biome> biome = null;
        if (json.has("biome")) {
            String selector = GsonHelper.getAsString(json,"biome");
            if (!selector.startsWith("#")) throw new IllegalArgumentException("Expected biome tag");
            biome = TagKey.create(Registries.BIOME,ResourceLocation.parse(selector.substring(1)));
        }
        Block support = null;
        TagKey<Block> tag = null;
        if (json.has("support_block")) {
            String selector = GsonHelper.getAsString(json,"support_block");
            if (selector.startsWith("#")) tag = TagKey.create(Registries.BLOCK, ResourceLocation.parse(selector.substring(1)));
            else {
                var id = ResourceLocation.parse(selector);
                if (!BuiltInRegistries.BLOCK.containsKey(id)) throw new IllegalArgumentException("Unknown support " + id);
                support = BuiltInRegistries.BLOCK.get(id);
            }
        }
        int lo = AtmospherePack.integer(json,"min_y",Integer.MIN_VALUE,Integer.MIN_VALUE,Integer.MAX_VALUE);
        int hi = AtmospherePack.integer(json,"max_y",Integer.MAX_VALUE,Integer.MIN_VALUE,Integer.MAX_VALUE);
        int dark = AtmospherePack.integer(json,"min_light",0,0,15), bright = AtmospherePack.integer(json,"max_light",15,0,15);
        if (lo > hi || dark > bright) throw new IllegalArgumentException("Inverted spawn bounds");
        return new AtmosphereSpawn(site,sky,dimension,biome,support,tag,lo,hi,dark,bright,
            AtmospherePack.integer(json,"start_day_tick",0,0,23999), AtmospherePack.integer(json,"end_day_tick",23999,0,23999),
            GsonHelper.getAsBoolean(json,"require_rain",false), AtmospherePack.integer(json,"nearby_limit",0,0,256),
            AtmospherePack.integer(json,"nearby_radius",24,1,128));
    }

    boolean timeMatches(long time) {
        int t = Math.floorMod(time,24000);
        return startTick <= endTick ? startTick <= t && t <= endTick : t >= startTick || t <= endTick;
    }

    boolean attempt(ServerLevel level, BlockPos origin, EntityType<?> type) {
        if (!level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
            || (!type.getCategory().isFriendly() && level.getDifficulty() == Difficulty.PEACEFUL)
            || (dimension != null && !dimension.equals(level.dimension().location()))
            || !timeMatches(level.dimensionType().fixedTime().orElse(level.getDayTime()))) return false;
        if (nearbyLimit > 0) {
            var area = new AABB(origin).expandTowards(3,3,3).inflate(nearbyRadius);
            if (level.getEntities((Entity)null,area,e -> e.getType() == type && e.isAlive()).size() >= nearbyLimit) return false;
        }
        int start = level.random.nextInt(64);
        for (int i = 0; i < 64; i++) {
            int index = (start+i) % 64;
            var pos = origin.offset(index%4,index/16,index/4%4);
            if (!level.isInWorldBounds(pos) || pos.getY() < minY || pos.getY() > maxY) continue;
            var box = type.getDimensions().makeBoundingBox(pos.getX()+0.5, pos.getY(), pos.getZ()+0.5);
            var min = BlockPos.containing(box.minX,box.minY,box.minZ);
            var max = BlockPos.containing(Math.nextDown(box.maxX),Math.nextDown(box.maxY),Math.nextDown(box.maxZ));
            if (!level.isInWorldBounds(max) || !level.hasChunksAt(min.offset(-1,-1,-1),max.offset(1,1,1))
                || !level.getWorldBorder().isWithinBounds(min) || !level.getWorldBorder().isWithinBounds(max)
                || !siteMatches(level,pos)) continue;
            if (sky != Sky.ANY && level.canSeeSky(pos) != (sky == Sky.OPEN)) continue;
            if (rain && !level.isRainingAt(pos)) continue;
            if (biome != null && !level.getBiome(pos).is(biome)) continue;
            int light = level.getMaxLocalRawBrightness(pos);
            if (light < minLight || light > maxLight || !level.noCollision(box)
                || !level.getEntities((Entity)null,box,e -> e.isAlive() && !e.isSpectator()).isEmpty()) continue;
            var entity = type.spawn(level,pos,MobSpawnType.EVENT);
            return entity != null && entity.isAddedToLevel();
        }
        return false;
    }

    private boolean siteMatches(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (site == Site.WATER ? !state.getFluidState().is(FluidTags.WATER) : !state.isAir()) return false;
        var below = level.getBlockState(pos.below());
        if (support != null && !below.is(support) || supportTag != null && !below.is(supportTag)) return false;
        return switch (site) {
            case AIR, WATER -> true;
            case GROUND -> below.isFaceSturdy(level,pos.below(),Direction.UP);
            case LAVA_SURFACE -> below.getFluidState().is(FluidTags.LAVA);
        };
    }
}
