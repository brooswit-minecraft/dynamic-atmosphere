package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereSyncPlanner.Cell;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereSyncPlanner.Chunk;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereSyncPlanner.ChunkCells;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereSyncPlanner.Update;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Within a new ordinary delta plan, a vapor change in a chunk next to the player must reach the
 * client in that plan's first paced drain at the production budget, not behind every far chunk's
 * delta. A plan already queued is not preempted. Drives the real planner, paced
 * queue and packet splitter through the same idle/genuine-change gate as
 * {@code ForgeAtmospherePrototype.syncPlayer}.
 */
class NearbyVaporSyncOrderTest {

    private static final int RADIUS = 16;
    private static final int BUDGET = 1024;
    private static final Chunk TARGET = new Chunk(1, 0);

    private static int weight(Update<String> update) {
        return update.authoritativeChunks().size() + update.cells().size();
    }

    private static PacedSyncQueue<String, Update<String>> newQueue() {
        return new PacedSyncQueue<>(NearbyVaporSyncOrderTest::weight, Update::reset,
            ForgeAtmospherePrototype::splitAtmosphereUpdate);
    }

    /** Subscription order with the target chunk deep in the list; nearby ring empty except the target. */
    private static ArrayList<ChunkCells> view(boolean initial) {
        var out = new ArrayList<ChunkCells>();
        for (int x = -RADIUS; x <= RADIUS; x++) {
            for (int z = -RADIUS; z <= RADIUS; z++) {
                boolean target = x == TARGET.x() && z == TARGET.z();
                boolean near = Math.max(Math.abs(x), Math.abs(z)) <= 1;
                var cells = new ArrayList<Cell>();
                if (target && !initial) cells.add(new Cell(4 * x, 36, 4 * z, 33, 512));
                if (!near) {
                    for (int i = 0; i < 16; i++) {
                        cells.add(new Cell(4 * x + i % 4, 36, 4 * z + i / 4, initial ? 1 : 2, 512));
                    }
                }
                out.add(new ChunkCells(new Chunk(x, z), 1, initial ? 1 : 2, 1, cells));
            }
        }
        return out;
    }

    private static List<Update<String>> syncOnce(AtmosphereSyncPlanner<String, String> planner,
                                                 PacedSyncQueue<String, Update<String>> queue,
                                                 int budget, ArrayList<ChunkCells> view, boolean nearbyFirst) {
        boolean idle = !queue.hasPending("p");
        if (idle || planner.wouldForceResetChunked("p", "world", RADIUS)) {
            var chunks = new ArrayList<>(view);
            if (nearbyFirst) planner.nearbyFirst("p", "world", RADIUS, chunks, 0, 0);
            queue.enqueue("p", planner.planChunks("p", "world", RADIUS, chunks));
        }
        return queue.drain("p", budget);
    }

    /** Returns the turn on which the target cell arrived; asserts nothing is lost or over budget. */
    private static int targetTurn(boolean nearbyFirst) {
        var planner = new AtmosphereSyncPlanner<String, String>(512);
        var queue = newQueue();
        var initial = view(true);
        var snapshot = syncOnce(planner, queue, 30_000, initial, nearbyFirst);
        assertTrue(snapshot.getFirst().reset() && snapshot.getLast().snapshotEnd());
        assertEquals(initial.stream().map(ChunkCells::chunk).toList(),
            snapshot.stream().flatMap(u -> u.authoritativeChunks().stream()).toList(),
            "a full snapshot keeps the subscription order");

        var next = view(false);
        Set<Cell> received = new HashSet<>();
        int arrived = -1;
        for (int turn = 1; turn <= 40 && (turn == 1 || queue.hasPending("p")); turn++) {
            int used = 0;
            for (var update : syncOnce(planner, queue, BUDGET, next, nearbyFirst)) {
                assertTrue(!update.reset() && update.authoritativeChunks().isEmpty());
                used += weight(update);
                for (var cell : update.cells()) {
                    assertTrue(received.add(cell));
                    if (cell.amount() == 33) arrived = turn;
                }
            }
            assertTrue(used <= BUDGET, "turn " + turn + " used " + used);
        }
        assertEquals(new HashSet<>(next.stream().flatMap(c -> c.cells().stream()).toList()), received);
        return arrived;
    }

    @Test
    void nearbyVaporChangeLeadsANewDeltaPlanUnderTheExistingBudget() {
        int before = targetTurn(false);
        assertTrue(before > 1, "fixture must reproduce the delay, arrived on turn " + before);
        assertEquals(1, targetTurn(true));
    }

    /**
     * Boundary: the reorder applies only when a new plan is made. A nearby change that appears
     * while a far backlog is still draining does not preempt it; it waits for the queue to go
     * idle and then leads the next plan.
     */
    @Test
    void nearbyChangeDuringBusyBacklogWaitsForTheNextPlanThenLeadsIt() {
        var planner = new AtmosphereSyncPlanner<String, String>(512);
        var queue = newQueue();
        syncOnce(planner, queue, 30_000, view(true), true);

        var farOnly = view(false);
        int targetIndex = (TARGET.x() + RADIUS) * (2 * RADIUS + 1) + (TARGET.z() + RADIUS);
        var target = farOnly.get(targetIndex);
        assertEquals(TARGET, target.chunk());
        farOnly.set(targetIndex, new ChunkCells(TARGET, 1, 2, 1, List.of()));
        // The nearby change lands after the far plan is queued: a newer revision of the target chunk.
        var withNearby = new ArrayList<>(farOnly);
        withNearby.set(targetIndex, new ChunkCells(TARGET, 1, 3, 1, target.cells()));

        int nextPlanTurn = -1;
        int arrived = -1;
        for (int turn = 1; turn <= 40 && arrived < 0; turn++) {
            boolean idle = !queue.hasPending("p");
            if (turn > 1 && idle && nextPlanTurn < 0) nextPlanTurn = turn;
            int used = 0;
            for (var update : syncOnce(planner, queue, BUDGET, turn == 1 ? farOnly : withNearby, true)) {
                used += weight(update);
                for (var cell : update.cells()) if (cell.amount() == 33) arrived = turn;
            }
            assertTrue(used <= BUDGET, "turn " + turn + " used " + used);
        }
        assertTrue(nextPlanTurn > 2, "the far backlog must still be draining when the nearby change appears");
        assertEquals(nextPlanTurn, arrived, "the nearby change leads the next plan, not the queued one");
    }

    @Test
    void nearbyFirstIsStableAndLeavesSnapshotsAlone() {
        var planner = new AtmosphereSyncPlanner<String, String>(512);
        var chunks = new ArrayList<ChunkCells>();
        for (int[] c : new int[][]{{5, 0}, {1, 1}, {-3, 2}, {0, 0}, {2, 0}, {-1, -1}}) {
            chunks.add(new ChunkCells(new Chunk(c[0], c[1]), 1, 1, 1, List.of()));
        }
        var original = List.copyOf(chunks);
        // No previous view: this plan is a full snapshot, so order is untouched.
        assertSame(chunks, planner.nearbyFirst("p", "world", RADIUS, chunks, 0, 0));
        assertEquals(original, chunks);

        planner.planChunks("p", "world", RADIUS, chunks);
        planner.nearbyFirst("p", "world", RADIUS, chunks, 0, 0);
        assertEquals(List.of(original.get(1), original.get(3), original.get(5),
            original.get(0), original.get(2), original.get(4)), chunks);

        // A view-distance change is a snapshot again.
        var again = new ArrayList<>(original);
        planner.nearbyFirst("p", "world", RADIUS + 1, again, 0, 0);
        assertEquals(original, again);
    }
}
