package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.ArrayDeque;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluid;

/**
 * Scope only a known, real consumption path, never arbitrary fluid setters, buckets or transport.
 * Compare the actual loaded block's water level, because Flowing Fluids' requested remainder can
 * claim a successful decrement when its write was refused.
 */
public final class WaterConsumptionHooks {
    private static final ThreadLocal<Integer> SCOPE = new ThreadLocal<>();
    private record Mutation(LevelChunk chunk, BlockPos pos) {}
    private static final ThreadLocal<ArrayDeque<Mutation>> MUTATIONS = new ThreadLocal<>();

    private WaterConsumptionHooks() {}

    public static <T> T scoped(Supplier<T> action) {
        Integer before = SCOPE.get();
        SCOPE.set(before == null ? 1 : before+1);
        try { return action.get(); }
        finally { if (before == null) SCOPE.remove(); else SCOPE.set(before); }
    }

    public static void scoped(Runnable action) {
        scoped(() -> { action.run(); return null; });
    }

    static boolean suppressLegacy(LevelChunk chunk, BlockPos pos) {
        var active = MUTATIONS.get();
        if (active == null) return false;
        return active.stream().anyMatch(m -> m.chunk() == chunk && m.pos().equals(pos));
    }

    static int removed(int before, int after) { return Math.max(0, before-after); }

    private static int waterAmount(LevelChunk chunk, BlockPos pos) {
        var state = chunk.getBlockState(pos).getFluidState();
        return state.is(FluidTags.WATER) ? state.getAmount() : 0;
    }

    public static int consume(LevelAccessor accessor, BlockPos pos, Fluid fluid, IntSupplier original) {
        if (SCOPE.get() == null || !(accessor instanceof ServerLevel level) || !fluid.is(FluidTags.WATER)
            || !level.getServer().isSameThread() || !level.isInWorldBounds(pos)) return original.getAsInt();
        BlockPos at = pos.immutable();
        LevelChunk chunk = level.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4);
        if (chunk == null || suppressLegacy(chunk,at)) return original.getAsInt();
        int before = waterAmount(chunk,at);
        if (before == 0) return original.getAsInt();
        var active = MUTATIONS.get();
        if (active == null) { active = new ArrayDeque<>(); MUTATIONS.set(active); }
        var mutation = new Mutation(chunk,at);
        active.push(mutation);
        try { return original.getAsInt(); }
        finally {
            active.pop();
            if (active.isEmpty()) MUTATIONS.remove();
            // Same server thread, same chunk incarnation: no forced loads and no false request credit.
            if (level.getChunkSource().getChunkNow(at.getX() >> 4,at.getZ() >> 4) == chunk) {
                int units = removed(before,waterAmount(chunk,at));
                if (units > 0) DynamicAtmosphereMod.recordConsumedWater(level,chunk,at,units);
            }
        }
    }
}
