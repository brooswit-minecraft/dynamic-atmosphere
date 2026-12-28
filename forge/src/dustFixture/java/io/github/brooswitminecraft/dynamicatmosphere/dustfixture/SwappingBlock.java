package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/**
 * Lets other code replace it while Minecraft is still placing it. Minecraft asks a new block for its light
 * right after writing it, so a change made then makes the outer change report a failure.
 */
final class SwappingBlock extends Block {
    /** Runs once, at the next question; server thread only. */
    static Runnable onLight;

    SwappingBlock(Properties properties) { super(properties); }

    @Override
    public int getLightEmission(BlockState state, BlockGetter level, BlockPos pos) {
        var run = onLight;
        if (run != null && ServerLifecycleHooks.getCurrentServer().isSameThread()) {
            onLight = null;
            run.run();
        }
        return super.getLightEmission(state, level, pos);
    }
}
