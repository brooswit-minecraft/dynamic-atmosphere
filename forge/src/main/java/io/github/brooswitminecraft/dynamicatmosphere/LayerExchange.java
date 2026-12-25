package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.dynamicatmosphere.DirtLayerDeposition.Placement;
import io.github.brooswitminecraft.layeredslopes.LayerMath;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredCells;
import io.github.brooswitminecraft.layeredslopes.LayeredMaterials;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
     * Whether one layer can come off {@code state}, a layered block or a full block with a layered form.
     * A full cell needs open air beside it for its gas to leave into. A full block with air both above
     * and below stays whole: as layers it would drop out of the air.
     */
    static boolean canTake(ServerLevel level, BlockPos pos, BlockState state) {
        var form = LayeredMaterials.formOf(state).orElse(null);
        if (form == null || form.layers() >= LayerMath.MAX_LAYERS && !openToAir(level, pos)) return false;
        if (!(state.getBlock() instanceof LayeredBlock)
            && level.getBlockState(pos.below()).isAir() && level.getBlockState(pos.above()).isAir()) return false;
        return LayeredCells.canTakeLayer(level, pos, form.block());
    }

    /** Takes one layer off {@code state}, or changes nothing and answers false. */
    static boolean take(ServerLevel level, BlockPos pos, BlockState state) {
        return level.getBlockState(pos) == state && canTake(level, pos, state)
            && LayeredCells.takeLayer(level, pos, LayeredMaterials.formOf(state).orElseThrow().block());
    }

    private static boolean openToAir(ServerLevel level, BlockPos pos) {
        for (var side : Direction.values()) {
            var next = pos.relative(side);
            if (level.isLoaded(next) && level.getBlockState(next).isAir()) return true;
        }
        return false;
    }

    private LayerExchange() { }
}
