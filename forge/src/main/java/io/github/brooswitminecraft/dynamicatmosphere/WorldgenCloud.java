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
                     int baseY, int variation, int scale, int scaleZ, double threshold, int amount, int layers, Shape shape) {
    enum Shape { LEGACY, STRATUS, BILLOWS, STREAK }
    static WorldgenCloud parse(ResourceLocation id, JsonObject json) {
        String tag = GsonHelper.getAsString(json, "biome", "");
        if (!tag.isEmpty() && !tag.startsWith("#")) throw new IllegalArgumentException("Expected biome tag");
        int scale = AtmospherePack.integer(json,"scale_blocks",112,16,4096);
        return new WorldgenCloud(id, ResourceLocation.parse(GsonHelper.getAsString(json, "material")).toString(),
            ResourceLocation.parse(GsonHelper.getAsString(json, "dimension")),
            tag.isEmpty() ? null : TagKey.create(Registries.BIOME, ResourceLocation.parse(tag.substring(1))),
            AtmospherePack.integer(json,"base_y",144,-2048,2047), AtmospherePack.integer(json,"height_variation",16,0,256),
            scale, AtmospherePack.integer(json,"scale_z_blocks",scale,16,4096), AtmospherePack.decimal(json,"threshold",.5,0,1),
            AtmospherePack.integer(json,"amount",307,1,AtmosphereGrid.MAX_STORED_AMOUNT),
            AtmospherePack.integer(json,"layers",2,1,8), Shape.valueOf(GsonHelper.getAsString(json,"shape","legacy").toUpperCase(java.util.Locale.ROOT)));
    }

    private static double lattice(long seed, int x, int z) {
        long h = seed + x * 0x9e3779b97f4a7c15L + z * 0x632be59bd9b4e019L;
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        return ((h ^ (h >>> 31)) >>> 11) * 0x1.0p-53;
    }

    static double noise(long seed, int x, int z, int scale) {
        return noise(seed,x,z,scale,scale);
    }

    static double noise(long seed, int x, int z, int scaleX, int scaleZ) {
        int i = Math.floorDiv(x,scaleX), j = Math.floorDiv(z,scaleZ);
        double u = Math.floorMod(x,scaleX) / (double)scaleX, v = Math.floorMod(z,scaleZ) / (double)scaleZ;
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

    int seedCost() { return (16/STEP)*(16/STEP)*(layers+1); }

    private record Column(int x, int z, int surface, int bottom, int thickness, double strength) {
        BlockPos airAt(ServerLevel level, LevelChunk chunk, int layer) {
            var pos = new BlockPos(x,bottom+layer*STEP,z);
            return pos.getY() > surface+STEP && level.isInWorldBounds(pos) && chunk.getBlockState(pos).isAir() ? pos : null;
        }
    }

    private Column column(ServerLevel level, LevelChunk chunk, long salt, int x, int z) {
        double field = field(salt,x,z);
        if (field <= threshold) return null;
        int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        if (biome != null && !level.getBiome(new BlockPos(x,surface,z)).is(biome)) return null;
        double strength = strength(field);
        int bottom = baseY + (int)Math.round((2*noise(salt+1,x,z,scale,scaleZ)-1)*variation);
        return new Column(x,z,surface,bottom,(int)Math.ceil(strength*layers),strength);
    }

    double field(long salt, int x, int z) {
        int sx=scale, sz=scaleZ;
        if (shape == Shape.STREAK && (salt & 1L) != 0) { sx=scaleZ; sz=scale; }
        double coarse=noise(salt,x,z,sx,sz), detail=noise(~salt,x,z,Math.max(1,sx/3),Math.max(1,sz/3));
        return switch (shape) {
            case LEGACY -> .75*coarse + .25*detail;
            case STRATUS -> .8*coarse + .2*detail;
            case BILLOWS -> .58*coarse + .29*detail + .13*noise(salt+9,x,z,Math.max(16,sx/8),Math.max(16,sz/8));
            case STREAK -> .8*coarse + .2*noise(~salt,x,z,Math.max(1,sx/4),Math.max(1,sz/4));
        };
    }
    double strength(double field) { return Math.clamp((field-threshold)/(shape==Shape.LEGACY?.25:.20),0,1); }
    int thickness(double field) { return (int)Math.ceil(strength(field)*layers); }
    double verticalAmount(int layer, int thickness) {
        return shape == Shape.LEGACY ? 1-.35*layer/layers : .25+.75*Math.sin(Math.PI*(layer+.5)/thickness);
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
                int units = Math.max(1,(int)Math.round(amount*column.strength()*verticalAmount(layer,column.thickness())));
                runtime.emitPack(level,pos,material,units);
            }
        }
    }
}
