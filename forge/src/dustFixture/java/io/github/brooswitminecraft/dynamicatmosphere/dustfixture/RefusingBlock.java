package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Puts itself back whenever it is replaced, so Minecraft reports the block change as failed. */
final class RefusingBlock extends Block {
    /** Changes refused since the game started; server thread only. */
    static int refusals;
    /** Set while a fixture clears its own test cells. */
    static boolean removable;

    RefusingBlock(Properties properties) { super(properties); }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        super.onRemove(state, level, pos, newState, moved);
        if (removable || level.isClientSide || newState.is(this)) return;
        refusals++;
        level.setBlock(pos, state, UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE);
    }
}
