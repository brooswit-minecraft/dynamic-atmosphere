package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** Loaded-only thermal inputs; cached by ThermalField independently of structural capacity facts. */
final class ForgeThermalTerrain {
    private ForgeThermalTerrain() {}
    static int source(BlockState state) {
        if (state.getFluidState().is(FluidTags.LAVA)) return 1;
        if (state.is(Blocks.ICE)||state.is(Blocks.PACKED_ICE)||state.is(Blocks.BLUE_ICE)
            ||state.is(Blocks.FROSTED_ICE)||state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.POWDER_SNOW)) return -1;
        return 0;
    }
    static ThermalField.Facts scan(ServerLevel level, LevelChunk chunk, int cx, int cy, int cz, int volume) {
        int size = AtmosphereGridLayout.CELL_SIZE;
        var center = new BlockPos(cx*size+size/2,cy*size+size/2,cz*size+size/2);
        var climate = chunk.getNoiseBiome(QuartPos.fromBlock(center.getX()),QuartPos.fromBlock(center.getY()),
            QuartPos.fromBlock(center.getZ())).value().getModifiedClimateSettings();
        // Stable biome modifier and vanilla altitude lapse; no day/night contribution to sheltered cells.
        double baseline = ThermalField.altitudeBaseline(climate.temperatureModifier().modifyTemperature(center,climate.temperature()),center.getY());
        int lava=0, ice=0, sky=0;
        var pos = new BlockPos.MutableBlockPos();
        // Own cell plus its one-block face shell: solid ice/lava at a free cell's boundary can exchange heat.
        for (int y=-1;y<=size;y++) for (int z=-1;z<=size;z++) for (int x=-1;x<=size;x++) {
            int outside=(x<0||x>=size?1:0)+(y<0||y>=size?1:0)+(z<0||z>=size?1:0);
            if (outside>1) continue;
            pos.set(cx*size+x,cy*size+y,cz*size+z);
            if (!level.isInWorldBounds(pos)) continue;
            LevelChunk source = (pos.getX()>>4)==chunk.getPos().x && (pos.getZ()>>4)==chunk.getPos().z
                ? chunk : level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            if (source==null) continue;
            var state=source.getBlockState(pos);
            int reservoir=source(state);
            if (reservoir>0) lava++;
            if (reservoir<0) ice++;
            if (outside==0 && level.dimensionType().hasSkyLight() && ForgeCapacityBlockClassifier.isEmptySpace(state)
                && pos.getY()>chunk.getHeight(Heightmap.Types.MOTION_BLOCKING,pos.getX()&15,pos.getZ()&15)) sky++;
        }
        return new ThermalField.Facts(baseline,Math.min(1.,(double)sky/volume),lava,ice);
    }
}
