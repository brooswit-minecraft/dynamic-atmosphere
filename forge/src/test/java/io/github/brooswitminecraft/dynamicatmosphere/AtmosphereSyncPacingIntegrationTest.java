package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.dynamicatmosphere.client.AtmosphereClientCache;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-436 review (first round, updated third round): deterministic planner-to-paced-queue-
 * to-client coverage, driving the REAL {@link AtmosphereSyncPlanner}, {@link PacedSyncQueue}, and
 * (where the scenario calls for client-visible state) the real {@link AtmosphereClientCache} --
 * rather than only the synthetic batch types {@code PacedSyncQueueTest} uses to isolate the
 * queue's own mechanics. {@link #syncOnce} mirrors {@code ForgeAtmospherePrototype.syncPlayer}'s
 * idle/genuine-change planning gate exactly (see that method's doc), now using {@link
 * AtmosphereSyncPlanner#planChunks}/{@link AtmosphereSyncPlanner#wouldForceResetChunked} -- the
 * chunk-revision-aware API production switched to in the third review round -- so these tests
 * exercise the actual current production composition, not a superseded one. Chunk-level
 * incrementality itself (skipping unchanged chunks) is covered separately and more directly by
 * {@code AtmosphereSyncPlannerChunkedTest}; these tests model everything as a single pseudo-chunk
 * since they are about pacing/budget/queue behavior, not chunk-level granularity.
 */
class AtmosphereSyncPacingIntegrationTest {

    private static final AtmosphereSyncPlanner.Chunk PSEUDO_CHUNK = new AtmosphereSyncPlanner.Chunk(0, 0);

    private static int weight(AtmosphereSyncPlanner.Update<String> update) {
        return update.authoritativeChunks().size() + update.cells().size();
    }

    private static PacedSyncQueue<String, AtmosphereSyncPlanner.Update<String>> newQueue() {
        return new PacedSyncQueue<>(
            AtmosphereSyncPacingIntegrationTest::weight, AtmosphereSyncPlanner.Update::reset,
            ForgeAtmospherePrototype::splitAtmosphereUpdate);
    }

    @Test
    void planningChannelsShareOneLazyOrderedSubscriptionWalk() {
        var events = new ArrayList<String>();
        var walk = new ForgeAtmospherePrototype.SharedChunkWalk<Integer>(visit -> {
            events.add("import 7");
            visit.accept(7);
            events.add("import 3");
            visit.accept(3);
        });
        assertTrue(events.isEmpty());
        walk.forEach(chunk -> events.add("smoke " + chunk));
        walk.forEach(chunk -> events.add("vapor " + chunk));
        assertEquals(List.of("import 7", "smoke 7", "import 3", "smoke 3", "vapor 7", "vapor 3"), events);
    }

    @Test
    void oneOperationLeftKeepsTheNextTicksPacketTogetherAcrossChannels() {
        var cells = IntStream.range(0, 255)
            .mapToObj(x -> new AtmosphereSyncPlanner.Cell(x, 0, 0, 1, 1)).toList();
        var queue = newQueue();
        queue.enqueue("p", List.of(new AtmosphereSyncPlanner.Update<>("dim", true, true, List.of(PSEUDO_CHUNK), cells)));
        assertEquals(List.of(new AtmosphereSyncPlanner.Update<>("dim", true, false, List.of(PSEUDO_CHUNK), List.of())),
            queue.drain("p", 1));
        assertEquals(List.of(new AtmosphereSyncPlanner.Update<>("dim", false, true, List.of(), cells)),
            queue.drain("p", 255));

        var smokeCells = IntStream.range(0, 255)
            .mapToObj(x -> new SmokeSyncPlanner.Cell(x, 0, 0, 1, 1)).toList();
        var chunks = List.of(new SmokeSyncPlanner.Chunk(0, 0));
        var smoke = new SmokeSyncPlanner.Update<>("dim", true, true, chunks, smokeCells);
        assertEquals(List.of(
            new SmokeSyncPlanner.Update<>("dim", true, false, chunks, List.of()),
            new SmokeSyncPlanner.Update<>("dim", false, true, List.of(), smokeCells)),
            ForgeAtmospherePrototype.splitSmokeUpdate(smoke, 1));
    }

    /**
     * Mirrors {@code ForgeAtmospherePrototype.syncPlayer}'s gate exactly: a fresh plan is only
     * requested when the queue is idle, or -- regardless of queue state -- a genuine
     * dimension/view-distance change is detected via {@link AtmosphereSyncPlanner#wouldForceResetChunked}.
     * The periodic trigger ({@code periodicDue}) is only ever honored while idle. {@code revision}
     * stands in for the real (amountRevision, terrainGeneration) pair collapsed to one chunk; it
     * is only ever consulted when a plan is actually requested (idle or genuine change), exactly
     * like production.
     */
    private static List<AtmosphereSyncPlanner.Update<String>> syncOnce(
        AtmosphereSyncPlanner<String, String> planner,
        PacedSyncQueue<String, AtmosphereSyncPlanner.Update<String>> queue,
        AtmosphereClientCache client,
        String player, String dimension, long revision,
        List<AtmosphereSyncPlanner.Cell> cells, boolean periodicDue, int budget
    ) {
        boolean idle = !queue.hasPending(player);
        boolean genuineChange = !idle
            && planner.wouldForceResetChunked(player, dimension, AtmosphereSyncPlanner.UNKNOWN_VIEW_RADIUS);
        if (idle || genuineChange) {
            if (idle && periodicDue) planner.reset(player);
            var chunkCells = List.of(new AtmosphereSyncPlanner.ChunkCells(PSEUDO_CHUNK, 1L, revision, 0L, cells));
            queue.enqueue(player,
                planner.planChunks(player, dimension, AtmosphereSyncPlanner.UNKNOWN_VIEW_RADIUS, chunkCells));
        }
        List<AtmosphereSyncPlanner.Update<String>> delivered = queue.drain(player, budget);
        if (client != null) {
            for (var update : delivered) {
                client.apply(update.dimension(), update.reset(), update.snapshotEnd(), update.cells().stream()
                    .map(cell -> new AtmosphereClientCache.Update(
                        new AtmosphereClientCache.Cell(cell.x(), cell.y(), cell.z()), cell.amount(), cell.capacity()))
                    .toList());
            }
        }
        return delivered;
    }

    @Test
    void periodicDueRepeatedlyWhileDrainingNeverRestartsAnUnfinishedSnapshotAndEventuallyCompletes() {
        var planner = new AtmosphereSyncPlanner<String, String>(1_000);
        var queue = newQueue();
        var client = new AtmosphereClientCache();
        client.changeDimension("overworld");
        List<AtmosphereSyncPlanner.Cell> cells = IntStream.range(0, 11)
            .mapToObj(i -> new AtmosphereSyncPlanner.Cell(i, 0, 0, 500, 1000)).toList();
        int budget = 3;

        boolean sawUnfinishedReset = false;
        boolean sawSnapshotEnd = false;
        // Worst case: the periodic trigger fires on EVERY tick (far more aggressive than real
        // staggered production cadence, which fires at most once per slotsPerInterval ticks),
        // proving even this cannot restart an already-in-flight, not-yet-complete snapshot.
        for (int tick = 0; tick < 50 && !sawSnapshotEnd; tick++) {
            for (var update : syncOnce(planner, queue, client, "p", "overworld", tick, cells, true, budget)) {
                if (update.reset()) {
                    assertFalse(sawUnfinishedReset,
                        "a new reset must never arrive before the previous reset's snapshotEnd -- that would "
                            + "mean the periodic trigger restarted and discarded an unfinished snapshot");
                    sawUnfinishedReset = true;
                }
                if (update.snapshotEnd()) {
                    sawUnfinishedReset = false;
                    sawSnapshotEnd = true;
                }
            }
        }

        assertTrue(sawSnapshotEnd, "the snapshot must eventually complete despite the aggressive periodic trigger");
        assertEquals(11, client.size(), "all 11 cells must have committed to the client once snapshotEnd arrived");
    }

    @Test
    void changesDuringAnUnfinishedSnapshotConvergeCorrectlyOnceItFinishes() {
        var planner = new AtmosphereSyncPlanner<String, String>(1_000);
        var queue = newQueue();
        var client = new AtmosphereClientCache();
        client.changeDimension("overworld");
        List<AtmosphereSyncPlanner.Cell> initialCells = IntStream.range(0, 10)
            .mapToObj(i -> new AtmosphereSyncPlanner.Cell(i, 0, 0, 500, 1000)).toList();
        int budget = 2;

        syncOnce(planner, queue, client, "p", "overworld", 0, initialCells, true, budget);
        assertTrue(queue.hasPending("p"), "budget 2 over 10 cells must not complete in a single tick");

        // A cell's authoritative value changes WHILE the snapshot is still draining. Since the
        // queue is busy and neither dimension nor view radius changed, the production gate does
        // not replan this tick -- the in-flight snapshot keeps delivering its original values.
        var changedCells = new ArrayList<>(initialCells);
        changedCells.set(3, new AtmosphereSyncPlanner.Cell(3, 0, 0, 999, 1000));

        while (queue.hasPending("p")) {
            syncOnce(planner, queue, client, "p", "overworld", 0, changedCells, false, budget);
        }
        assertEquals(10, client.size(), "the in-flight snapshot must still fully complete, undisturbed");

        // Once idle, the very next sync call re-plans against the live (changed) cells -- a
        // genuinely new revision, since the chunk's data has changed -- and must correctly
        // deliver the change that arrived mid-snapshot: no staleness, nothing lost.
        syncOnce(planner, queue, client, "p", "overworld", 1, changedCells, false, budget);

        var committed = client.exportUpdates().stream()
            .collect(java.util.stream.Collectors.toMap(
                u -> u.cell(), AtmosphereClientCache.Update::amount));
        assertEquals(999, committed.get(new AtmosphereClientCache.Cell(3, 0, 0)),
            "the change that arrived during the unfinished snapshot must be reflected once that "
                + "snapshot finishes and a fresh diff runs -- correctly converged, not dropped or stale");
    }

    @Test
    void genuineDimensionChangeSupersedesAnUnfinishedSnapshotImmediatelyEvenMidDrain() {
        var planner = new AtmosphereSyncPlanner<String, String>(1_000);
        var queue = newQueue();
        List<AtmosphereSyncPlanner.Cell> overworldCells = IntStream.range(0, 10)
            .mapToObj(i -> new AtmosphereSyncPlanner.Cell(i, 0, 0, 500, 1000)).toList();
        int budget = 2;

        syncOnce(planner, queue, null, "p", "overworld", 0, overworldCells, true, budget);
        assertTrue(queue.hasPending("p"), "budget 2 over 10 cells must not complete in a single tick");

        // A genuine dimension change arrives mid-drain: must supersede immediately in THIS same
        // call, not deferred until the stale overworld snapshot finishes draining. Dimension
        // changes bypass revision comparison entirely, so the revision value here is irrelevant.
        List<AtmosphereSyncPlanner.Cell> netherCells = List.of(new AtmosphereSyncPlanner.Cell(0, 0, 0, 250, 1000));
        var delivered = syncOnce(planner, queue, null, "p", "nether", 0, netherCells, false, budget);

        assertTrue(delivered.stream().anyMatch(AtmosphereSyncPlanner.Update::reset),
            "a genuine dimension change must start a fresh reset in the very tick it is detected, "
                + "even though the queue was still busy with an unrelated, unfinished snapshot");
        assertTrue(delivered.stream().anyMatch(u -> u.dimension().equals("nether")),
            "the new dimension's reset must be part of what is delivered immediately");

        var remainder = queue.drain("p", 1_000_000);
        var everDelivered = new ArrayList<>(delivered);
        everDelivered.addAll(remainder);
        assertFalse(everDelivered.stream().anyMatch(u -> u.dimension().equals("overworld") && !u.cells().isEmpty()),
            "no stale overworld cell data may remain queued or be delivered once the dimension change "
                + "has superseded it -- only the empty closing reset for the old dimension is allowed");
    }

    @Test
    void sustainedDeltaArrivalKeepsPendingWeightBoundedRegardlessOfElapsedTicksOrArrivalRate() {
        var planner = new AtmosphereSyncPlanner<String, String>(1_000);
        var queue = newQueue();
        var client = new AtmosphereClientCache();
        client.changeDimension("overworld");
        int cellCount = 20;
        int budget = 1; // deliberately starved: far slower than the arrival rate below.

        List<AtmosphereSyncPlanner.Cell> cells = IntStream.range(0, cellCount)
            .mapToObj(i -> new AtmosphereSyncPlanner.Cell(i, 0, 0, 1, 1000)).toList();
        while (true) {
            syncOnce(planner, queue, client, "p", "overworld", 0, cells, false, budget);
            if (!queue.hasPending("p")) break;
        }
        assertEquals(cellCount, client.size());

        int maxWeightObserved = 0;
        var random = new Random(42);
        for (int tick = 1; tick <= 500; tick++) {
            // Every tick, every cell's amount changes -- far faster than budget=1 can drain. The
            // ever-increasing revision models this chunk genuinely changing every single tick.
            cells = IntStream.range(0, cellCount)
                .mapToObj(i -> new AtmosphereSyncPlanner.Cell(i, 0, 0, 1 + random.nextInt(900), 1000)).toList();
            syncOnce(planner, queue, client, "p", "overworld", tick, cells, false, budget);
            maxWeightObserved = Math.max(maxWeightObserved, queue.pendingWeight("p"));
        }

        assertTrue(maxWeightObserved <= cellCount,
            "pending weight must stay bounded by the current scope size (at most " + cellCount + " ops -- "
                + "every measured tick here is an ordinary changed-chunk delta, which carries no chunk "
                + "entries, only cells) and never grow with elapsed ticks or arrival rate (observed max "
                + maxWeightObserved + "), since a fresh plan is only ever queued once the previous "
                + "generation has fully drained");
    }
}
