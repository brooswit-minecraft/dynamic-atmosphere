package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** World-space noise lets independently generated chunks share the same cloud banks. */
record WorldgenCloud(ResourceLocation id, String material, ResourceLocation dimension, TagKey<Biome> biome,
                     int baseY, int variation, int scale, double threshold, int amount, int layers) {
    static WorldgenCloud parse(ResourceLocation id, JsonObject json) {
        String tag = GsonHelper.getAsString(json, "biome", "");
        if (!tag.isEmpty() && !tag.startsWith("#")) throw new IllegalArgumentException("Expected biome tag");
        return new WorldgenCloud(id, ResourceLocation.parse(GsonHelper.getAsString(json, "material")).toString(),
            ResourceLocation.parse(GsonHelper.getAsString(json, "dimension")),
            tag.isEmpty() ? null : TagKey.create(Registries.BIOME, ResourceLocation.parse(tag.substring(1))),
            AtmospherePack.integer(json,"base_y",144,-2048,2047), AtmospherePack.integer(json,"height_variation",16,0,256),
            AtmospherePack.integer(json,"scale_blocks",112,16,4096), AtmospherePack.decimal(json,"threshold",.5,0,1),
            AtmospherePack.integer(json,"amount",600,1,AtmosphereGrid.MAX_STORED_AMOUNT),
            AtmospherePack.integer(json,"layers",2,1,8));
    }

    private static double lattice(long seed, int x, int z) {
        long h = seed + x * 0x9e3779b97f4a7c15L + z * 0x632be59bd9b4e019L;
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        return ((h ^ (h >>> 31)) >>> 11) * 0x1.0p-53;
    }

    static double noise(long seed, int x, int z, int scale) {
        int i = Math.floorDiv(x,scale), j = Math.floorDiv(z,scale);
        double u = Math.floorMod(x,scale) / (double)scale, v = Math.floorMod(z,scale) / (double)scale;
        u = u*u*(3-2*u);
        v = v*v*(3-2*v);
        double north = (1-u)*lattice(seed,i,j) + u*lattice(seed,i+1,j);
        double south = (1-u)*lattice(seed,i,j+1) + u*lattice(seed,i+1,j+1);
        return (1-v)*north + v*south;
    }

    void seed(ServerLevel level, LevelChunk chunk, ForgeAtmospherePrototype runtime) {
        if (!dimension.equals(level.dimension().location())) return;
        long salt = level.getSeed() ^ ((long) id.hashCode() * 0x9e3779b97f4a7c15L);
        int step = AtmosphereGridLayout.CELL_SIZE;
        for (int dx = step/2; dx < 16; dx += step) for (int dz = step/2; dz < 16; dz += step) {
            int x = chunk.getPos().getMinBlockX()+dx, z = chunk.getPos().getMinBlockZ()+dz;
            double field = .75*noise(salt,x,z,scale) + .25*noise(~salt,x,z,scale/3);
            if (field <= threshold) continue;
            int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, dx, dz);
            if (biome != null && !level.getBiome(new BlockPos(x,surface,z)).is(biome)) continue;
            double strength = Math.min(1,(field-threshold)/.25);
            int bottom = baseY + (int)Math.round((2*noise(salt+1,x,z,scale)-1)*variation);
            int thickness = (int)Math.ceil(strength*layers);
            for (int layer=0; layer<thickness; layer++) {
                var pos = new BlockPos(x,bottom+layer*step,z);
                if (pos.getY() <= surface+step || !level.isInWorldBounds(pos) || !chunk.getBlockState(pos).isAir()) continue;
                int units = Math.max(1,(int)Math.round(amount*strength*(1-.35*layer/layers)));
                runtime.emitPack(level,pos,material,units);
            }
        }
    }
}
