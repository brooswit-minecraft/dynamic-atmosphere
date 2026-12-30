package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.layeredslopes.Anchor;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayerMath;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Explicit paid snow deposition: one vanilla layer is two Layered Blocks sixteenths. */
final class SnowDeposition {
    private SnowDeposition() {}

    static boolean matches(BlockState old, Block layer, boolean accumulation) {
        if (!old.getFluidState().isEmpty() || !(layer instanceof LayeredBlock)) return false;
        return accumulation ? old.is(Blocks.SNOW)
            || old.is(layer) && old.getValue(LayeredBlock.ANCHOR) == Anchor.FLOOR : old.isAir();
    }

    /** No partial two-sixteenths purchase, even when the existing stack has odd height. */
    static int after(int before) {
        return before >= 0 && before <= LayerMath.MAX_LAYERS - 2 ? before + 2 : -1;
    }

    static BlockState result(BlockState old, Block layer, boolean accumulation) {
        if (!matches(old, layer, accumulation)) return null;
        int height = old.is(layer) ? old.getValue(LayeredBlock.LAYERS)
            : old.is(Blocks.SNOW) ? LayerMath.fromVanillaSnowLayers(old.getValue(SnowLayerBlock.LAYERS)) : 0;
        int grown = after(height);
        if (grown < 0) return null;
        var next = old.is(layer) ? old : layer.defaultBlockState().setValue(LayeredBlock.ANCHOR, Anchor.FLOOR);
        return next.setValue(LayeredBlock.LAYERS, grown);
    }

    static boolean supported(ServerLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos.below()) && level.getBlockState(pos.below()).getFluidState().isEmpty()
            && Blocks.SNOW.defaultBlockState().canSurvive(level, pos);
    }
}
