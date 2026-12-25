package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.dynamicatmosphere.DirtLayerDeposition.Choice;
import io.github.brooswitminecraft.dynamicatmosphere.DirtLayerDeposition.Placement;
import io.github.brooswitminecraft.dynamicatmosphere.DirtLayerDeposition.Spot;
import io.github.brooswitminecraft.layeredslopes.Anchor;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DirtLayerDepositionTest {
    private static final Placement NEW_FLOOR = new Placement(Anchor.FLOOR, 1, false);
    private static final Placement NEW_CEILING = new Placement(Anchor.CEILING, 1, false);

    @Test
    void aLayerGoesOnlyWhereItWouldStay() {
        assertEquals(Optional.of(NEW_FLOOR), DirtLayerDeposition.placementAt(Spot.air(Anchor.FLOOR)));
        assertEquals(Optional.of(NEW_CEILING), DirtLayerDeposition.placementAt(Spot.air(Anchor.CEILING)));
        assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(Spot.air(null)));
    }

    /** Layered Blocks rests a layer on anything below it, so a roof counts only over air. */
    @Test
    void floorNeedsAFullFaceAndARoofNeedsAirBelow() {
        BooleanSupplier neverAsked = () -> { throw new AssertionError("a block below already decides"); };
        assertEquals(Anchor.FLOOR, DirtLayerDeposition.held(false, true, neverAsked));
        // A plant, fence, slab, thin layer, water or waterlogged block below, whatever is above.
        assertNull(DirtLayerDeposition.held(false, false, neverAsked));
        assertEquals(Anchor.CEILING, DirtLayerDeposition.held(true, false, () -> true));
        assertNull(DirtLayerDeposition.held(true, false, () -> false));
    }

    @Test
    void existingDirtLayerTakesExactlyOneMoreLayerAndKeepsItsAnchor() {
        assertEquals(Optional.of(new Placement(Anchor.FLOOR, 2, true)),
            DirtLayerDeposition.placementAt(Spot.dirtLayer(Anchor.FLOOR, 1, Anchor.FLOOR)));
        assertEquals(Optional.of(new Placement(Anchor.CEILING, 8, true)),
            DirtLayerDeposition.placementAt(Spot.dirtLayer(Anchor.CEILING, 7, Anchor.CEILING)));
        assertEquals(Optional.of(new Placement(Anchor.FLOOR, 16, true)),
            DirtLayerDeposition.placementAt(Spot.dirtLayer(Anchor.FLOOR, 15, Anchor.FLOOR)));
    }

    @Test
    void fullDirtStackIsNeverAddedTo() {
        assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(Spot.dirtLayer(Anchor.FLOOR, 16, Anchor.FLOOR)));
        assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(Spot.dirtLayer(Anchor.CEILING, 16, Anchor.CEILING)));
    }

    @Test
    void otherBlocksAndFluidsAreNeverWritten() {
        assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(Spot.other()));
    }

    @Test
    void aStackThatLostItsSideDoesNotGrow() {
        for (Anchor anchor : Anchor.values()) for (int layers = 1; layers < 16; layers++) {
            Anchor other = anchor == Anchor.FLOOR ? Anchor.CEILING : Anchor.FLOOR;
            assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(Spot.dirtLayer(anchor, layers, null)));
            assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(Spot.dirtLayer(anchor, layers, other)));
        }
    }

    @Test
    void scanTakesFirstEligiblePositionAndStopsReading() {
        List<Spot> cell = List.of(
            Spot.other(),                        // occupied, e.g. stone or placed gravel
            Spot.air(null),                      // floating, or over a plant
            Spot.dirtLayer(Anchor.FLOOR, 16, Anchor.FLOOR), // full stack
            Spot.air(Anchor.CEILING),            // ceiling spot: first eligible
            Spot.air(Anchor.FLOOR));
        List<Integer> read = new ArrayList<>();
        Optional<Choice<Placement>> choice = DirtLayerDeposition.firstEligible(cell.size(), index -> {
            read.add(index);
            return DirtLayerDeposition.placementAt(cell.get(index));
        });
        assertEquals(Optional.of(new Choice<>(3, NEW_CEILING)), choice);
        assertEquals(List.of(0, 1, 2, 3), read);
    }

    @Test
    void stackingIsChosenWhenTheMatchingLayerComesFirst() {
        List<Spot> cell = List.of(Spot.dirtLayer(Anchor.FLOOR, 4, Anchor.FLOOR), Spot.air(Anchor.FLOOR));
        assertEquals(Optional.of(new Choice<>(0, new Placement(Anchor.FLOOR, 5, true))),
            DirtLayerDeposition.firstEligible(cell.size(), index -> DirtLayerDeposition.placementAt(cell.get(index))));
    }

    @Test
    void cellWithNoEligiblePositionDepositsNothing() {
        List<Spot> cell = List.of(Spot.other(), Spot.air(null), Spot.dirtLayer(Anchor.FLOOR, 16, Anchor.FLOOR));
        assertEquals(Optional.empty(), DirtLayerDeposition.firstEligible(cell.size(), index -> DirtLayerDeposition.placementAt(cell.get(index))));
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

    /** Layered Blocks gives its layers no water state, but one that held any would be left alone. */
    @Test
    void anythingHoldingAFluidIsNeverAPlaceForALayer() {
        ForgeCapacityBlockClassifierTest.bootstrap();
        var pos = new BlockPos(0, 64, 0);
        var host = Blocks.OAK_SLAB;
        var wet = host.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true);
        assertEquals(Spot.other(), BlockDeposition.spot(EmptyBlockGetter.INSTANCE, pos, wet, host));
        assertEquals(Spot.other(), BlockDeposition.spot(EmptyBlockGetter.INSTANCE, pos, Blocks.WATER.defaultBlockState(), host));
        assertEquals(Spot.air(null), BlockDeposition.spot(EmptyBlockGetter.INSTANCE, pos, Blocks.AIR.defaultBlockState(), host));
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
