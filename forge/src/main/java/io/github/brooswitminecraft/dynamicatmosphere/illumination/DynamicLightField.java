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
        return solve(level,origin,emission,obstructionAware?1:0);
    }
    static Long2ByteOpenHashMap solve(Level level, BlockPos origin, int emission, int propagation) {
        var view=new LoadedLightView(level);
        if (!view.loaded(origin)) return new Long2ByteOpenHashMap();
        if (propagation==0) return solve(origin,emission,(from,to,direction)->view.loaded(to)?1:16);
        if (view.getBlockState(origin).getLightBlock(view, origin)>=15) return new Long2ByteOpenHashMap();
        // Cache actual cell states within a solve; all neighbor/shape reads use the same no-ticket view.
        var states = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<BlockState>();
        java.util.function.Function<BlockPos,BlockState> state = pos -> states.computeIfAbsent(pos.asLong(), k->view.getBlockState(pos));
        var faces = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<int[]>();
        return solve(origin, emission, (from, to, direction) -> {
            if (!view.loaded(to)) return 16;
            BlockState destination = state.apply(to);
            int opacity = Math.max(1, destination.getLightBlock(view, to));
            if (opacity >= 15) return 16;
            int vanilla=LightEngine.getLightBlockInto(view, state.apply(from), from, destination, to, direction, opacity);
            if(propagation!=2||vanilla>=15)return vanilla;
            return Math.min(15,vanilla+PartialLightFace.extra(mask(view,state.apply(from),from,direction,faces),mask(view,destination,to,direction.getOpposite(),faces)));
        });
    }

    private static int mask(LoadedLightView view,BlockState state,BlockPos pos,Direction direction,it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<int[]> cache) {
        int[] masks=cache.computeIfAbsent(pos.asLong(),k->new int[]{-1,-1,-1,-1,-1,-1});
        int d=direction.ordinal();if(masks[d]<0)masks[d]=PartialLightFace.mask(PartialLightFace.outline(state,view,pos),direction);
        return masks[d];
    }
    private DynamicLightField() {}
}
