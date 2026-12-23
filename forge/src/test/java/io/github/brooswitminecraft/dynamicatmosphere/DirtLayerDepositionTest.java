package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.dynamicatmosphere.DirtLayerDeposition.Choice;
import io.github.brooswitminecraft.dynamicatmosphere.DirtLayerDeposition.Placement;
import io.github.brooswitminecraft.dynamicatmosphere.DirtLayerDeposition.Spot;
import io.github.brooswitminecraft.layeredslopes.Anchor;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DirtLayerDepositionTest {
    private static final Placement NEW_FLOOR = new Placement(Anchor.FLOOR, 1, false);
    private static final Placement NEW_CEILING = new Placement(Anchor.CEILING, 1, false);

    @Test
    void emptyPositionWithSupportBelowGetsOneFloorLayer() {
        assertEquals(Optional.of(NEW_FLOOR), DirtLayerDeposition.placementAt(Spot.air(true, false)));
        // Support below wins over support above, as in Layered Blocks' own anchor rule.
        assertEquals(Optional.of(NEW_FLOOR), DirtLayerDeposition.placementAt(Spot.air(true, true)));
    }

    @Test
    void emptyPositionSupportedOnlyAboveGetsOneCeilingLayer() {
        assertEquals(Optional.of(NEW_CEILING), DirtLayerDeposition.placementAt(Spot.air(false, true)));
    }

    @Test
    void unsupportedEmptyPositionGetsNothing() {
        assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(Spot.air(false, false)));
    }

    @Test
    void existingDirtLayerTakesExactlyOneMoreLayerAndKeepsItsAnchor() {
        assertEquals(Optional.of(new Placement(Anchor.FLOOR, 2, true)),
            DirtLayerDeposition.placementAt(Spot.dirtLayer(Anchor.FLOOR, 1)));
        assertEquals(Optional.of(new Placement(Anchor.CEILING, 8, true)),
            DirtLayerDeposition.placementAt(Spot.dirtLayer(Anchor.CEILING, 7)));
        assertEquals(Optional.of(new Placement(Anchor.FLOOR, 16, true)),
            DirtLayerDeposition.placementAt(Spot.dirtLayer(Anchor.FLOOR, 15)));
    }

    @Test
    void fullDirtStackIsNeverAddedTo() {
        assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(Spot.dirtLayer(Anchor.FLOOR, 16)));
        assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(Spot.dirtLayer(Anchor.CEILING, 16)));
    }

    @Test
    void otherBlocksAndFluidsAreNeverWritten() {
        assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(Spot.other()));
    }

    @Test
    void fluidOrAirNeighbourNeverSupportsANewLayer() {
        assertTrue(DirtLayerDeposition.supports(false, false));   // solid block, existing gravel, etc.
        assertFalse(DirtLayerDeposition.supports(true, false));   // air
        assertFalse(DirtLayerDeposition.supports(false, true));   // water, lava, waterlogged block
    }

    @Test
    void scanTakesFirstEligiblePositionAndStopsReading() {
        List<Spot> cell = List.of(
            Spot.other(),                        // occupied, e.g. stone or placed gravel
            Spot.air(false, false),              // floating
            Spot.dirtLayer(Anchor.FLOOR, 16),    // full stack
            Spot.air(false, true),               // ceiling spot: first eligible
            Spot.air(true, false));
        List<Integer> read = new ArrayList<>();
        Optional<Choice> choice = DirtLayerDeposition.firstEligible(cell.size(), index -> {
            read.add(index);
            return cell.get(index);
        });
        assertEquals(Optional.of(new Choice(3, NEW_CEILING)), choice);
        assertEquals(List.of(0, 1, 2, 3), read);
    }

    @Test
    void stackingIsChosenWhenTheMatchingLayerComesFirst() {
        List<Spot> cell = List.of(Spot.dirtLayer(Anchor.FLOOR, 4), Spot.air(true, false));
        assertEquals(Optional.of(new Choice(0, new Placement(Anchor.FLOOR, 5, true))),
            DirtLayerDeposition.firstEligible(cell.size(), cell::get));
    }

    @Test
    void cellWithNoEligiblePositionDepositsNothing() {
        List<Spot> cell = List.of(Spot.other(), Spot.air(false, false), Spot.dirtLayer(Anchor.FLOOR, 16));
        assertEquals(Optional.empty(), DirtLayerDeposition.firstEligible(cell.size(), cell::get));
    }

    @Test
    void dustIsDebitedOnlyAfterASuccessfulPlacement() {
        AtomicInteger debits = new AtomicInteger();
        AtomicInteger restores = new AtomicInteger();

        assertFalse(DirtLayerDeposition.commit(() -> false,
            () -> { debits.incrementAndGet(); return true; }, restores::incrementAndGet));
        assertEquals(0, debits.get());
        assertEquals(0, restores.get());

        assertTrue(DirtLayerDeposition.commit(() -> true,
            () -> { debits.incrementAndGet(); return true; }, restores::incrementAndGet));
        assertEquals(1, debits.get());
        assertEquals(0, restores.get());
    }

    @Test
    void failedDebitRestoresThePreviousBlock() {
        AtomicInteger restores = new AtomicInteger();
        assertFalse(DirtLayerDeposition.commit(() -> true, () -> false, restores::incrementAndGet));
        assertEquals(1, restores.get());
    }

    @Test
    void positionsFollowTheCellsYThenZThenXScanOrder() {
        BlockPos origin = new BlockPos(8, 64, -4);
        assertEquals(origin, DustTransformations.positionAt(origin, 0, 4));
        assertEquals(origin.offset(1, 0, 0), DustTransformations.positionAt(origin, 1, 4));
        assertEquals(origin.offset(0, 0, 1), DustTransformations.positionAt(origin, 4, 4));
        assertEquals(origin.offset(0, 1, 0), DustTransformations.positionAt(origin, 16, 4));
        assertEquals(origin.offset(3, 3, 3), DustTransformations.positionAt(origin, 63, 4));
    }
}
