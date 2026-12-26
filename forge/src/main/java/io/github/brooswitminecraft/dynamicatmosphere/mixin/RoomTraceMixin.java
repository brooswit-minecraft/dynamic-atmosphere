package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Throwaway: names whoever asks for a chunk in the test area that is not loaded. */
@Mixin(ServerChunkCache.class)
abstract class RoomTraceMixin {
    @Shadow @Final public ServerLevel level;
    @Unique private static final ConcurrentHashMap<String, AtomicInteger> ROOM$SEEN = new ConcurrentHashMap<>();

    @Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", at = @At("HEAD"))
    private void room$trace(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<ChunkAccess> callback) {
        if (!load || x < 8 || x > 18 || z < 2 || z > 18 || level.dimension() != Level.OVERWORLD) return;
        if (((ServerChunkCache) (Object) this).getChunkNow(x, z) != null) return;
        var out = new StringBuilder();
        int frames = 0;
        for (var frame : Thread.currentThread().getStackTrace()) {
            if (frame.getClassName().startsWith("net.neoforged.bus") || frame.getMethodName().contains("room$trace") || frame.getMethodName().equals("getStackTrace")) continue;
            if (frames++ == 22) break;
            out.append(" < ").append(frame.getClassName().replaceAll(".*[.]", "")).append('.').append(frame.getMethodName()).append(':').append(frame.getLineNumber());
        }
        int count = ROOM$SEEN.computeIfAbsent(out.toString(), key -> new AtomicInteger()).incrementAndGet();
        if (count <= 3 || count % 100 == 0)
            com.mojang.logging.LogUtils.getLogger().info("TRACE asks [" + x + ", " + z + "] " + status + " time " + count + " tick " + level.getGameTime() + out);
    }
}
