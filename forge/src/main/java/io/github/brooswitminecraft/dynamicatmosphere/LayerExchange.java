package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.dynamicatmosphere.DirtLayerDeposition.Placement;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredCells;
import io.github.brooswitminecraft.layeredslopes.LayeredMaterials;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Every layer the atmosphere puts down or picks up, through Layered Blocks' own {@link LayeredCells}.
 * Which material a block is comes from Layered Blocks' data, so layers added by any mod work here
 * without being named.
 *
 * <p>{@link #placement} is the only place that chooses which side of a block a layer sits on. Floors
 * and ceilings today; a wall is one more answer there.
 */
final class LayerExchange {
    /** Where one more layer of {@code layer} would go at {@code pos}, if its neighbours can hold it. */
    static Optional<Placement> placement(ServerLevel level, BlockPos pos, BlockState state, LayeredBlock layer, int maxLayers) {
        return DirtLayerDeposition.placementAt(BlockDeposition.spot(level, pos, state, layer), maxLayers);
    }

    /** Adds one layer, or changes nothing and answers false. */
    static boolean add(ServerLevel level, BlockPos pos, BlockState state, LayeredBlock layer, int maxLayers) {
        return placement(level, pos, state, layer, maxLayers)
            .filter(place -> LayeredCells.addLayer(level, pos, layer, place.anchor())).isPresent();
    }

    /**
     * Takes one layer off {@code state}, a layered block or a full block with a layered form, or
     * changes nothing and answers false. A full block with air both above and below stays whole:
     * as layers it would drop out of the air.
     */
    static boolean take(ServerLevel level, BlockPos pos, BlockState state) {
        if (level.getBlockState(pos) != state) return false;
        if (!(state.getBlock() instanceof LayeredBlock)
            && level.getBlockState(pos.below()).isAir() && level.getBlockState(pos.above()).isAir()) return false;
        return LayeredMaterials.formOf(state).filter(form -> LayeredCells.takeLayer(level, pos, form.block())).isPresent();
    }

    private LayerExchange() { }
}
