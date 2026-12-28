package io.github.brooswitminecraft.dynamicatmosphere;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FlowingFluid;
import org.slf4j.Logger;

/**
 * Puts an exact number of liquid levels where a drop came to rest. Only air and the same liquid with
 * room take any; every other block, waterlogged ones included, is left alone. Amounts are written
 * through Flowing Fluids' own amount setter.
 */
final class LiquidPlacement {
    private static final Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    /** Flowing Fluids' {@code FFFluidUtils.setFluidStateAtPosToNewAmount}, null when it is absent. */
    private static final MethodHandle SET_AMOUNT = findSetter();

    private LiquidPlacement() { }

    private static MethodHandle findSetter() {
        try {
            var utils = Class.forName("traben.flowing_fluids.FFFluidUtils", true, LiquidPlacement.class.getClassLoader());
            return MethodHandles.publicLookup().findStatic(utils, "setFluidStateAtPosToNewAmount",
                MethodType.methodType(boolean.class, LevelAccessor.class, BlockPos.class, Fluid.class, int.class));
        } catch (ReflectiveOperationException | LinkageError missing) {
            LOGGER.info("Flowing Fluids' amount setter was not found; condensed liquid is written as plain fluid levels");
            return null;
        }
    }

    static boolean usesFlowingFluids() { return SET_AMOUNT != null; }

    /** Whether the block and all its neighbours are in loaded chunks. Asked before any look at them, which would load them. */
    static boolean loadedAround(ServerLevel level, BlockPos pos) {
        return level.hasChunksAt(pos.getX() - 1, pos.getZ() - 1, pos.getX() + 1, pos.getZ() + 1)
            && LoadedWriteNeighborhood.loadedAround(level, pos);
    }

    static boolean ready(ServerLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos) && loadedAround(level, pos);
    }

    /** Levels of {@code liquid} the block at {@code pos} still takes, 0 when it is anything else or not {@link #ready}. */
    static int room(ServerLevel level, BlockPos pos, LiquidBlock liquid) {
        if (!ready(level, pos)) return 0;
        var state = level.getBlockState(pos);
        if (state.isAir()) return LiquidLoad.MAX_UNITS;
        return state.is(liquid) ? Math.max(0, LiquidLoad.MAX_UNITS - state.getFluidState().getAmount()) : 0;
    }

    /**
     * Places as much as fits into the resting block, then the one above it (the resting block may be
     * a slab, a layer or full liquid), then the open blocks beside it. Returns how many units went in.
     * {@code exchange} marks the liquid as moved material rather than liquid that newly appeared.
     */
    static int place(ServerLevel level, BlockPos rest, LiquidBlock liquid, int units, boolean exchange) {
        return place(level, rest, liquid, units, exchange, (pos, after) -> true);
    }

    /** As above, asking {@code allowed} about each block, with the liquid it would then hold, before anything changes. */
    static int place(ServerLevel level, BlockPos rest, LiquidBlock liquid, int units, boolean exchange,
                     BiPredicate<BlockPos, BlockState> allowed) {
        if (!ready(level, rest)) return 0;
        int left = units - fill(level, rest, liquid, units, exchange, allowed);
        if (left > 0) left -= fill(level, rest.above(), liquid, left, exchange, allowed);
        // Sideways only from a block a drop can really be in the middle of.
        if (left > 0 && level.getBlockState(rest).getCollisionShape(level, rest).isEmpty()) {
            for (var side : Direction.Plane.HORIZONTAL) {
                if (left > 0) left -= fill(level, rest.relative(side), liquid, left, exchange, allowed);
            }
        }
        return units - left;
    }

    /**
     * Adds up to {@code units} to one block and returns how many it took, counted from what the block
     * holds afterwards: another mod may allow only part of a change, or put something else there.
     */
    static int fill(ServerLevel level, BlockPos pos, LiquidBlock liquid, int units, boolean exchange) {
        return fill(level, pos, liquid, units, exchange, (at, after) -> true);
    }

    private static int fill(ServerLevel level, BlockPos pos, LiquidBlock liquid, int units, boolean exchange,
                            BiPredicate<BlockPos, BlockState> allowed) {
        int moved = Math.min(units, room(level, pos, liquid));
        if (moved <= 0) return 0;
        var after = FluidExchange.change(level.getBlockState(pos), liquid, moved);
        if (after == null || !allowed.test(pos.immutable(), after)) return 0;
        moved = Math.min(units, room(level, pos, liquid)); // looked at again: whoever was asked may have changed the block
        if (moved <= 0) return 0;
        var old = level.getBlockState(pos);
        int next = (old.isAir() ? 0 : old.getFluidState().getAmount()) + moved;
        boolean written = write(level, pos.immutable(), liquid, next, exchange);
        var now = level.getBlockState(pos);
        return taken(next - moved, moved, now.is(liquid) ? now.getFluidState().getAmount() : -1, written && now != old);
    }

    /**
     * How many of {@code moved} levels went in, when the block held {@code before} levels and now holds
     * {@code after}, or no such liquid when that is -1. {@code written} means the change went through:
     * liquid that is gone again at once has been used up by a reaction, like lava turning to stone at water.
     */
    static int taken(int before, int moved, int after, boolean written) {
        if (after < 0) return written ? moved : 0;
        return Math.clamp(after - before, 0, moved);
    }

    private static boolean write(ServerLevel level, BlockPos pos, LiquidBlock liquid, int amount, boolean exchange) {
        if (exchange) AtmosphereFluidTransport.enter();
        try {
            if (SET_AMOUNT == null) {
                var state = FluidExchange.change(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), liquid, amount);
                return state != null && level.setBlockAndUpdate(pos, state);
            }
            return (boolean) SET_AMOUNT.invokeExact((LevelAccessor) level, pos, (Fluid) source(liquid), amount);
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException("Flowing Fluids refused a liquid amount", failure);
        } finally {
            if (exchange) AtmosphereFluidTransport.exit();
        }
    }

    private static Fluid source(LiquidBlock liquid) {
        var fluid = liquid.defaultBlockState().getFluidState().getType();
        return fluid instanceof FlowingFluid flowing ? flowing.getSource() : fluid;
    }
}
