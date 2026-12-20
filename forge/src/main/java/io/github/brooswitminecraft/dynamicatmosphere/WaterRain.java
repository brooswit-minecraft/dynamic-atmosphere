package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** Local rain occupies the uninterrupted column of air beneath a rain-producing vapor cell. */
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
        if (next < 0) return false;
        int cloud = min+next*VaporRain.STEP;
        int top = Math.min(chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x & 15,z & 15),cloud);
        return RainColumn.reaches(column(chunk,x,z),pos.getY(),top,true);
    }

    /** Section-aware reads of one column of a loaded chunk. */
    public static RainColumn.Column column(LevelChunk chunk, int x, int z) {
        return new RainColumn.Column() {
            @Override public net.minecraft.world.level.block.state.BlockState stateAt(int y) {
                return chunk.getSection(chunk.getSectionIndex(y)).getBlockState(x & 15,y & 15,z & 15);
            }

            @Override public boolean emptySectionAt(int y) {
                return chunk.getSection(chunk.getSectionIndex(y)).hasOnlyAir();
            }
        };
    }
}
