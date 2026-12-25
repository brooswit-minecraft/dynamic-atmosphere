package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.layeredslopes.Anchor;
import io.github.brooswitminecraft.layeredslopes.LayerMath;
import io.github.brooswitminecraft.layeredslopes.LayeredSupport;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

/**
 * Where one overfull-Dust deposition puts its single Layered Blocks dirt layer, kept free of
 * world access so every case can be tested without a running server.
 *
 * <p>Anchoring and stacking come from Layered Blocks itself: {@link LayeredSupport#resolve} picks a
 * floor anchor when the cell below supports the layer, a ceiling anchor when only the cell above
 * does, and nothing when neither does; {@link LayerMath#canAddLayer}/{@link LayerMath#addLayer}
 * decide whether an existing dirt layer can take one more. A full stack is never added to and
 * never spills into a neighbouring cell. Anything that is not air or an existing dirt layer is left
 * untouched.
 */
final class DirtLayerDeposition {
    /** What occupies a candidate position. Fluids and waterlogged blocks are {@link #OTHER}. */
    enum Occupant { AIR, DIRT_LAYER, OTHER }

    /**
     * What a deposition can see at one position. {@code anchor} and {@code layers} describe an
     * existing dirt layer; the support flags describe an empty position's neighbours.
     */
    record Spot(Occupant occupant, Anchor anchor, int layers, boolean supportedBelow, boolean supportedAbove) {
        static Spot air(boolean supportedBelow, boolean supportedAbove) {
            return new Spot(Occupant.AIR, null, 0, supportedBelow, supportedAbove);
        }

        static Spot dirtLayer(Anchor anchor, int layers) {
            return new Spot(Occupant.DIRT_LAYER, anchor, layers, false, false);
        }

        static Spot other() {
            return new Spot(Occupant.OTHER, null, 0, false, false);
        }
    }

    /** The dirt-layer state to write: a new one-layer stack, or an existing stack plus one layer. */
    record Placement(Anchor anchor, int layers, boolean stacked) { }

    /** The first eligible position in scan order and what to write there. */
    record Choice(int index, Placement placement) { }

    /** One new layer at a supported empty position, or one more layer on a matching dirt stack. */
    static Optional<Placement> placementAt(Spot spot) {
        return placementAt(spot, LayerMath.MAX_LAYERS);
    }

    /** As above, but never builds a stack higher than {@code maxLayers}. */
    static Optional<Placement> placementAt(Spot spot, int maxLayers) {
        return switch (spot.occupant()) {
            case DIRT_LAYER -> LayerMath.canAddLayer(spot.layers()) && spot.layers() < maxLayers
                ? Optional.of(new Placement(spot.anchor(), LayerMath.addLayer(spot.layers()), true))
                : Optional.empty();
            case AIR -> switch (LayeredSupport.resolve(spot.supportedBelow(), spot.supportedAbove())) {
                case ORDINARY -> Optional.of(new Placement(Anchor.FLOOR, LayerMath.MIN_LAYERS, false));
                case LAYER_UPWARD -> Optional.of(new Placement(Anchor.CEILING, LayerMath.MIN_LAYERS, false));
                case FALL -> Optional.empty();
            };
            case OTHER -> Optional.empty();
        };
    }

    /**
     * Scans positions {@code 0..count-1} in order and stops at the first eligible one, so positions
     * after it are never read.
     */
    static Optional<Choice> firstEligible(int count, IntFunction<Spot> spotAt) {
        for (int index = 0; index < count; index++) {
            Optional<Placement> placement = placementAt(spotAt.apply(index));
            if (placement.isPresent()) return Optional.of(new Choice(index, placement.orElseThrow()));
        }
        return Optional.empty();
    }

    /**
     * Whether a neighbour holds a new layer up. Layered Blocks' own gravity rule treats any non-air
     * neighbour as support; a deposition additionally never rests a layer on, or hangs one from, a
     * fluid or waterlogged block.
     */
    static boolean supports(boolean neighbourIsAir, boolean neighbourHoldsFluid) {
        return !neighbourIsAir && !neighbourHoldsFluid;
    }

    /**
     * Writes the layer first and debits Dust only after the write succeeded. If the debit fails the
     * previous block is restored, so a deposition either both places and pays or does neither.
     */
    static boolean commit(BooleanSupplier place, BooleanSupplier debit, Runnable restore) {
        if (!place.getAsBoolean()) return false;
        if (debit.getAsBoolean()) return true;
        restore.run();
        return false;
    }

    private DirtLayerDeposition() { }
}
