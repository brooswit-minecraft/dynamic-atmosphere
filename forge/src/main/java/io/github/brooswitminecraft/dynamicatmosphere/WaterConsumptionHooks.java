package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.ArrayDeque;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluid;

/**
 * Scope known biological/recipe consumers, then the exact FF helper and its direct write site.
 * A palette transition is captured before vanilla neighbor callbacks; neither FF's arithmetic
 * remainder nor a later reentrant same-position net difference is a consumption receipt.
 */
public final class WaterConsumptionHooks {
    private static final ThreadLocal<Integer> SCOPE = new ThreadLocal<>();
    private static final ThreadLocal<ArrayDeque<Request>> REQUESTS = new ThreadLocal<>();

    private static final class Request {
        final ServerLevel level;
        final LevelChunk chunk;
        final BlockPos pos;
        Write write;
        boolean claimed;
        Request(ServerLevel level, LevelChunk chunk, BlockPos pos) {
            this.level=level; this.chunk=chunk; this.pos=pos;
        }
    }
    private record Write(BlockState expected, WaterConsumptionReceipt receipt) {}

    private WaterConsumptionHooks() {}

    public static <T> T scoped(Supplier<T> action) {
        Integer before=SCOPE.get();
        SCOPE.set(before == null ? 1 : before+1);
        try { return action.get(); }
        finally { if (before == null) SCOPE.remove(); else SCOPE.set(before); }
    }

    public static void scoped(Runnable action) { scoped(() -> { action.run(); return null; }); }

    private static int waterAmount(BlockState block) {
        var state=block.getFluidState();
        return state.is(FluidTags.WATER) ? state.getAmount() : 0;
    }

    public static int consume(LevelAccessor accessor, BlockPos pos, Fluid fluid, int requested, IntSupplier original) {
        var stack=REQUESTS.get();
        // Reentrant helper calls during a request cannot borrow its direct-write marker. A nested
        // transport/evaporation callback is not the biological request we entered.
        if (stack != null) {
            stack.push(new Request(null,null,null));
            try { return original.getAsInt(); }
            finally { stack.pop(); }
        }
        if (SCOPE.get() == null || AtmosphereFluidTransport.active() || requested <= 0
            || !(accessor instanceof ServerLevel level) || !fluid.is(FluidTags.WATER)
            || !level.getServer().isSameThread()) return original.getAsInt();
        if (!level.isInWorldBounds(pos)) return requested;
        BlockPos at=pos.immutable();
        LevelChunk chunk=level.getChunkSource().getChunkNow(at.getX() >> 4,at.getZ() >> 4);
        if (chunk == null || waterAmount(chunk.getBlockState(at)) == 0) return requested;
        // A malformed saved ledger must not be overwritten or silently lose a new credit.
        // FF's helper returns the entire request as remainder when nothing was removed.
        if (ForgeAtmosphereStorage.waterDebt(chunk) == null) return requested;
        var request=new Request(level,chunk,at);
        stack=new ArrayDeque<>(); stack.push(request); REQUESTS.set(stack);
        try { return original.getAsInt(); }
        finally { REQUESTS.remove(); }
    }

    /** Only invoked at the direct FF setBlock or BucketPickup call site, not beforeDestroyingBlock. */
    public static <T> T write(LevelAccessor accessor, BlockPos pos, BlockState expected, Supplier<T> original, Supplier<T> refused) {
        var stack=REQUESTS.get();
        if (stack == null || stack.isEmpty()) return original.get();
        Request request=stack.peek();
        if (request == null || request.level != accessor || !pos.equals(request.pos)
            || request.claimed || request.write != null || AtmosphereFluidTransport.active()) return original.get();
        if (request.level.getChunkSource().getChunkNow(request.pos.getX() >> 4,request.pos.getZ() >> 4) != request.chunk
            || ForgeAtmosphereStorage.waterDebt(request.chunk)==null) return refused.get();
        var receipt=new WaterConsumptionReceipt();
        request.write=new Write(expected,receipt);
        try { return original.get(); }
        finally {
            request.write=null;
            request.claimed=true;
        }
    }

    /** Called from the exact palette setter, with the original returned prior state, before callbacks. */
    public static boolean capturePalette(LevelChunk chunk, BlockPos pos, BlockState previous, BlockState next) {
        if (AtmosphereFluidTransport.active()) return false;
        var stack=REQUESTS.get();
        if (stack == null || stack.isEmpty()) return false;
        Request request=stack.peek();
        if (request.chunk != chunk || !pos.equals(request.pos) || request.write == null) return false;
        Write write=request.write;
        if (write.expected() != null && write.expected() != next) return false;
        boolean captured=write.receipt().capture(waterAmount(previous),waterAmount(next));
        if (captured) {
            // Commit the exact direct decrement while its owning chunk and palette are still here,
            // before neighbor callbacks can save/unload/move/refill it. A refused/no-op write has
            // no positive receipt, regardless of the arithmetic remainder returned by FF.
            DynamicAtmosphereMod.recordConsumedWater(request.level,chunk,request.pos,write.receipt().units());
        }
        return captured;
    }
}
