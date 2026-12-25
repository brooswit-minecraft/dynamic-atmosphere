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
 * <p>Anchoring and stacking come from Layered Blocks itself: {@link LayeredSupport#resolve} decides
 * where a layer stays. It rests on any block below, even a plant, and hangs only over air. A
 * deposition also needs a full dry face on that side, so a layer it pays for never turns over or
 * falls at the next block update; {@link LayerMath#canAddLayer}/{@link LayerMath#addLayer}
 * decide whether an existing dirt layer can take one more. A full stack is never added to and
 * never spills into a neighbouring cell. Anything that is not air or an existing dirt layer is left
 * untouched.
 */
final class DirtLayerDeposition {
    /** What occupies a candidate position. Fluids and waterlogged blocks are {@link #OTHER}. */
    enum Occupant { AIR, DIRT_LAYER, OTHER }

    /**
     * What a deposition can see at one position. {@code anchor} and {@code layers} describe an
     * existing dirt layer; {@code held} is the side the neighbours can hold a layer on, or null.
     */
    record Spot(Occupant occupant, Anchor anchor, int layers, Anchor held) {
        static Spot air(Anchor held) {
            return new Spot(Occupant.AIR, null, 0, held);
        }

        static Spot dirtLayer(Anchor anchor, int layers, Anchor held) {
            return new Spot(Occupant.DIRT_LAYER, anchor, layers, held);
        }

        static Spot other() {
            return new Spot(Occupant.OTHER, null, 0, null);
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
        if (spot.held() == null) return Optional.empty();
        return switch (spot.occupant()) {
            case DIRT_LAYER -> spot.anchor() == spot.held() && LayerMath.canAddLayer(spot.layers()) && spot.layers() < maxLayers
                ? Optional.of(new Placement(spot.anchor(), LayerMath.addLayer(spot.layers()), true))
                : Optional.empty();
            case AIR -> Optional.of(new Placement(spot.held(), LayerMath.MIN_LAYERS, false));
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
     * The only side a layer can stay on here, or null. {@code firmBelow} and {@code firmAbove} mean a
     * full face with no fluid in it; {@code firmAbove} is asked for only over air.
     */
    static Anchor held(boolean airBelow, boolean firmBelow, BooleanSupplier firmAbove) {
        return switch (LayeredSupport.resolve(!airBelow, airBelow && firmAbove.getAsBoolean())) {
            case ORDINARY -> firmBelow ? Anchor.FLOOR : null;
            case LAYER_UPWARD -> Anchor.CEILING;
            case FALL -> null;
        };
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
