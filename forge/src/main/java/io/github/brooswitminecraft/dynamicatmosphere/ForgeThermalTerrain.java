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
        if(state.isAir())return 0;
        var fluid=state.getFluidState();
        if(!fluid.isEmpty()&&fluid.is(FluidTags.LAVA))return 1;
        var block=state.getBlock();
        if(block==Blocks.ICE||block==Blocks.PACKED_ICE||block==Blocks.BLUE_ICE
            ||block==Blocks.FROSTED_ICE||block==Blocks.SNOW_BLOCK||block==Blocks.POWDER_SNOW)return -1;
        return 0;
    }

    static ThermalField.Facts scan(ServerLevel level,LevelChunk chunk,int cx,int cy,int cz,int volume) {
        int size=AtmosphereGridLayout.CELL_SIZE, x0=cx*size,y0=cy*size,z0=cz*size;
        var center=new BlockPos(x0+size/2,y0+size/2,z0+size/2);
        var climate=chunk.getNoiseBiome(QuartPos.fromBlock(center.getX()),QuartPos.fromBlock(center.getY()),
            QuartPos.fromBlock(center.getZ())).value().getModifiedClimateSettings();
        double baseline=ThermalField.altitudeBaseline(climate.temperatureModifier().modifyTemperature(center,climate.temperature()),center.getY());
        int lava=0,ice=0,sky=0;
        boolean skylight=level.dimensionType().hasSkyLight();
        var pos=new BlockPos.MutableBlockPos();
        // Own cell is entirely in this known chunk. Heightmap is queried once per column, not per block.
        for(int x=0;x<size;x++)for(int z=0;z<size;z++) {
            int height=skylight?chunk.getHeight(Heightmap.Types.MOTION_BLOCKING,(x0+x)&15,(z0+z)&15):Integer.MAX_VALUE;
            for(int y=0;y<size;y++){
                pos.set(x0+x,y0+y,z0+z);
                if(!level.isInWorldBounds(pos))continue;
                var state=chunk.getBlockState(pos);
                int reservoir=source(state);
                if(reservoir>0)lava++;else if(reservoir<0)ice++;
                if(skylight&&pos.getY()>height&&ForgeCapacityBlockClassifier.isEmptySpace(state))sky++;
            }
        }
        // Six face shells, no corners. Each face is contained in one chunk; obtain its handle once.
        for(int[] d:ThermalField.FACES){
            int faceX=x0+(d[0]<0?-1:d[0]>0?size:0);
            int faceY=y0+(d[1]<0?-1:d[1]>0?size:0);
            int faceZ=z0+(d[2]<0?-1:d[2]>0?size:0);
            int chunkX=faceX>>4,chunkZ=faceZ>>4;
            LevelChunk sourceChunk=chunkX==chunk.getPos().x&&chunkZ==chunk.getPos().z
                ?chunk:level.getChunkSource().getChunkNow(chunkX,chunkZ);
            if(sourceChunk==null)continue;
            for(int u=0;u<size;u++)for(int v=0;v<size;v++){
                int x=faceX+(d[0]==0?u:0);
                int y=faceY+(d[1]==0?(d[0]==0?v:u):0);
                int z=faceZ+(d[2]==0?v:0);
                pos.set(x,y,z);
                if(!level.isInWorldBounds(pos))continue;
                int reservoir=source(sourceChunk.getBlockState(pos));
                if(reservoir>0)lava++;else if(reservoir<0)ice++;
            }
        }
        return new ThermalField.Facts(baseline,Math.min(1.,(double)sky/volume),lava,ice);
    }
}
