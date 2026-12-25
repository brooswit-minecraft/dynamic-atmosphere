package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Changes a block, or the two blocks of a tall plant, as one. Either both end up exactly as asked, or
 * both are put back. A change can be refused, and other code can rewrite a block as soon as it hears of
 * the change, so only a last look at the world decides.
 */
final class ExactChange {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    interface Writer { boolean set(BlockPos pos, BlockState state, int flags); }

    private ExactChange() { }

    /** {@code above} is what the block above has to become, or null to leave that block alone. */
    static boolean apply(ServerLevel level, BlockPos pos, BlockState state, BlockState above) {
        return apply(level::getBlockState, level::setBlock, pos, state, above);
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
        if (above != null) writer.set(top, beforeAbove, QUIET);
        return false;
    }
}
