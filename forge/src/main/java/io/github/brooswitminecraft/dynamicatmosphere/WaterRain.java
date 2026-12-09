package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** Local rain occupies the uninterrupted column of air immediately below liquid water. */
public final class WaterRain {
    private WaterRain() {}

    public static boolean at(Level level, BlockPos pos) {
        if (!level.isInWorldBounds(pos)) return false;
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4,pos.getZ() >> 4);
        return chunk != null && at(chunk,pos);
    }

    public static boolean at(LevelChunk chunk, BlockPos pos) {
        int x = pos.getX(), z = pos.getZ();
        int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x & 15,z & 15);
        if (pos.getY() >= top || !chunk.getBlockState(pos).isAir()) return false;
        for (int y=pos.getY()+1; y<=top; y++) {
            var section = chunk.getSection(chunk.getSectionIndex(y));
            if (section.hasOnlyAir()) {
                y |= 15;
                continue;
            }
            var state = section.getBlockState(x & 15,y & 15,z & 15);
            if (!state.isAir()) return state.is(Blocks.WATER);
        }
        return false;
    }
}
