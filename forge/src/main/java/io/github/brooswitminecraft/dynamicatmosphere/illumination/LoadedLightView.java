package io.github.brooswitminecraft.dynamicatmosphere.illumination;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;

/** Read-only block/shape context: never request a chunk or promote a pending block entity.
 * Server hasChunk/isLoaded only describes a visible holder's ticket level, not a completed
 * FULL chunk. Direct getChunkNow and chunk reads avoid getChunk(...,create=true) tickets. */
public final class LoadedLightView implements BlockGetter {
    private final Level level;
    private final Long2ObjectOpenHashMap<LevelChunk> chunks=new Long2ObjectOpenHashMap<>();
    private final LongOpenHashSet missing=new LongOpenHashSet();
    public LoadedLightView(Level level) {this.level=level;}
    public static LevelChunk chunkNow(Level level,BlockPos p) {
        if(level.isOutsideBuildHeight(p)||!level.isLoaded(p))return null;
        var c=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
        return c!=null&&c.getFullStatus().isOrAfter(net.minecraft.server.level.FullChunkStatus.FULL)?c:null;
    }
    private LevelChunk chunk(BlockPos p) {
        if(level.isOutsideBuildHeight(p))return null;
        long key=ChunkPos.asLong(p.getX()>>4,p.getZ()>>4);
        LevelChunk result=chunks.get(key);
        if(result!=null||missing.contains(key))return result;
        result=chunkNow(level,p);
        if(result==null)missing.add(key);else chunks.put(key,result);
        return result;
    }
    public boolean loaded(BlockPos p) {return chunk(p)!=null;}
    @Override public BlockState getBlockState(BlockPos p) {
        var c=chunk(p);return c==null?Blocks.BEDROCK.defaultBlockState():c.getBlockState(p);
    }
    @Override public FluidState getFluidState(BlockPos p) {return getBlockState(p).getFluidState();}
    @Override public BlockEntity getBlockEntity(BlockPos p) {
        var c=chunk(p);if(c==null)return null;
        var entity=c.getBlockEntities().get(p);return entity==null||entity.isRemoved()?null:entity;
    }
    @Override public int getHeight() {return level.getHeight();}
    @Override public int getMinBuildHeight() {return level.getMinBuildHeight();}
}
