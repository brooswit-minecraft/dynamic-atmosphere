package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import io.github.brooswitminecraft.layeredslopes.GravityLayeredBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** A layered block that puts itself back whenever its layers change, so adding and taking one both fail. */
final class RefusingLayer extends GravityLayeredBlock {
    /** Changes refused since the game started; server thread only. */
    static int refusals;

    RefusingLayer(Properties properties) { super(properties); }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        super.onPlace(state, level, pos, oldState, moved);
        if (level.isClientSide || !oldState.is(this) || oldState.getValue(LAYERS).equals(state.getValue(LAYERS))) return;
        refusals++;
        // The block put back here arrives with this one as its old state, which must not count again.
        level.removeBlock(pos, false);
        level.setBlock(pos, oldState, UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE);
    }
}
