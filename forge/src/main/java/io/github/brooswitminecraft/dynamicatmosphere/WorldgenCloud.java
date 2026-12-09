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

    private static final int STEP = AtmosphereGridLayout.CELL_SIZE;

    static int columnCenter(int coordinate) {
        return Math.floorDiv(coordinate, STEP)*STEP + STEP/2;
    }

    private long salt(ServerLevel level) {
        return level.getSeed() ^ ((long) id.hashCode() * 0x9e3779b97f4a7c15L);
    }

    private record Column(int x, int z, int surface, int bottom, int thickness, double strength) {
        BlockPos airAt(ServerLevel level, LevelChunk chunk, int layer) {
            var pos = new BlockPos(x,bottom+layer*STEP,z);
            return pos.getY() > surface+STEP && level.isInWorldBounds(pos) && chunk.getBlockState(pos).isAir() ? pos : null;
        }
    }

    private Column column(ServerLevel level, LevelChunk chunk, long salt, int x, int z) {
        double field = .75*noise(salt,x,z,scale) + .25*noise(~salt,x,z,scale/3);
        if (field <= threshold) return null;
        int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        if (biome != null && !level.getBiome(new BlockPos(x,surface,z)).is(biome)) return null;
        double strength = Math.min(1,(field-threshold)/.25);
        int bottom = baseY + (int)Math.round((2*noise(salt+1,x,z,scale)-1)*variation);
        return new Column(x,z,surface,bottom,(int)Math.ceil(strength*layers),strength);
    }

    BlockPos destination(ServerLevel level, LevelChunk chunk, BlockPos source) {
        if (!dimension.equals(level.dimension().location())) return null;
        var column = column(level,chunk,salt(level),columnCenter(source.getX()),columnCenter(source.getZ()));
        if (column == null) return null;
        BlockPos selected = null;
        int eligible = 0;
        for (int layer=0; layer<column.thickness(); layer++) {
            var pos = column.airAt(level,chunk,layer);
            if (pos != null && pos.getY() > source.getY() && level.random.nextInt(++eligible) == 0) selected = pos;
        }
        return selected;
    }

    void seed(ServerLevel level, LevelChunk chunk, ForgeAtmospherePrototype runtime) {
        if (!dimension.equals(level.dimension().location())) return;
        long salt = salt(level);
        for (int dx = STEP/2; dx < 16; dx += STEP) for (int dz = STEP/2; dz < 16; dz += STEP) {
            var column = column(level,chunk,salt,chunk.getPos().getMinBlockX()+dx,chunk.getPos().getMinBlockZ()+dz);
            if (column == null) continue;
            for (int layer=0; layer<column.thickness(); layer++) {
                var pos = column.airAt(level,chunk,layer);
                if (pos == null) continue;
                int units = Math.max(1,(int)Math.round(amount*column.strength()*(1-.35*layer/layers)));
                runtime.emitPack(level,pos,material,units);
            }
        }
    }
}
