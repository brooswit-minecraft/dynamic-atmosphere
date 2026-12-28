package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.layeredslopes.LayerMath;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredCells;
import io.github.brooswitminecraft.layeredslopes.LayeredMaterials;
import io.github.brooswitminecraft.layeredslopes.LayeredSideBlock;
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
 * <p>{@link #side} is the only place that chooses what a layer sits on: the floor, else the ceiling,
 * else a wall.
 */
final class LayerExchange {
    /**
     * The direction to what would hold one more layer of {@code layer} at {@code pos}, if anything can.
     * Layers that are there already stay on their side. A material without a wall form gets no wall, and
     * a wall in a chunk that isn't loaded is left alone.
     */
    static Optional<Direction> side(ServerLevel level, BlockPos pos, BlockState state, LayeredBlock layer, int maxLayers) {
        if (state.getBlock() instanceof LayeredSideBlock) {
            return isLayer(state, layer) && state.getValue(LayeredSideBlock.LAYERS) < maxLayers
                ? Optional.of(state.getValue(LayeredSideBlock.SUPPORT)).filter(wall -> wallHolds(level, pos, layer, wall)) : Optional.empty();
        }
        var place = DirtLayerDeposition.placementAt(BlockDeposition.spot(level, pos, state, layer), maxLayers);
        if (place.isPresent()) return place.map(found -> found.anchor().isCeiling() ? Direction.UP : Direction.DOWN);
        return state.isAir() ? Direction.Plane.HORIZONTAL.stream().filter(wall -> wallHolds(level, pos, layer, wall)).findFirst() : Optional.empty();
    }

    /** The loaded check inside {@code canAddLayer} comes before the wall is read here. */
    private static boolean wallHolds(ServerLevel level, BlockPos pos, LayeredBlock layer, Direction wall) {
        return LayeredCells.canAddLayer(level, pos, layer, wall) && level.getFluidState(pos.relative(wall)).isEmpty();
    }

    /** Whether {@code state} is a layer of {@code layer}'s material, on a floor, a ceiling or a wall. */
    static boolean isLayer(BlockState state, LayeredBlock layer) {
        return state.is(layer) || state.getBlock() instanceof LayeredSideBlock wall && wall.material() == layer;
    }

    /** Adds one layer, or changes nothing and answers false. */
    static boolean add(ServerLevel level, BlockPos pos, BlockState state, LayeredBlock layer, int maxLayers) {
        if (!LoadedWriteNeighborhood.ready(level,pos)) return false;
        return side(level, pos, state, layer, maxLayers)
            .filter(side -> LayeredCells.addLayer(level, pos, layer, side)).isPresent();
    }

    /**
     * Whether one layer can come off {@code state}, a layered block or a full block with a layered form.
     * A full cell needs open air beside it for its gas to leave into. A full block with air both above
     * and below stays whole: as layers it would drop out of the air.
     */
    static boolean canTake(ServerLevel level, BlockPos pos, BlockState state) {
        var form = LayeredMaterials.formOf(state).orElse(null);
        if (form == null || form.layers() >= LayerMath.MAX_LAYERS && !openToAir(level, pos)) return false;
        if (!(state.getBlock() instanceof LayeredBlock || state.getBlock() instanceof LayeredSideBlock)
            && level.getBlockState(pos.below()).isAir() && level.getBlockState(pos.above()).isAir()) return false;
        return LayeredCells.canTakeLayer(level, pos, form.block());
    }

    /** Takes one layer off {@code state}, or changes nothing and answers false. */
    static boolean take(ServerLevel level, BlockPos pos, BlockState state) {
        return LoadedWriteNeighborhood.ready(level,pos)
            && level.getBlockState(pos) == state && canTake(level, pos, state)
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
