package io.github.brooswitminecraft.dynamicatmosphere.illumination;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LightEngine;

/** A bounded, block-light-equivalent six-neighbour solve. No chunks are loaded or changed. */
public final class DynamicLightField {
    @FunctionalInterface public interface Attenuation {
        /** 1..16 for a transition, where 16 blocks all light. */
        int cost(BlockPos from, BlockPos to, Direction direction);
    }
    public static final int MAX_LEVEL = 15;
    private static final Direction[] DIRECTIONS = Direction.values();

    public static Long2ByteOpenHashMap solve(BlockPos origin, int emission, Attenuation world) {
        var result = new Long2ByteOpenHashMap();
        if (emission <= 0) return result;
        int strength = Math.min(MAX_LEVEL, emission);
        // Bucket queues discharge brightest first. With attenuation >=1, a cell is finalized
        // at most once, and cannot travel beyond the source's Manhattan radius.
        var queues = new LongArrayFIFOQueue[strength + 1];
        queues[strength] = new LongArrayFIFOQueue();
        result.put(origin.asLong(), (byte)strength);
        queues[strength].enqueue(origin.asLong());
        for (int light = strength; light > 1; light--) {
            var queue = queues[light];
            if (queue == null) continue;
            while (!queue.isEmpty()) {
                long key = queue.dequeueLong();
                if (result.get(key) != light) continue;
                BlockPos from = BlockPos.of(key);
                for (Direction direction : DIRECTIONS) {
                    BlockPos to = from.relative(direction);
                    long target = to.asLong();
                    if (result.get(target) >= light - 1) continue;
                    int remaining = light - Math.max(1, world.cost(from, to, direction));
                    if (remaining <= result.get(target)) continue;
                    result.put(target, (byte)remaining);
                    if (queues[remaining] == null) queues[remaining] = new LongArrayFIFOQueue();
                    queues[remaining].enqueue(target);
                }
            }
        }
        return result;
    }

    public static Long2ByteOpenHashMap solve(Level level, BlockPos origin, int emission) {
        return solve(level,origin,emission,true);
    }
    static Long2ByteOpenHashMap solve(Level level, BlockPos origin, int emission, boolean obstructionAware) {
        if (level.isOutsideBuildHeight(origin) || !level.isLoaded(origin)) return new Long2ByteOpenHashMap();
        if (!obstructionAware) return solve(origin,emission,(from,to,direction)->level.isOutsideBuildHeight(to)||!level.isLoaded(to)?16:1);
        if (level.getBlockState(origin).getLightBlock(level, origin)>=15) return new Long2ByteOpenHashMap();
        // Cache actual cell states within a solve; each edge otherwise repeats world queries.
        var states = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<BlockState>();
        java.util.function.Function<BlockPos,BlockState> state = pos -> states.computeIfAbsent(pos.asLong(), k ->
            level.isOutsideBuildHeight(pos) || !level.isLoaded(pos) ? net.minecraft.world.level.block.Blocks.BEDROCK.defaultBlockState() : level.getBlockState(pos));
        return solve(origin, emission, (from, to, direction) -> {
            if (level.isOutsideBuildHeight(to) || !level.isLoaded(to)) return 16;
            BlockState destination = state.apply(to);
            int opacity = Math.max(1, destination.getLightBlock(level, to));
            if (opacity >= 15) return 16;
            return LightEngine.getLightBlockInto(level, state.apply(from), from, destination, to, direction, opacity);
        });
    }

    private DynamicLightField() {}
}
