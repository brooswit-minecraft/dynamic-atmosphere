package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtmosphereGridTest {
    @Test
    void reusedFaceSlotSeesRemovalAndReplacementFromCapacityCallback() {
        var grid = new AtmosphereGrid<String>(tick -> tick);
        var source = key(15, 0, 0);
        var acrossRegion = key(16, 0, 0);
        grid.set(source, 400, 0, 512);
        grid.set(acrossRegion, 32, 10, 512);
        boolean[] replaced = {false};
        var pass = grid.spread(0, cell -> {
            if (!replaced[0]) {
                replaced[0] = true;
                grid.remove(acrossRegion);
                grid.set(acrossRegion, 200, 10, 512);
            }
            return cell.equals(source) || cell.equals(acrossRegion) ? 512 : 0;
        });
        assertEquals(100, pass.moved());
        assertEquals(300, amount(grid, source));
        assertEquals(300, amount(grid, acrossRegion));
        assertEquals(0, grid.spread(10, capacities(Map.of(source, 512, acrossRegion, 512))).moved());
    }

    @Test
    void everyFlatSlotIsDistinctAndPartialChunkUnloadPreservesOtherCells() {
        var grid = new AtmosphereGrid<String>();
        for (int y = -16; y < 0; y++)
            for (int z = 0; z < 16; z++)
                for (int x = 0; x <= 16; x++)
                    grid.set(key(x, y, z), 1 + x + 17 * (z + 16 * (y + 16)), 0, 512);
        // A Minecraft chunk covers four atmosphere cells horizontally.
        grid.retain(cell -> cell.key().x() >= 4 || cell.key().z() >= 4);
        for (int y = -16; y < 0; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x <= 16; x++) {
                    var cell = grid.get(key(x, y, z));
                    if (x < 4 && z < 4) assertNull(cell);
                    else assertEquals(1 + x + 17 * (z + 16 * (y + 16)), cell.amount());
                }
            }
        }
    }

    @Test
    void removalAndReinsertionJoinTheEndOfTheDueTickQueue() {
        var grid = new AtmosphereGrid<String>(tick -> tick + 1);
        var a = key(15, -1, 0);
        var b = key(16, -1, 0);
        grid.set(a, 100, 0, 512);
        grid.set(b, 100, 0, 512);
        grid.remove(a);
        grid.set(a, 200, 0, 512);
        var order = new ArrayList<AtmosphereGrid.CellKey<String>>();
        grid.spread(1, key -> 512, order::add, key -> true, (from, to) -> false);
        assertEquals(List.of(b, a), order);
        assertFalse(grid.hasDueWork(1));
        assertTrue(grid.hasDueWork(2));
    }

    @Test
    void sectionStorageSeparatesDimensionsAndReleasesEmptySections() {
        var grid = new AtmosphereGrid<String>();
        var a = key(-1, -1, -1);
        var b = key(0, 0, 0);
        var c = new AtmosphereGrid.CellKey<>("nether", -1, -1, -1);
        grid.set(a, 11, 0, 512);
        grid.set(b, 12, 0, 512);
        grid.set(c, 13, 0, 512);
        grid.set(a, 14, 0, 512);
        assertEquals(List.of(a, b, c), grid.cells().stream().map(AtmosphereGrid.Cell::key).toList());
        grid.remove(a);
        assertNull(grid.get(a));
        assertEquals(13, grid.get(c).amount());
        grid.set(a, 15, 0, 512);
        assertEquals(List.of(b, c, a), grid.cells().stream().map(AtmosphereGrid.Cell::key).toList());
        grid.clear();
        assertNull(grid.get(a));
        assertEquals(0, grid.size());
    }

    @Test
    void bulkRestoreDistributesWorkAcrossTwentyTicksAndRepeatsEachCellsPhase() {
        var grid = AtmosphereGrid.<String>staggered(t -> (Math.floorDiv(t, 20) + 1) * 20, "smoke");
        var visits = new java.util.HashMap<AtmosphereGrid.CellKey<String>, Long>();
        for (int i = 0; i < 3000; i++) {
            var key = key(i % 100 - 50, i / 100, 0);
            grid.restore(new AtmosphereGrid.Cell<>(key, 16, 512, 0, 0), 0);
        }
        for (long tick = 1; tick <= 40; tick++) {
            long now = tick;
            var result = grid.spread(tick, key -> 512, key -> {
                var previous = visits.put(key, now);
                if (now > 20) assertEquals(now - 20, previous.longValue());
            }, key -> true, (source, destination) -> false);
            assertTrue(result.sourcesProcessed() > 0 && result.sourcesProcessed() < 300);
            if (now == 20) assertEquals(3000, visits.size());
        }
    }

    @Test
    void multipleSourcesAreInvariantUnderHorizontalReflectionAndInsertionOrder() {
        var sources = List.of(key(1, 0, 0), key(-1, 0, 0), key(0, 0, 1), key(0, 0, -1));
        var forward = new AtmosphereGrid<String>();
        var reverse = new AtmosphereGrid<String>();
        for (var source : sources) forward.set(source, 300, 1, 512);
        for (var source : sources.reversed()) reverse.set(source, 300, 1, 512);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        forward.spread(due, ignored -> 512);
        reverse.spread(due, ignored -> 512);
        assertEquals(amounts(forward), amounts(reverse));
        for (var cell : forward.cells()) {
            var pos = cell.key();
            assertEquals(cell.amount(), amount(forward, key(pos.z(), pos.y(), pos.x())));
            assertEquals(cell.amount(), amount(forward, key(-pos.x(), pos.y(), pos.z())));
        }
        assertEquals(1200, total(forward));
        assertEquals(1200, total(reverse));
    }

    @Test
    void competingSourcesShareDestinationCapacityWithoutOrderBiasOrOverflow() {
        var grid = new AtmosphereGrid<String>();
        var center = key(0, 0, 0);
        var sources = List.of(key(1, 0, 0), key(-1, 0, 0), key(0, 1, 0), key(0, -1, 0),
            key(0, 0, 1), key(0, 0, -1));
        for (var source : sources) grid.set(source, 512, 1, 512);
        var result = grid.spread(AtmosphereGridLayout.nextSimulationTick(1),
            cell -> cell.equals(center) ? 100 : sources.contains(cell) ? 512 : 0);
        assertEquals(96, amount(grid, center));
        for (var source : sources) assertEquals(496, amount(grid, source));
        assertEquals(3072, total(grid));
        assertEquals(0, result.overflowMoved());
        assertTrue(grid.cells().stream().allMatch(cell -> cell.amount() <= cell.capacity()));
    }

    @Test
    void afterSpreadRunsAfterOverflowAndSharesTheProcessedSourceBudget() {
        var grid = new AtmosphereGrid<String>();
        var source = key(0, 0, 0);
        var east = key(1, 0, 0);
        var farEast = key(2, 0, 0);
        grid.set(source, 1536, 1, 512);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        var result = grid.spread(due, capacities(Map.of(source, 512, east, 512, farEast, 512)),
            cell -> { }, cell -> true, (from, to) -> true, cell -> {
                assertEquals(512, amount(grid, farEast));
                assertEquals(1536, total(grid));
            });
        assertEquals(512, result.overflowMoved());

        var bounded = new AtmosphereGrid<String>();
        for (int i = 0; i < 2050; i++) bounded.set(key(i * 3, 0, 0), 100, 1, 512);
        var calls = new ArrayList<AtmosphereGrid.CellKey<String>>();
        ToIntFunction<AtmosphereGrid.CellKey<String>> capacity = cell -> cell.x() % 3 == 0 ? 512 : 0;
        var first = bounded.spread(due, capacity, cell -> { }, cell -> true, (from, to) -> true, calls::add);
        assertEquals(2048, calls.size());
        assertTrue(first.workRemaining());
        bounded.spread(due, capacity, cell -> { }, cell -> true, (from, to) -> true, calls::add);
        assertEquals(2050, calls.size());
        assertEquals(2050, new HashSet<>(calls).size());
        assertEquals(205000, total(bounded));
    }

    @Test
    void limitedSourceSpreadsSymmetricallyAcrossHorizontalAxes() {
        var grid = new AtmosphereGrid<String>();
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        grid.set(key(0, 0, 0), 300, 1, 512);
        grid.set(key(0, 1, 0), 300, due, 512);

        grid.spread(due, ignored -> 512);

        int east = amount(grid, key(1, 0, 0));
        assertTrue(east > 0);
        assertEquals(east, amount(grid, key(-1, 0, 0)));
        assertEquals(east, amount(grid, key(0, 0, 1)));
        assertEquals(east, amount(grid, key(0, 0, -1)));
        assertEquals(600, total(grid));
        assertTrue(grid.cells().stream().allMatch(cell -> cell.amount() <= cell.capacity()));
    }

    @Test
    void afterSpreadSeesCompletedTransportAndCanRemoveSourceBeforeRescheduling() {
        var grid = new AtmosphereGrid<String>();
        var source = key(0, 0, 0);
        var east = key(1, 0, 0);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        grid.set(source, 600, 1, 512);
        var calls = new ArrayList<String>();
        var capacity = capacities(Map.of(source, 512, east, 512));
        var result = grid.spread(due, capacity, cell -> calls.add("before"), cell -> true,
            (from, to) -> true, cell -> {
                calls.add("after");
                assertEquals(source, cell);
                assertEquals(300, amount(grid, source));
                assertEquals(300, amount(grid, east));
                grid.remove(source);
            });
        assertEquals(List.of("before", "after"), calls);
        assertEquals(1, result.sourcesProcessed());
        var next = new ArrayList<AtmosphereGrid.CellKey<String>>();
        grid.spread(AtmosphereGridLayout.nextSimulationTick(due), capacity, next::add);
        assertEquals(List.of(east), next);
    }

    @Test
    void afterSpreadIncludesConsolidatedSourcesButSkipsUnselectedSources() {
        var grid = cohesive(5);
        var source = key(0, 0, 0);
        var east = key(1, 0, 0);
        var skipped = key(5, 0, 0);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        grid.set(source, 5, 1, 512);
        grid.set(east, 20, due, 512);
        grid.set(skipped, 100, 1, 512);
        var calls = new ArrayList<AtmosphereGrid.CellKey<String>>();
        grid.spread(due, capacities(Map.of(source, 512, east, 512, skipped, 512)),
            cell -> { }, cell -> !cell.equals(skipped), (from, to) -> true, cell -> {
                calls.add(cell);
                assertNull(grid.get(source));
                assertEquals(25, amount(grid, east));
            });
        assertEquals(List.of(source), calls);
        assertEquals(125, total(grid));
    }

    @Test
    void beforeSpreadHookSharesTheOrdinarySimulationSkipDecision() {
        var grid = new AtmosphereGrid<String>();
        var source = key(0, 0, 0);
        var east = key(1, 0, 0);
        grid.set(source, 600, 1, 512);
        var cap = capacities(Map.of(source, 512, east, 512));
        var calls = new ArrayList<Long>();
        for (long tick : new long[] {200, 200, 399, 400}) {
            grid.spread(tick, cap, cell -> {
                    if (!cell.equals(source)) return;
                    calls.add(tick);
                    int moved = AtmosphereFanTransport.movableAmount(128, amount(grid, source),
                        amount(grid, east), 512, true);
                    grid.set(east, amount(grid, east) + moved, tick, 512);
                    grid.set(source, amount(grid, source) - moved, tick, 512);
                }, cell -> false, (from, to) -> true);
        }
        assertTrue(calls.isEmpty());
        assertEquals(0, amount(grid, east));
        assertEquals(600, amount(grid, source));
        assertEquals(600, total(grid));
    }

    @Test
    void selectedPreDistributionTransferOccursBeforeNormalDistribution() {
        var grid = new AtmosphereGrid<String>();
        var source = key(0, 0, 0);
        var east = key(1, 0, 0);
        grid.set(source, 600, 1, 512);
        var calls = new ArrayList<AtmosphereGrid.CellKey<String>>();
        grid.spread(200, capacities(Map.of(source, 512, east, 512)), cell -> {
            calls.add(cell);
            int moved = AtmosphereFanTransport.movableAmount(128, amount(grid, source),
                amount(grid, east), 512, true);
            assertEquals(128, moved);
            grid.set(source, amount(grid, source) - moved, 200, 512);
            grid.set(east, amount(grid, east) + moved, 200, 512);
            assertEquals(128, amount(grid, east));
        }, cell -> true, (from, to) -> true);
        assertEquals(List.of(source), calls);
        assertEquals(300, amount(grid, source));
        assertEquals(300, amount(grid, east));
        assertEquals(600, total(grid));
    }

    @Test
    void skippedSourceWaitsForNextNormalTurnWithoutDoingSimulationWork() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        var source = key(0, 0, 0);
        grid.set(source, 500, 1, 512);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        var called = new ArrayList<AtmosphereGrid.CellKey<String>>();
        var result = grid.spread(due, cell -> {
            throw new AssertionError("Skipped source must not query capacity");
        }, called::add, cell -> false);
        assertEquals(0, result.sourcesProcessed());
        assertEquals(500, amount(grid, source));
        assertTrue(called.isEmpty());
        assertFalse(result.workRemaining());
        assertEquals(0, grid.spread(due, capacities(Map.of(source, 512)), called::add).sourcesProcessed());
        assertEquals(1, grid.spread(AtmosphereGridLayout.nextSimulationTick(due),
            capacities(Map.of(source, 512)), called::add).sourcesProcessed());
        assertEquals(List.of(source), called);
    }

    @Test
    void beforeSpreadCallbackRunsOnlyWhenSourceIsDueAndBeforeMaterialIsRead() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        var source = key(0, 0, 0);
        grid.set(source, 500, 1, 512);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        var called = new ArrayList<AtmosphereGrid.CellKey<String>>();
        java.util.function.Consumer<AtmosphereGrid.CellKey<String>> callback = cell -> {
            called.add(cell);
            grid.set(cell, grid.get(cell).amount() - 100, due, 512);
        };
        var capacityAt = capacities(Map.of(source, 512));

        assertEquals(0, grid.spread(due - 1, capacityAt, callback).sourcesProcessed());
        assertTrue(called.isEmpty());
        assertEquals(1, grid.spread(due, capacityAt, callback).sourcesProcessed());
        assertEquals(List.of(source), called);
        assertEquals(400, amount(grid, source));
        assertEquals(0, grid.spread(due, capacityAt, callback).sourcesProcessed());
        assertEquals(List.of(source), called);
    }

    @Test
    void beforeSpreadCallbackSharesTheConfiguredSourceBudget() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        Set<AtmosphereGrid.CellKey<String>> expected = new HashSet<>();
        for (int x = 0; x < 2050; x++) {
            var source = key(x * 3, 0, 0);
            expected.add(source);
            grid.set(source, 1, 1, 512);
        }
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        var called = new ArrayList<AtmosphereGrid.CellKey<String>>();
        ToIntFunction<AtmosphereGrid.CellKey<String>> capacityAt = cell -> cell.x() % 3 == 0 ? 512 : 0;

        var first = grid.spread(due, capacityAt, called::add);
        assertEquals(2048, first.sourcesProcessed());
        assertEquals(2048, called.size());
        assertTrue(first.workRemaining());
        var second = grid.spread(due, capacityAt, called::add);
        assertEquals(2, second.sourcesProcessed());
        assertEquals(2050, called.size());
        assertEquals(expected, new HashSet<>(called));
        assertFalse(second.workRemaining());
        grid.spread(due, capacityAt, called::add);
        assertEquals(2050, called.size());
    }

    @Test
    void callbackCanConsumeEntireSourceWithoutResurrectionOrStaleCallback() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        var source = key(0, 0, 0);
        var removedBeforeDue = key(10, 0, 0);
        grid.set(source, 1, 1, 512);
        grid.set(removedBeforeDue, 1, 1, 512);
        grid.remove(removedBeforeDue);
        grid.drainDirtyKeys();
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        var called = new ArrayList<AtmosphereGrid.CellKey<String>>();

        var result = grid.spread(due, ignored -> 512, cell -> {
            called.add(cell);
            grid.set(cell, 0, due, 512);
        });
        assertEquals(List.of(source), called);
        assertEquals(1, result.sourcesProcessed());
        assertEquals(0, result.moved());
        assertTrue(result.blockedCells().isEmpty());
        assertNull(grid.get(source));
        assertEquals(0, grid.size());
        assertEquals(Set.of(source), grid.drainDirtyKeys());
        assertEquals(0, grid.spread(AtmosphereGridLayout.nextSimulationTick(due), ignored -> 512, called::add).sourcesProcessed());
        assertEquals(List.of(source), called);
    }

    @Test
    void mapsNegativeBlockCoordinatesToWorldAlignedCells() {
        assertEquals(0, AtmosphereGrid.cellCoordinate(3));
        assertEquals(1, AtmosphereGrid.cellCoordinate(4));
        assertEquals(-1, AtmosphereGrid.cellCoordinate(-1));
        assertEquals(-2, AtmosphereGrid.cellCoordinate(-5));
    }

    @Test
    void sourceDeduplicationAllowsIndependentSourcesAndPressureAboveCapacity() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        AtmosphereGrid.CellKey<String> cell = key(0, 0, 0);
        Set<String> sources = new HashSet<>();

        assertTrue(AtmosphereGrid.emitSourceOnce(sources, "rain", grid, cell, 40, 1, 50));
        assertFalse(AtmosphereGrid.emitSourceOnce(sources, "rain", grid, cell, 40, 1, 50));
        assertTrue(AtmosphereGrid.emitSourceOnce(sources, "water", grid, cell, 20, 1, 50));
        assertEquals(60, amount(grid, cell));
    }

    @Test
    void spreadWaitsForCadenceThenEqualizesNormalizedFullness() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        AtmosphereGrid.CellKey<String> full = key(0, 0, 0);
        AtmosphereGrid.CellKey<String> half = key(1, 0, 0);
        grid.set(full, 384, 1, 512);

        long due = AtmosphereGridLayout.nextSimulationTick(1);
        assertEquals(0, grid.spread(due - 1, ignored -> 512).sourcesProcessed());
        AtmosphereGrid.SpreadResult<String> result = grid.spread(due, capacities(Map.of(full, 512, half, 256)));

        assertEquals(128, result.moved());
        assertEquals(256, amount(grid, full));
        assertEquals(128, amount(grid, half));
        assertEquals(384, total(grid));
    }

    /**
     * MINECRAFT-439 review fix: spreadOneHop's scratch buffers are pooled per-grid, and a nested
     * spread call (here, triggered from inside capacityAt, exactly the seam the review flagged)
     * must check out an independent frame instead of reusing the outer call's live one. Against
     * the single-shared-fields implementation this review caught, the nested call's
     * {@code localKeys.clear()} would clear the very Set the outer call's capacitySnapshot loop
     * is still iterating over, throwing ConcurrentModificationException. This proves both the
     * nested and outer spreads complete and each produces its own exact, uncorrupted result.
     */
    @Test
    void nestedSpreadFromCapacityAtChecksOutAnIndependentFrameAndBothProduceExactState() {
        // Identity cadence: a cell set() at tick T becomes due at that same tick T, so the
        // nested spread below can discover and process a newly-set source within one tick.
        AtmosphereGrid<String> grid = new AtmosphereGrid<>(tick -> tick);
        AtmosphereGrid.CellKey<String> outerFull = key(0, 0, 0);
        AtmosphereGrid.CellKey<String> outerHalf = key(1, 0, 0);
        AtmosphereGrid.CellKey<String> nestedFull = key(10, 0, 0);
        AtmosphereGrid.CellKey<String> nestedHalf = key(11, 0, 0);
        long tick = 0;
        grid.set(outerFull, 384, tick, 512);

        boolean[] nestedTriggered = {false};
        ToIntFunction<AtmosphereGrid.CellKey<String>> capacityAt = k -> {
            if (!nestedTriggered[0] && k.equals(outerFull)) {
                nestedTriggered[0] = true;
                grid.set(nestedFull, 384, tick, 512);
                var nestedResult = grid.spread(tick, capacities(Map.of(nestedFull, 512, nestedHalf, 256)));
                assertEquals(1, nestedResult.sourcesProcessed(), "the nested call must process exactly its own source");
                assertEquals(128, nestedResult.moved());
                assertEquals(256, amount(grid, nestedFull));
                assertEquals(128, amount(grid, nestedHalf));
            }
            return Map.of(outerFull, 512, outerHalf, 256).getOrDefault(k, 0);
        };

        var outerResult = grid.spread(tick, capacityAt);

        assertTrue(nestedTriggered[0], "the nested spread must actually have run");
        assertEquals(1, outerResult.sourcesProcessed(), "the outer call must still process exactly its own source");
        assertEquals(128, outerResult.moved());
        assertEquals(256, amount(grid, outerFull), "the outer call's own result must not be corrupted by the nested one");
        assertEquals(128, amount(grid, outerHalf));
        assertEquals(768, total(grid), "both pairs' material (384 + 384) must be fully conserved");
    }

    @Test
    void insertionOnCadenceBoundaryWaitsForNextGlobalBoundary() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        long inserted = AtmosphereGridLayout.nextSimulationTick(0);
        long due = AtmosphereGridLayout.nextSimulationTick(inserted);
        grid.set(key(0, 0, 0), 40, inserted, 512);

        assertEquals(0, grid.spread(inserted, ignored -> 0).sourcesProcessed());
        assertEquals(0, grid.spread(due - 1, ignored -> 0).sourcesProcessed());
        assertEquals(1, grid.spread(due, ignored -> 0).sourcesProcessed());
    }

    @Test
    void separateMaterialGridCanUseItsOwnSimulationCadence() {
        AtmosphereGrid<String> independent = new AtmosphereGrid<>(tick -> tick + 7);
        AtmosphereGrid.CellKey<String> source = key(0, 0, 0);
        independent.set(source, 40, 10, 512);

        assertEquals(0, independent.spread(16, ignored -> 0).sourcesProcessed());
        assertEquals(1, independent.spread(17, ignored -> 0).sourcesProcessed());
    }

    @Test
    void ordinarySpreadIsOneHopAndCannotRespendIncomingMaterial() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        AtmosphereGrid.CellKey<String> west = key(-1, 0, 0);
        AtmosphereGrid.CellKey<String> center = key(0, 0, 0);
        grid.set(west, 700, 1, 512);
        grid.set(center, 1, 1, 512);

        grid.spread(AtmosphereGridLayout.nextSimulationTick(1), ignored -> 512);

        assertFalse(amounts(grid).containsKey(key(2, 0, 0)));
        assertEquals(701, total(grid));
    }

    @Test
    void integerRemainderStaysAtSourceAndMaterialIsConserved() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        AtmosphereGrid.CellKey<String> source = key(0, 0, 0);
        AtmosphereGrid.CellKey<String> east = key(1, 0, 0);
        AtmosphereGrid.CellKey<String> west = key(-1, 0, 0);
        grid.set(source, 10, 1, 512);

        grid.spread(AtmosphereGridLayout.nextSimulationTick(1), capacities(Map.of(source, 512, east, 512, west, 512)));

        assertEquals(4, amount(grid, source));
        assertEquals(3, amount(grid, east));
        assertEquals(3, amount(grid, west));
        assertEquals(10, total(grid));
    }

    @Test
    void dueWorkIsLimitedToConfiguredSourcesPerCall() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        for (int x = 0; x < 2050; x++) {
            grid.set(key(x * 3, 0, 0), 1, 1, 512);
        }

        AtmosphereGrid.SpreadResult<String> first = grid.spread(AtmosphereGridLayout.nextSimulationTick(1), key -> key.x() % 3 == 0 ? 512 : 0);
        AtmosphereGrid.SpreadResult<String> second = grid.spread(AtmosphereGridLayout.nextSimulationTick(1), key -> key.x() % 3 == 0 ? 512 : 0);

        assertEquals(2048, first.sourcesProcessed());
        assertTrue(first.workRemaining());
        assertEquals(2, second.sourcesProcessed());
        assertFalse(second.workRemaining());
        assertTrue(first.blockedCells().isEmpty());
    }

    @Test
    void loadedGridHasNoFixedGlobalCellCap() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        for (int x = 0; x < 1_100; x++) {
            assertTrue(grid.set(key(x, 0, 0), 1, 1, 512));
        }
        assertEquals(1_100, grid.size());
    }

    @Test
    void overflowResumesAcrossBudgetsUntilItFindsDistantRoom() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        AtmosphereGrid.CellKey<String> source = key(0, 0, 0);
        AtmosphereGrid.CellKey<String> room = key(600, 0, 0);
        grid.set(source, 1001, 1, 512);
        ToIntFunction<AtmosphereGrid.CellKey<String>> corridor = key -> {
            if (key.y() != 0 || key.z() != 0 || key.x() < 0 || key.x() > 600) {
                return 0;
            }
            return key.equals(room) ? 512 : 1;
        };

        AtmosphereGrid.SpreadResult<String> first = grid.spread(AtmosphereGridLayout.nextSimulationTick(1), corridor);
        assertTrue(first.searchLimited());
        assertFalse(first.mayBreakForPressure());

        AtmosphereGrid.SpreadResult<String> result = first;
        for (int attempt = 0; attempt < 10 && result.blockedOverflow() > 0; attempt++) {
            result = grid.redistributeOverflow(AtmosphereGridLayout.nextSimulationTick(1) + 1 + attempt, corridor, List.of(source));
            if (result.blockedOverflow() > 0) {
                assertTrue(result.searchLimited());
                assertFalse(result.mayBreakForPressure());
            }
        }
        assertEquals(0, result.blockedOverflow());
        assertEquals(401, amount(grid, room));
        assertEquals(1001, total(grid));
    }

    @Test
    void knownSolidEnclosureReportsPressureEligibleOverflow() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        AtmosphereGrid.CellKey<String> source = key(0, 0, 0);
        grid.set(source, 100, 1, 512);

        AtmosphereGrid.SpreadResult<String> result = grid.spread(AtmosphereGridLayout.nextSimulationTick(1), ignored -> 0);

        assertEquals(100, result.blockedOverflow());
        assertEquals(List.of(new AtmosphereGrid.BlockedCell<>(source, 100, true)), result.blockedCells());
        assertTrue(result.mayBreakForPressure());
        assertFalse(result.searchLimited());
    }

    @Test
    void unknownBoundaryDefersPressureBreakingAndRemainsRetryable() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        AtmosphereGrid.CellKey<String> source = key(0, 0, 0);
        AtmosphereGrid.CellKey<String> east = key(1, 0, 0);
        grid.set(source, 100, 1, 512);

        AtmosphereGrid.SpreadResult<String> unknown = grid.spread(AtmosphereGridLayout.nextSimulationTick(1), key -> key.equals(source) ? 0 : -1);
        assertTrue(unknown.searchLimited());
        assertFalse(unknown.mayBreakForPressure());

        AtmosphereGrid.SpreadResult<String> loaded = grid.redistributeOverflow(
            AtmosphereGridLayout.nextSimulationTick(1) + 1, capacities(Map.of(source, 0, east, 100)), List.of(source));
        assertEquals(100, loaded.overflowMoved());
        assertEquals(100, amount(grid, east));
    }

    @Test
    void emissionsAccumulateToStoredMaximumWithoutDiscardingPressure() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        AtmosphereGrid.CellKey<String> source = key(0, 0, 0);

        assertTrue(grid.emit(source, 400_000, 1, 512));
        assertTrue(grid.emit(source, 400_000, 2, 512));
        assertEquals(AtmosphereGrid.MAX_STORED_AMOUNT, amount(grid, source));
    }

    @Test
    void noPassiveDecayOccursWhenNothingCanSpread() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        AtmosphereGrid.CellKey<String> source = key(0, 0, 0);
        grid.set(source, 40, 1, 512);

        grid.spread(AtmosphereGridLayout.nextSimulationTick(1), capacities(Map.of(source, 512)));
        assertEquals(40, amount(grid, source));
    }

    @Test
    void tinySelectedSourceMovesWholeAmountIntoFullestStableOccupiedNeighbor() {
        AtmosphereGrid<String> grid = cohesive(5);
        var source = key(0, 0, 0);
        var west = key(-1, 0, 0);
        var east = key(1, 0, 0);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        grid.set(source, 5, 1, 512);
        grid.set(west, 20, due, 512);
        grid.set(east, 20, due, 512);
        grid.drainDirtyKeys();

        var result = grid.spread(due,
            capacities(Map.of(source, 512, west, 512, east, 512)));

        assertEquals(5, result.moved());
        assertNull(grid.get(source));
        assertEquals(25, amount(grid, west));
        assertEquals(20, amount(grid, east));
        assertEquals(45, total(grid));
        assertEquals(Set.of(source, west), grid.drainDirtyKeys());
    }

    @Test
    void tinyCleanupDoesNotMergeEqualSizedCells() {
        AtmosphereGrid<String> grid = cohesive(5);
        var source = key(0, 0, 0);
        var equal = key(1, 0, 0);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        grid.set(source, 5, 1, 512);
        grid.set(equal, 5, due, 512);
        grid.drainDirtyKeys();

        var result = grid.spread(due,
            capacities(Map.of(source, 512, equal, 512)));

        assertEquals(5, amount(grid, source));
        assertEquals(5, amount(grid, equal));
        assertEquals(10, total(grid));
        assertEquals(0, result.moved());
    }

    @Test
    void cohesionSetsTheLargestAmountThatStillMerges() {
        assertEquals(List.of(5, 4), eightBelowOneAbove(0));
        assertEquals(List.of(5, 4), eightBelowOneAbove(3));
        assertEquals(List.of(9, 0), eightBelowOneAbove(4));
        assertEquals(List.of(9, 0), eightBelowOneAbove(512));
    }

    /** The lower and upper amounts after one turn of a closed column that starts as 8 and 1. */
    private static List<Integer> eightBelowOneAbove(int cohesion) {
        var grid = cohesive(cohesion);
        var lower = key(0, 0, 0);
        var upper = key(0, 1, 0);
        grid.set(lower, 8, 1, 512);
        grid.set(upper, 1, 1, 512);
        grid.spread(AtmosphereGridLayout.nextSimulationTick(1), capacities(Map.of(lower, 512, upper, 512)));
        assertEquals(9, total(grid));
        return List.of(amount(grid, lower), amount(grid, upper));
    }

    private static AtmosphereGrid<String> cohesive(int units) {
        var grid = new AtmosphereGrid<String>();
        grid.cohesionUnits(units);
        return grid;
    }

    @Test
    void thinCellMergesIntoAFullerNeighborOnAnyOfTheSixFaces() {
        for (var fuller : List.of(key(1, 0, 0), key(-1, 0, 0), key(0, 1, 0), key(0, -1, 0), key(0, 0, 1), key(0, 0, -1))) {
            var grid = cohesive(5);
            var source = key(0, 0, 0);
            long due = AtmosphereGridLayout.nextSimulationTick(1);
            grid.set(source, 5, 1, 512);
            grid.set(fuller, 20, due, 512);

            assertEquals(5, grid.spread(due, capacities(Map.of(source, 512, fuller, 512))).moved());

            assertNull(grid.get(source), fuller.toString());
            assertEquals(25, amount(grid, fuller), fuller.toString());
        }
    }

    /** A thin source between a fuller east and west cell; the callback runs inside the cohesion step only. */
    private static AtmosphereGrid<String> cohesionWithCallback(
        AtmosphereGrid.CellKey<String> askedAbout, java.util.function.Consumer<AtmosphereGrid<String>> callback) {
        var grid = cohesive(5);
        var source = key(0, 0, 0);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        grid.set(source, 5, 1, 512);
        grid.set(key(1, 0, 0), 20, due, 512);
        grid.set(key(-1, 0, 0), 30, due, 512);
        var asked = new java.util.concurrent.atomic.AtomicInteger();
        grid.spread(due, cell -> {
            // The even spread asks about each cell once before the cohesion step asks again.
            if (cell.equals(askedAbout) && asked.incrementAndGet() == 2) callback.accept(grid);
            return grid.get(cell) == null ? -1 : 512;
        });
        assertTrue(asked.get() >= 2, "the callback never ran");
        return grid;
    }

    @Test
    void cohesionReadsANeighborThatAnEarlierCapacityCallbackReplaced() {
        var grid = cohesionWithCallback(key(1, 0, 0), g -> {
            g.remove(key(-1, 0, 0));
            g.set(key(-1, 0, 0), 50, 1, 512);
        });

        assertEquals(75, total(grid));
        assertEquals(55, amount(grid, key(-1, 0, 0)));
        assertNull(grid.get(key(0, 0, 0)));
    }

    @Test
    void cohesionLeavesTheSourceWhenItsChoiceChangesBeforeTheMerge() {
        var west = key(-1, 0, 0);
        var source = key(0, 0, 0);

        var replaced = cohesionWithCallback(west, g -> g.set(west, 50, 1, 512));
        assertEquals(List.of(5, 20, 50), List.of(amount(replaced, source), amount(replaced, key(1, 0, 0)), amount(replaced, west)));

        var removed = cohesionWithCallback(west, g -> g.remove(west));
        assertNull(removed.get(west));
        assertEquals(25, total(removed), "the source merges east instead");
        assertEquals(25, amount(removed, key(1, 0, 0)));

        var fed = cohesionWithCallback(west, g -> g.emit(source, 3, 1, 512));
        assertEquals(List.of(8, 20, 30), List.of(amount(fed, source), amount(fed, key(1, 0, 0)), amount(fed, west)));
    }

    @Test
    void cohesionStaysPutWhenTheWayToItsChoiceClosesBeforeTheMerge() {
        var source = key(0, 0, 0);
        var below = key(0, -1, 0);
        var side = key(0, 0, 1);  // looked at after the cell below
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        for (boolean closes : new boolean[] {false, true}) {
            // The barrier below shuts while a side is asked for its room, or during the last check of the room below.
            for (var askedAbout : List.of(side, below)) {
                var grid = cohesive(5);
                grid.set(source, 5, 1, 512);
                grid.set(below, 30, due, 512);
                grid.set(side, 20, due, 512);
                var asked = new java.util.concurrent.atomic.AtomicInteger();
                var open = new java.util.concurrent.atomic.AtomicBoolean(true);
                int turn = askedAbout.equals(side) ? 2 : 3;
                grid.spread(due, cell -> {
                    if (cell.equals(askedAbout) && asked.incrementAndGet() == turn && closes) open.set(false);
                    return grid.get(cell) == null ? -1 : 512;
                }, ignored -> { }, ignored -> true, (from, to) -> to.y() >= from.y() || open.get());

                assertEquals(!closes, open.get());
                assertEquals(55, total(grid));
                assertEquals(closes ? 30 : 35, amount(grid, below));
                assertEquals(20, amount(grid, side));
                if (closes) assertEquals(5, amount(grid, source));
                else assertNull(grid.get(source));
            }
        }
    }

    @Test
    void cohesionNeverLosesOrOverfillsAnything() {
        for (int cohesion : List.of(0, 1, 5, 32, 64, 512)) {
            var random = new java.util.Random(cohesion);
            var grid = cohesive(cohesion);
            var room = new java.util.HashMap<AtmosphereGrid.CellKey<String>, Integer>();
            for (int x = 0; x < 6; x++) for (int y = 0; y < 6; y++) for (int z = 0; z < 6; z++) {
                var cell = key(x, y, z);
                // Solid, partly open and open cells; everything outside the box is unloaded.
                room.put(cell, List.of(0, 40, 256, 512, 512).get(random.nextInt(5)));
                int amount = Math.min(room.get(cell), random.nextInt(60));
                if (amount > 0) grid.set(cell, amount, 1, room.get(cell));
            }
            int before = total(grid);
            long tick = 1;
            for (int turn = 0; turn < 200; turn++) {
                tick = AtmosphereGridLayout.nextSimulationTick(tick);
                grid.spread(tick, cell -> room.getOrDefault(cell, -1));
                assertEquals(before, total(grid), "cohesion " + cohesion + " turn " + turn);
                for (var cell : grid.cells())
                    assertTrue(cell.amount() <= room.getOrDefault(cell.key(), 0), cell.toString());
            }
        }
    }

    @Test
    void tinyCleanupRetainsSourceWithoutWholeAmountRoomOrKnownOccupiedNeighbor() {
        AtmosphereGrid<String> grid = cohesive(5);
        var source = key(0, 0, 0);
        var full = key(1, 0, 0);
        var unknown = key(-1, 0, 0);
        var empty = key(0, 1, 0);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        grid.set(source, 5, 1, 512);
        grid.set(full, 510, due, 512);
        grid.set(unknown, 100, due, 512);
        grid.drainDirtyKeys();

        var result = grid.spread(due, key -> {
            if (key.equals(source)) return 512;
            if (key.equals(full)) return 512;
            if (key.equals(unknown)) return -1;
            if (key.equals(empty)) return 512;
            return 0;
        });

        assertEquals(5, amount(grid, source));
        assertEquals(510, amount(grid, full));
        assertEquals(100, amount(grid, unknown));
        assertNull(grid.get(empty));
        assertEquals(615, total(grid));
        assertEquals(0, result.moved());
    }

    @Test
    void tinyCleanupOnlyExaminesTheBoundedSelectedSourceSet() {
        AtmosphereGrid<String> grid = cohesive(5);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        for (int x = 0; x < 2049; x++) {
            grid.set(key(x * 3, 0, 0), 5, 1, 512);
        }
        for (int x = 0; x < 2049; x++) {
            grid.set(key(x * 3 + 1, 0, 0), 20, due, 512);
        }

        var first = grid.spread(due, key -> grid.get(key) == null ? 0 : 512);

        assertEquals(2048, first.sourcesProcessed());
        assertEquals(1, grid.cells().stream()
            .filter(cell -> cell.amount() == 5)
            .count());
        assertTrue(first.workRemaining());
        assertEquals(51_225, total(grid));
    }

    @Test
    void directedTransferRuleBlocksOnlyDownwardOrdinarySpread() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        var source = key(0, 0, 0);
        var below = key(0, -1, 0);
        var east = key(1, 0, 0);
        grid.set(source, 600, 1, 512);

        grid.spread(AtmosphereGridLayout.nextSimulationTick(1),
            capacities(Map.of(source, 512, below, 512, east, 512)),
            ignored -> { }, ignored -> true,
            (from, to) -> to.y() >= from.y());

        assertNull(grid.get(below));
        assertEquals(300, amount(grid, source));
        assertEquals(300, amount(grid, east));
        assertEquals(600, total(grid));
    }

    @Test
    void prohibitedDownwardUnknownDoesNotMakeOverflowSearchLimited() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        var source = key(0, 0, 0);
        var below = key(0, -1, 0);
        grid.set(source, 513, 1, 512);

        var result = grid.spread(AtmosphereGridLayout.nextSimulationTick(1), key -> {
            if (key.equals(source)) return 512;
            if (key.equals(below)) return -1;
            return 0;
        }, ignored -> { }, ignored -> true, (from, to) -> to.y() >= from.y());

        assertFalse(result.searchLimited());
        assertTrue(result.mayBreakForPressure());
        assertEquals(1, result.blockedOverflow());
        assertEquals(513, amount(grid, source));
    }

    @Test
    void directedTransferRuleAlsoBlocksDownwardTinyCleanup() {
        AtmosphereGrid<String> grid = cohesive(5);
        var source = key(0, 0, 0);
        var below = key(0, -1, 0);
        long due = AtmosphereGridLayout.nextSimulationTick(1);
        grid.set(source, 5, 1, 512);
        grid.set(below, 20, due, 512);

        grid.spread(due, capacities(Map.of(source, 512, below, 512)),
            ignored -> { }, ignored -> true, (from, to) -> to.y() >= from.y());

        assertEquals(5, amount(grid, source));
        assertEquals(20, amount(grid, below));
        assertEquals(25, total(grid));
    }

    @Test
    void dirtyDrainAndRestoreSupportChunkPersistenceWithoutFullScans() {
        AtmosphereGrid<String> grid = new AtmosphereGrid<>();
        AtmosphereGrid.CellKey<String> source = key(2, 3, 4);
        AtmosphereGrid.Cell<String> persisted = new AtmosphereGrid.Cell<>(source, 2_000, 500, 9, 10);

        assertTrue(grid.restore(persisted, 20));
        assertEquals(Set.of(source), grid.drainDirtyKeys());
        assertTrue(grid.drainDirtyKeys().isEmpty());
        assertEquals(2_000, grid.get(source).amount());
        assertEquals(9, grid.get(source).lastEmissionTick());
        assertEquals(10, grid.get(source).lastUpdateTick());

        grid.remove(source);
        assertNull(grid.get(source));
        assertEquals(Set.of(source), grid.drainDirtyKeys());
    }

    private static ToIntFunction<AtmosphereGrid.CellKey<String>> capacities(
        Map<AtmosphereGrid.CellKey<String>, Integer> capacities
    ) {
        return key -> capacities.getOrDefault(key, 0);
    }

    private static AtmosphereGrid.CellKey<String> key(int x, int y, int z) {
        return new AtmosphereGrid.CellKey<>("overworld", x, y, z);
    }

    private static int amount(AtmosphereGrid<String> grid, AtmosphereGrid.CellKey<String> key) {
        return amounts(grid).getOrDefault(key, 0);
    }

    private static Map<AtmosphereGrid.CellKey<String>, Integer> amounts(AtmosphereGrid<String> grid) {
        return grid.cells().stream().collect(Collectors.toMap(AtmosphereGrid.Cell::key, AtmosphereGrid.Cell::amount));
    }

    private static int total(AtmosphereGrid<String> grid) {
        return grid.cells().stream().mapToInt(AtmosphereGrid.Cell::amount).sum();
    }
}
