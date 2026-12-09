package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** Local rain occupies the uninterrupted column of air beneath water or a rain-producing vapor cell. */
public final class WaterRain {
    private WaterRain() {}

    public static boolean at(Level level, BlockPos pos) {
        if (!level.isInWorldBounds(pos)) return false;
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4,pos.getZ() >> 4);
        return chunk != null && at(chunk,pos);
    }

    public static java.util.BitSet cloudLayers(LevelChunk chunk, int x, int z) {
        return VaporRain.layers(chunk.getLevel(),x,z);
    }

    public static boolean at(LevelChunk chunk, BlockPos pos) {
        int x = pos.getX(), z = pos.getZ();
        if (!chunk.getBlockState(pos).isAir()) return false;
        int min = chunk.getMinBuildHeight();
        var layers = VaporRain.layers(chunk.getLevel(),x,z);
        int next = layers.nextSetBit((pos.getY()-min)/VaporRain.STEP+1);
        int cloud = next < 0 ? Integer.MAX_VALUE : min+next*VaporRain.STEP;
        int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x & 15,z & 15);
        top = Math.min(top,cloud);
        for (int y=pos.getY()+1; y<=top; y++) {
            var section = chunk.getSection(chunk.getSectionIndex(y));
            if (section.hasOnlyAir()) {
                y |= 15;
                continue;
            }
            var state = section.getBlockState(x & 15,y & 15,z & 15);
            if (!state.isAir()) return state.is(Blocks.WATER);
        }
        return next >= 0;
    }
}
