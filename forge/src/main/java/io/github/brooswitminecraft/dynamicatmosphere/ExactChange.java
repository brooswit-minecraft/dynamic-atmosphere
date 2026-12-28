package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Changes a block, or the two blocks of a tall plant, as one. If they don't both end up exactly as asked,
 * both are put back. A change can be refused, and other code can rewrite a block as soon as it hears of
 * the change, so only a last look at the world decides. Putting back can be refused too. Then the world
 * did change, and the caller must not hand the cost back as if nothing had happened.
 */
final class ExactChange {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    interface Writer { boolean set(BlockPos pos, BlockState state, int flags); }

    private ExactChange() { }

    /**
     * {@code above} is what the block above has to become, or null to leave that block alone. Returns
     * false only when both blocks were seen to be exactly what they were before, which includes a place
     * whose surroundings aren't loaded far enough for a block change yet.
     */
    static boolean apply(ServerLevel level, BlockPos pos, BlockState state, BlockState above) {
        return apply(level, level::setBlock, pos, state, above);
    }

    /** The same for a caller that has to know which changes are its own; {@code writer} must write to {@code level}. */
    static boolean apply(ServerLevel level, Writer writer, BlockPos pos, BlockState state, BlockState above) {
        // A change also tells the blocks beside it, and that would generate an unfinished chunk on the spot.
        return LoadedWriteNeighborhood.readable(level, pos, 1) && LoadedWriteNeighborhood.ready(level, pos)
            && apply(level::getBlockState, writer, pos, state, above);
    }

    static boolean apply(Function<BlockPos, BlockState> world, Writer writer, BlockPos pos, BlockState state, BlockState above) {
        var top = pos.above();
        var before = world.apply(pos);
        var beforeAbove = world.apply(top);
        // The top of an old plant goes first and without drops, so the plant is never seen as broken.
        boolean clears = above != null && above.isAir();
        boolean accepted = (!clears || writer.set(top, above, QUIET)) && writer.set(pos, state, Block.UPDATE_ALL)
            && (above == null || clears || writer.set(top, above, Block.UPDATE_ALL));
        if (accepted && world.apply(pos) == state && (above == null || world.apply(top) == above)) return true;
        writer.set(pos, before, QUIET);
        boolean back = world.apply(pos) == before;
        // Without its lower half, the top of the old plant would be left standing on whatever is there now.
        if (above != null && (back || !clears)) writer.set(top, beforeAbove, QUIET);
        // Putting the top back can set off a change below it, so both are looked at again.
        return world.apply(pos) != before || world.apply(top) != beforeAbove;
    }
}
