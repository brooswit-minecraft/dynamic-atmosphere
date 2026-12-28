package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.fml.ModList;

/** A block change can trigger a physics neighbor-of-neighbor lookup; never start generation for it. */
final class LoadedWriteNeighborhood {
    @FunctionalInterface
    interface FullChunkReady { boolean test(int chunkX, int chunkZ); }

    static final int WRITE_RADIUS = 2;

    // This is an additional Sable compatibility requirement, not a change to vanilla write readiness.
    private static boolean needsPhysicsMargin() {
        var mods = ModList.get();
        return mods != null && mods.isLoaded("sable");
    }

    static boolean ready(ServerLevel level, BlockPos pos) {
        if (!needsPhysicsMargin()) return true;
        return level.isInWorldBounds(pos) && loadedAround(level, pos);
    }

    // Sable rebuilds every adjacent voxel's own neighbors on a block write (two blocks away).
    // A ticket or a visible holder alone does not mean its FULL future has completed.
    static boolean loadedAround(ServerLevel level, BlockPos pos) {
        if (!needsPhysicsMargin()) return true;
        if (!level.getServer().isSameThread()) return false;
        return allReady(pos.getX(), pos.getZ(), (cx, cz) -> chunkReady(level, cx, cz));
    }
    /**
     * Whether every block up to {@code radius} away can be read without waiting for a chunk. With or without Sable:
     * a chunk that only has its ticket answers yes to hasChunksAt, but reading a block in it generates it on the spot.
     */
    static boolean readable(ServerLevel level, BlockPos pos, int radius) {
        return level.getServer().isSameThread()
            && allReady(pos.getX(), pos.getZ(), radius, (cx, cz) -> chunkReady(level, cx, cz));
    }
    // The aligned four-block atmosphere cell fits in one Minecraft chunk.
    static boolean sourceReady(ServerLevel level, BlockPos origin) {
        return !needsPhysicsMargin()
            || level.getServer().isSameThread() && chunkReady(level, origin.getX() >> 4, origin.getZ() >> 4);
    }
    private static boolean chunkReady(ServerLevel level, int cx, int cz) {
        var holder=level.getChunkSource().chunkMap.getVisibleChunkIfPresent(ChunkPos.asLong(cx, cz));
        return holder != null && fullReady(holder.getFullChunkFuture());
    }
    static <T> boolean fullReady(CompletableFuture<ChunkResult<T>> future) {
        try {
            var result = future.getNow(null);
            return result != null && result.orElse(null) != null;
        } catch (CompletionException | CancellationException ex) { return false; }
    }
    static boolean allReady(int x, int z, FullChunkReady ready) {
        return allReady(x, z, WRITE_RADIUS, ready);
    }
    static boolean allReady(int x, int z, int radius, FullChunkReady ready) {
        for (int cx = (x - radius) >> 4; cx <= (x + radius) >> 4; cx++) {
            for (int cz = (z - radius) >> 4; cz <= (z + radius) >> 4; cz++) {
                if (!ready.test(cx, cz)) return false;
            }
        }
        return true;
    }
    private LoadedWriteNeighborhood() {}
}
