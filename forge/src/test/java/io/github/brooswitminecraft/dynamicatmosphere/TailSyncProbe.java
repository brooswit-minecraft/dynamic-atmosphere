package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import java.util.function.Supplier;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereSyncPlanner.*;

/** Isolated one-player vapor channel, no networking or simulation writes.
 * Input must be the COMPLETE current loaded/readable view, not a cached subset.
 * operationWeight and splitter copied from ForgeAtmospherePrototype 06960f4. */
final class TailSyncProbe {
    private static int operationWeight(AtmosphereSyncPlanner.Update<?> update) {
        return update.authoritativeChunks().size() + update.cells().size();
    }
    static <D> List<AtmosphereSyncPlanner.Update<D>> splitAtmosphereUpdate(
        AtmosphereSyncPlanner.Update<D> update, int maxWeight
    ) {
        var chunks = update.authoritativeChunks();
        var cells = update.cells();
        if (chunks.size() + cells.size() <= maxWeight) return List.of(update);
        int chunkEnd = Math.min(maxWeight, chunks.size());
        int cellEnd = maxWeight - chunkEnd;
        return List.of(
            new AtmosphereSyncPlanner.Update<>(update.dimension(), update.reset(), false,
                chunks.subList(0, chunkEnd), cells.subList(0, cellEnd)),
            new AtmosphereSyncPlanner.Update<>(update.dimension(), false, update.snapshotEnd(),
                chunks.subList(chunkEnd, chunks.size()), cells.subList(cellEnd, cells.size())));
    }

    final AtmosphereSyncPlanner<String,String> planner = new AtmosphereSyncPlanner<>(512);
    final PacedSyncQueue<String,Update<String>> queue =
        new PacedSyncQueue<>(TailSyncProbe::operationWeight,Update::reset,TailSyncProbe::splitAtmosphereUpdate);
    final Set<String> periodic = new HashSet<>();

    List<Update<String>> sync(int budget, String dimension, int radius, Chunk center,
                              Supplier<List<ChunkCells>> current, boolean experiment) {
        if (experiment) {
            return planner.pacedTurn("p", dimension, radius, budget, queue, periodic,
                center.x(), center.z(), () -> new ArrayList<>(current.get()));
        }
        // Original idle-only control (fixed view, no periodic refresh).
        if (!queue.hasPending("p")) queue.enqueue("p", planner.planChunks("p", dimension, radius, current.get()));
        return queue.drain("p", budget);
    }
}
