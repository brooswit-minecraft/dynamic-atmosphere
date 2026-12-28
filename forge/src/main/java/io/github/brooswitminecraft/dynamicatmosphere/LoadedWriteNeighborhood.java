package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/** A block change can trigger a physics neighbor-of-neighbor lookup; never start generation for it. */
final class LoadedWriteNeighborhood {
    @FunctionalInterface
    interface FullChunkReady { boolean test(int chunkX, int chunkZ); }

    static boolean ready(ServerLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos) && loadedAround(level, pos);
    }

    // Sable rebuilds every adjacent voxel's own neighbors on a block write (two blocks away).
    // A ticket or a visible holder alone does not mean its FULL future has completed.
    static boolean loadedAround(ServerLevel level, BlockPos pos) {
        if (!level.getServer().isSameThread()) return false;
        return allReady(pos.getX(), pos.getZ(), (cx, cz) -> chunkReady(level, cx, cz));
    }
    // The aligned four-block atmosphere cell fits in one Minecraft chunk.
    static boolean sourceReady(ServerLevel level, BlockPos origin) {
        return level.getServer().isSameThread() && chunkReady(level, origin.getX() >> 4, origin.getZ() >> 4);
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
        for (int cx = (x - 2) >> 4; cx <= (x + 2) >> 4; cx++) {
            for (int cz = (z - 2) >> 4; cz <= (z + 2) >> 4; cz++) {
                if (!ready.test(cx, cz)) return false;
            }
        }
        return true;
    }
    private LoadedWriteNeighborhood() {}
}
