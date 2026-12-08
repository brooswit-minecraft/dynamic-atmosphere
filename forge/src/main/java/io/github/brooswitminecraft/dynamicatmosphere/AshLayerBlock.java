package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Carpet-height ash with no collision. Carpet handles support loss on neighbor updates. */
public final class AshLayerBlock extends CarpetBlock {
    private static final MapCodec<AshLayerBlock> CODEC = simpleCodec(AshLayerBlock::new);

    public AshLayerBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends CarpetBlock> codec() {
        return CODEC;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos support = pos.below();
        return level.getBlockState(support).isFaceSturdy(level, support, Direction.UP);
    }
}
