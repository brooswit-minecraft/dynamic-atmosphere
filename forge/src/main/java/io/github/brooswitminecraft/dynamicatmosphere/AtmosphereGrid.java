package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.Consumer;
import java.util.function.LongUnaryOperator;
import java.util.function.ToIntFunction;

/**
 * A bounded-work, server-owned atmospheric material grid.
 *
 * <p>{@code spreadOneHop}'s scratch buffers are pooled per-grid and reused call to call instead
 * of allocated fresh every time, but a nested {@code spread} call -- one of {@code capacityAt},
 * {@code canTransfer}, {@code beforeSpread}, {@code afterSpread}, or {@code shouldSimulate}
 * calling back into {@code spread} on this same grid instance while an outer call is still in
 * progress -- checks out its own independent frame from the pool rather than touching the outer
 * call's live state, so nesting stays safe (if rare: no current Forge capacity/transfer callback
 * recurses into spread). See {@link #spreadOneHop}.
 */
public final class AtmosphereGrid<D> {
    public static final int CELL_SIZE = AtmosphereGridLayout.CELL_SIZE;
    public static final int MAX_AMOUNT = AtmosphereGridLayout.FULL_CELL;
    public static final int MAX_STORED_AMOUNT = MAX_AMOUNT * 1000;
    public static final int MAX_SOURCES_PER_SPREAD = 2048;
    public static final int MAX_OVERFLOW_VISITS = 512;
    public static final int TINY_CELL_AMOUNT = 5;

    private static final int[][] NEIGHBOR_OFFSETS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };
    private static final int[][] TINY_CELL_DESTINATION_OFFSETS = {
        {1, 0, 0}, {-1, 0, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private final Map<CellKey<D>, Cell<D>> cells = new LinkedHashMap<>();
    private final PriorityQueue<WorkItem<D>> workQueue = new PriorityQueue<>(
        Comparator.comparingLong((WorkItem<D> item) -> item.dueTick)
            .thenComparingLong(item -> item.sequence)
    );
    private final Map<CellKey<D>, Long> dueByKey = new HashMap<>();
    private final Set<CellKey<D>> dirtyKeys = new LinkedHashSet<>();
    private final Map<CellKey<D>, OverflowSearch<D>> overflowSearches = new HashMap<>();
    private final LongUnaryOperator nextSimulationTick;
    private final boolean stagger;
    private final int phaseSalt;
    private java.util.function.BiConsumer<CellKey<D>, Boolean> membership;
    void observeMembership(java.util.function.BiConsumer<CellKey<D>, Boolean> listener) {
        membership = listener;
        for (var key : cells.keySet()) listener.accept(key, true);
    }
    interface Flow<D> {
        net.minecraft.world.phys.Vec3 current(CellKey<D> source);
        void moved(CellKey<D> source, CellKey<D> destination, int amount);
    }

    private Flow<D> flow;
    void observeFlow(Flow<D> listener) { flow = listener; }

    void recordTransfer(CellKey<D> source, CellKey<D> destination, int amount) {
        if (flow != null && amount > 0) flow.moved(source, destination, amount);
    }

    private long nextSequence;
    private final Map<CellKey<D>, Long> lastGameplayTick = new HashMap<>();

    /** Stagger new cells across the interval; backlogged cells receive one check when serviced. */
    boolean gameplayDue(CellKey<D> key, long tick, int interval) {
        if (!cells.containsKey(key)) return false;
        Long last = lastGameplayTick.get(key);
        if (last == null) {
            long phase = Math.floorMod(key.hashCode(), interval);
            last = tick - phase - 1;
            lastGameplayTick.put(key, last);
        }
        if (tick - last < interval) return false;
        lastGameplayTick.put(key, tick);
        return true;
    }

    // Pool of reusable spreadOneHop scratch frames (see SpreadFrame below). The common,
    // non-reentrant case checks out and returns the same single frame every call -- zero
    // allocation after the first. A nested call (while an outer one is still in progress) finds
    // the pool empty and allocates its own frame, so it never touches the outer call's live
    // state; both frames return to the pool afterward for future reuse.
    private final Deque<SpreadFrame<D>> spreadFramePool = new ArrayDeque<>();

    public AtmosphereGrid() {
        this(AtmosphereGridLayout::nextSimulationTick);
    }

    public AtmosphereGrid(LongUnaryOperator nextSimulationTick) {
        this(nextSimulationTick, false, 0);
    }

    static <D> AtmosphereGrid<D> staggered(LongUnaryOperator cadence, String material) {
        return new AtmosphereGrid<>(cadence, true, material.hashCode());
    }

    private AtmosphereGrid(LongUnaryOperator cadence, boolean stagger, int phaseSalt) {
        this.nextSimulationTick = cadence;
        this.stagger = stagger;
        this.phaseSalt = phaseSalt;
    }

    public static int cellCoordinate(int blockCoordinate) {
        return Math.floorDiv(blockCoordinate, CELL_SIZE);
    }

    public static <S, D> boolean emitSourceOnce(
        Set<S> emittedSources,
        S source,
        AtmosphereGrid<D> grid,
        CellKey<D> key,
        int amount,
        long tick,
        int capacity
    ) {
        return emittedSources.add(source) && grid.emit(key, amount, tick, capacity);
    }

    public boolean emit(CellKey<D> key, int amount, long tick) {
        return emit(key, amount, tick, MAX_AMOUNT);
    }

    public boolean emit(CellKey<D> key, int amount, long tick, int capacity) {
        if (amount <= 0) {
            return false;
        }
        Cell<D> existing = cells.get(key);
        int boundedCapacity = boundedCapacity(capacity);
        if (existing == null && boundedCapacity <= 0) {
            return false;
        }
        int current = existing == null ? 0 : existing.amount;
        int nextAmount = (int) Math.min(MAX_STORED_AMOUNT, (long) current + amount);
        if (nextAmount == current) {
            return false;
        }
        putCell(key, nextAmount, boundedCapacity, tick, tick);
        scheduleIfAbsent(key, tick);
        return true;
    }

    public boolean set(CellKey<D> key, int amount, long tick) {
        return set(key, amount, tick, MAX_AMOUNT);
    }

    public boolean set(CellKey<D> key, int amount, long tick, int capacity) {
        if (amount <= 0) {
            return remove(key) != null;
        }
        Cell<D> existing = cells.get(key);
        int boundedCapacity = boundedCapacity(capacity);
        if (existing == null && boundedCapacity <= 0) {
            return false;
        }
        int boundedAmount = Math.min(amount, MAX_STORED_AMOUNT);
        putCell(key, boundedAmount, boundedCapacity, tick, tick);
        scheduleIfAbsent(key, tick);
        return true;
    }

    public Cell<D> get(CellKey<D> key) {
        return cells.get(key);
    }

    public boolean restore(Cell<D> cell, long tick) {
        if (cell.amount <= 0) {
            return false;
        }
        int capacity = boundedCapacity(cell.capacity);
        putCell(
            cell.key,
            Math.min(cell.amount, MAX_STORED_AMOUNT),
            capacity,
            cell.lastEmissionTick,
            cell.lastUpdateTick
        );
        scheduleIfAbsent(cell.key, tick);
        return true;
    }

    public Cell<D> remove(CellKey<D> key) {
        Cell<D> removed = cells.remove(key);
        if (removed != null) {
            if (membership != null) membership.accept(key, false);
            dueByKey.remove(key);
            lastGameplayTick.remove(key);
            overflowSearches.remove(key);
            dirtyKeys.add(key);
        }
        return removed;
    }

    public SpreadResult<D> spread(long tick, ToIntFunction<CellKey<D>> capacityAt) {
        return spread(tick, capacityAt, ignored -> { });
    }

    public SpreadResult<D> spread(long tick, ToIntFunction<CellKey<D>> capacityAt, Consumer<CellKey<D>> beforeSpread) {
        return spread(tick, capacityAt, beforeSpread, key -> true);
    }

    public SpreadResult<D> spread(long tick, ToIntFunction<CellKey<D>> capacityAt,
        Consumer<CellKey<D>> beforeSpread, Predicate<CellKey<D>> shouldSimulate) {
        return spread(tick, capacityAt, beforeSpread, shouldSimulate, (source, destination) -> true);
    }

    public SpreadResult<D> spread(long tick, ToIntFunction<CellKey<D>> capacityAt,
        Consumer<CellKey<D>> beforeSpread, Predicate<CellKey<D>> shouldSimulate,
        BiPredicate<CellKey<D>, CellKey<D>> canTransfer) {
        return spread(tick, capacityAt, beforeSpread, shouldSimulate, canTransfer, ignored -> { });
    }

    /** Runs afterSpread for every selected source after all transport, before rescheduling. */
    public SpreadResult<D> spread(long tick, ToIntFunction<CellKey<D>> capacityAt,
        Consumer<CellKey<D>> beforeSpread, Predicate<CellKey<D>> shouldSimulate,
        BiPredicate<CellKey<D>, CellKey<D>> canTransfer, Consumer<CellKey<D>> afterSpread) {
        List<CellKey<D>> dueSources = pollDueSources(tick, DynamicAtmosphereServerConfig.snapshot().runtime().maxSpreadSourcesPerMaterialPerTick());
        if (dueSources.isEmpty()) {
            return SpreadResult.empty(hasDueWork(tick));
        }
        List<CellKey<D>> sources = new ArrayList<>();
        for (CellKey<D> source : dueSources) {
            if (shouldSimulate.test(source)) sources.add(source);
        }

        for (CellKey<D> source : sources) beforeSpread.accept(source);
        int moved = spreadOneHop(tick, capacityAt, sources, canTransfer);
        SpreadResult<D> overflow = redistributeOverflowInternal(tick, capacityAt, sources, canTransfer);
        int consolidated = consolidateTinySources(tick, capacityAt, sources, canTransfer);
        for (CellKey<D> source : sources) afterSpread.accept(source);
        for (CellKey<D> source : dueSources) {
            if (cells.containsKey(source)) {
                scheduleIfAbsent(source, tick);
            }
        }
        return new SpreadResult<>(
            moved + overflow.overflowMoved + consolidated,
            overflow.overflowMoved,
            overflow.blockedCells,
            sources.size(),
            hasDueWork(tick),
            overflow.searchLimited
        );
    }

    /** Consolidates tiny selected sources without scanning the full grid or creating cells. */
    private int consolidateTinySources(
        long tick,
        ToIntFunction<CellKey<D>> capacityAt,
        List<CellKey<D>> sources,
        BiPredicate<CellKey<D>, CellKey<D>> canTransfer
    ) {
        int moved = 0;
        Comparator<CellKey<D>> coordinateOrder = Comparator
            .comparingInt((CellKey<D> key) -> key.x)
            .thenComparingInt(key -> key.y)
            .thenComparingInt(key -> key.z);

        for (CellKey<D> sourceKey : sources) {
            Cell<D> source = cells.get(sourceKey);
            if (source == null || source.amount <= 0 || source.amount > TINY_CELL_AMOUNT) {
                continue;
            }

            Cell<D> destination = null;
            int destinationCapacity = 0;
            for (CellKey<D> neighborKey : tinyCellDestinations(sourceKey)) {
                if (!canTransfer.test(sourceKey, neighborKey)) {
                    continue;
                }
                Cell<D> neighbor = cells.get(neighborKey);
                if (neighbor == null || neighbor.amount <= source.amount) {
                    continue;
                }
                int rawCapacity = capacityAt.applyAsInt(neighborKey);
                if (rawCapacity < 0) {
                    continue;
                }
                int capacity = boundedCapacity(rawCapacity);
                if ((long) neighbor.amount + source.amount > capacity) {
                    continue;
                }
                if (destination == null
                    || neighbor.amount > destination.amount
                    || (neighbor.amount == destination.amount
                        && coordinateOrder.compare(neighbor.key, destination.key) < 0)) {
                    destination = neighbor;
                    destinationCapacity = capacity;
                }
            }
            if (destination == null) {
                continue;
            }

            putCell(destination.key, destination.amount + source.amount, destinationCapacity,
                destination.lastEmissionTick, tick);
            recordTransfer(sourceKey, destination.key, source.amount);
            moved += source.amount;
            remove(sourceKey);
        }
        return moved;
    }

    public SpreadResult<D> redistributeOverflow(
        long tick,
        ToIntFunction<CellKey<D>> capacityAt,
        Iterable<CellKey<D>> sourceKeys
    ) {
        return redistributeOverflow(tick, capacityAt, sourceKeys, (source, destination) -> true);
    }

    public SpreadResult<D> redistributeOverflow(
        long tick,
        ToIntFunction<CellKey<D>> capacityAt,
        Iterable<CellKey<D>> sourceKeys,
        BiPredicate<CellKey<D>, CellKey<D>> canTransfer
    ) {
        List<CellKey<D>> sources = new ArrayList<>();
        int limit = DynamicAtmosphereServerConfig.snapshot().runtime().maxSpreadSourcesPerMaterialPerTick();
        for (CellKey<D> key : sourceKeys) {
            if (sources.size() == limit) {
                break;
            }
            if (cells.containsKey(key)) {
                sources.add(key);
            }
        }
        return redistributeOverflowInternal(tick, capacityAt, sources, canTransfer);
    }

    public Set<CellKey<D>> drainDirtyKeys() {
        Set<CellKey<D>> drained = Set.copyOf(dirtyKeys);
        dirtyKeys.clear();
        return drained;
    }

    public int retain(Predicate<Cell<D>> keep) {
        List<CellKey<D>> removed = cells.values().stream()
            .filter(cell -> !keep.test(cell))
            .map(Cell::key)
            .toList();
        removed.forEach(this::remove);
        return removed.size();
    }

    public List<Cell<D>> cells() {
        return List.copyOf(cells.values());
    }

    public int size() {
        return cells.size();
    }

    public void clear() {
        for (CellKey<D> key : cells.keySet()) {
            dirtyKeys.add(key);
        }
        if (membership != null) for (var key : cells.keySet()) membership.accept(key, false);
        cells.clear();
        lastGameplayTick.clear();
        dueByKey.clear();
        workQueue.clear();
        overflowSearches.clear();
    }

    /**
     * One call's worth of spreadOneHop scratch state, pooled rather than allocated fresh per
     * call. A nested spreadOneHop call checks out a different frame instance (see
     * {@link #spreadFramePool}), so it can never alias or corrupt an outer call's live frame.
     */
    private static final class SpreadFrame<D> {
        final Set<CellKey<D>> localKeys = new LinkedHashSet<>();
        final Map<CellKey<D>, Integer> capacitySnapshot = new HashMap<>();
        final Map<CellKey<D>, Integer> amountSnapshot = new HashMap<>();
        final Map<TransferEdge<D>, Integer> proposals = new LinkedHashMap<>();
        final Map<CellKey<D>, Integer> incoming = new HashMap<>();
        final Map<CellKey<D>, Integer> deltas = new LinkedHashMap<>();
        // One neighbor-list slot per source index: holds that source's canTransfer-eligible
        // neighbors, computed once per call and consumed by both passes below.
        final List<List<CellKey<D>>> neighborPool = new ArrayList<>();
        final List<CellKey<D>> neighborhoodBuf = new ArrayList<>(NEIGHBOR_OFFSETS.length + 1);
        final List<Integer> capacitiesBuf = new ArrayList<>(NEIGHBOR_OFFSETS.length + 1);
        int[] deficits = new int[NEIGHBOR_OFFSETS.length + 1];
    }

    private int spreadOneHop(
        long tick,
        ToIntFunction<CellKey<D>> capacityAt,
        List<CellKey<D>> sources,
        BiPredicate<CellKey<D>, CellKey<D>> canTransfer
    ) {
        SpreadFrame<D> frame = spreadFramePool.poll();
        if (frame == null) {
            frame = new SpreadFrame<>();
        }
        try {
            return spreadOneHop(frame, tick, capacityAt, sources, canTransfer);
        } finally {
            spreadFramePool.push(frame);
        }
    }

    private int spreadOneHop(
        SpreadFrame<D> frame,
        long tick,
        ToIntFunction<CellKey<D>> capacityAt,
        List<CellKey<D>> sources,
        BiPredicate<CellKey<D>, CellKey<D>> canTransfer
    ) {
        Set<CellKey<D>> localKeys = frame.localKeys;
        localKeys.clear();
        while (frame.neighborPool.size() < sources.size()) {
            frame.neighborPool.add(new ArrayList<>(NEIGHBOR_OFFSETS.length));
        }
        for (int i = 0; i < sources.size(); i++) {
            CellKey<D> source = sources.get(i);
            List<CellKey<D>> validNeighbors = frame.neighborPool.get(i);
            validNeighbors.clear();
            localKeys.add(source);
            for (CellKey<D> neighbor : neighbors(source)) {
                if (canTransfer.test(source, neighbor)) {
                    validNeighbors.add(neighbor);
                    localKeys.add(neighbor);
                }
            }
        }
        Map<CellKey<D>, Integer> capacitySnapshot = frame.capacitySnapshot;
        capacitySnapshot.clear();
        for (CellKey<D> key : localKeys) {
            capacitySnapshot.put(key, capacityAt.applyAsInt(key));
        }
        Map<CellKey<D>, Integer> amountSnapshot = frame.amountSnapshot;
        amountSnapshot.clear();
        for (CellKey<D> key : localKeys) {
            Cell<D> cell = cells.get(key);
            amountSnapshot.put(key, cell == null ? 0 : cell.amount);
        }
        Map<TransferEdge<D>, Integer> proposals = frame.proposals;
        proposals.clear();
        Map<CellKey<D>, Integer> incoming = frame.incoming;
        incoming.clear();

        for (int i = 0; i < sources.size(); i++) {
            CellKey<D> sourceKey = sources.get(i);
            int sourceAmount = amountSnapshot.getOrDefault(sourceKey, 0);
            int sourceCapacity = capacitySnapshot.get(sourceKey);
            if (sourceAmount <= 0 || sourceCapacity < 0) {
                continue;
            }

            List<CellKey<D>> neighborhood = frame.neighborhoodBuf;
            List<Integer> capacities = frame.capacitiesBuf;
            neighborhood.clear();
            capacities.clear();
            neighborhood.add(sourceKey);
            capacities.add(boundedCapacity(sourceCapacity));
            long totalAmount = sourceAmount;
            int totalCapacity = boundedCapacity(sourceCapacity);

            // Reuse the neighbor list already computed (and canTransfer-filtered) above instead
            // of recomputing neighbors(sourceKey) and re-running canTransfer for this source.
            for (CellKey<D> neighbor : frame.neighborPool.get(i)) {
                int capacity = capacitySnapshot.get(neighbor);
                if (capacity <= 0) {
                    continue;
                }
                int bounded = boundedCapacity(capacity);
                neighborhood.add(neighbor);
                capacities.add(bounded);
                totalCapacity += bounded;
                totalAmount += amountSnapshot.getOrDefault(neighbor, 0);
            }
            if (totalCapacity <= 0) {
                continue;
            }

            int sourceTarget = weightedTarget(totalAmount, capacities.getFirst(), totalCapacity);
            int available = Math.max(0, sourceAmount - sourceTarget);
            int neighborhoodSize = neighborhood.size();
            if (frame.deficits.length < neighborhoodSize) {
                frame.deficits = new int[neighborhoodSize];
            }
            int[] deficits = frame.deficits;
            var current = flow == null ? null : flow.current(sourceKey);
            int totalDeficit = 0;
            double totalWeight = 0;
            for (int index = 1; index < neighborhoodSize; index++) {
                CellKey<D> neighbor = neighborhood.get(index);
                int neighborAmount = amountSnapshot.getOrDefault(neighbor, 0);
                int target = weightedTarget(totalAmount, capacities.get(index), totalCapacity);
                deficits[index] = Math.max(0, target - neighborAmount);
                totalDeficit += deficits[index];
                totalWeight += deficits[index] * flowWeight(current, sourceKey, neighbor);
            }
            // Share a limited source proportionally; fixed face order must not favor X over Z.
            // Integer remainders stay at the source rather than favoring the first neighbor.
            int outgoing = Math.min(available, totalDeficit);
            for (int index = 1; index < neighborhoodSize && outgoing > 0; index++) {
                CellKey<D> neighbor = neighborhood.get(index);
                int transfer = (int) (outgoing * (deficits[index] * flowWeight(current, sourceKey, neighbor)) / totalWeight);
                if (transfer > 0) {
                    proposals.put(new TransferEdge<>(sourceKey, neighbor), transfer);
                    incoming.merge(neighbor, transfer, Integer::sum);
                }
            }
        }

        // Resolve competing sources together. Only pre-spread spare capacity is available,
        // so incoming material cannot be respent and source order cannot claim space first.
        Map<CellKey<D>, Integer> deltas = frame.deltas;
        deltas.clear();
        for (var proposal : proposals.entrySet()) {
            var edge = proposal.getKey();
            int requested = incoming.get(edge.destination);
            int spare = Math.max(0, boundedCapacity(capacitySnapshot.get(edge.destination))
                - amountSnapshot.getOrDefault(edge.destination, 0));
            int accepted = (int) ((long) proposal.getValue() * Math.min(spare, requested) / requested);
            if (accepted > 0) {
                recordTransfer(edge.source, edge.destination, accepted);
                deltas.merge(edge.source, -accepted, Integer::sum);
                deltas.merge(edge.destination, accepted, Integer::sum);
            }
        }

        int moved = 0;
        for (Map.Entry<CellKey<D>, Integer> entry : deltas.entrySet()) {
            if (entry.getValue() <= 0) {
                continue;
            }
            moved += entry.getValue();
        }
        applyDeltas(deltas, tick, capacityAt);
        return moved;
    }

    private static <D> double flowWeight(net.minecraft.world.phys.Vec3 current, CellKey<D> from, CellKey<D> to) {
        if (current == null) return 1;
        double along = current.x * (to.x - from.x) + current.y * (to.y - from.y) + current.z * (to.z - from.z);
        return 1 + 0.75 * along;
    }

    private SpreadResult<D> redistributeOverflowInternal(
        long tick,
        ToIntFunction<CellKey<D>> capacityAt,
        List<CellKey<D>> sources,
        BiPredicate<CellKey<D>, CellKey<D>> canTransfer
    ) {
        int visitsRemaining = MAX_OVERFLOW_VISITS;
        int moved = 0;
        boolean searchLimited = false;
        List<BlockedCell<D>> blocked = new ArrayList<>();

        for (CellKey<D> sourceKey : sources) {
            Cell<D> source = cells.get(sourceKey);
            if (source == null) {
                continue;
            }
            int rawSourceCapacity = capacityAt.applyAsInt(sourceKey);
            if (rawSourceCapacity < 0) {
                searchLimited = true;
                continue;
            }
            int remaining = Math.max(0, source.amount - boundedCapacity(rawSourceCapacity));
            if (remaining == 0) {
                overflowSearches.remove(sourceKey);
                refreshCapacity(sourceKey, rawSourceCapacity, tick);
                continue;
            }

            OverflowSearch<D> search = overflowSearches.get(sourceKey);
            boolean resumedSearch = search != null;
            if (search == null) {
                search = new OverflowSearch<>(sourceKey, transferEdges(sourceKey, canTransfer));
                overflowSearches.put(sourceKey, search);
            }
            boolean budgetExhausted = false;

            while (remaining > 0 && !search.frontier.isEmpty()) {
                if (visitsRemaining == 0) {
                    budgetExhausted = true;
                    break;
                }
                TransferEdge<D> edge = search.frontier.remove();
                CellKey<D> candidate = edge.destination;
                if (search.visited.contains(candidate)) {
                    continue;
                }
                if (!canTransfer.test(edge.source, candidate)) {
                    continue;
                }
                visitsRemaining--;
                int rawCapacity = capacityAt.applyAsInt(candidate);
                if (rawCapacity < 0) {
                    search.unknownFrontier.add(edge);
                    continue;
                }
                search.visited.add(candidate);
                int capacity = boundedCapacity(rawCapacity);
                if (capacity == 0) {
                    continue;
                }

                Cell<D> existing = cells.get(candidate);
                int candidateAmount = existing == null ? 0 : existing.amount;
                int transfer = Math.min(remaining, Math.max(0, capacity - candidateAmount));
                if (transfer > 0) {
                    putCell(candidate, candidateAmount + transfer, capacity, tick, tick);
                    scheduleIfAbsent(candidate, tick);
                    recordTransfer(sourceKey, candidate, transfer);
                    remaining -= transfer;
                    moved += transfer;
                }
                if (remaining > 0) {
                    search.frontier.addAll(transferEdges(candidate, canTransfer));
                }
            }

            int transferred = Math.max(0, source.amount - boundedCapacity(rawSourceCapacity) - remaining);
            if (transferred > 0) {
                int newAmount = source.amount - transferred;
                if (newAmount == 0) {
                    remove(sourceKey);
                } else {
                    putCell(sourceKey, newAmount, boundedCapacity(rawSourceCapacity), source.lastEmissionTick, tick);
                }
            } else {
                refreshCapacity(sourceKey, rawSourceCapacity, tick);
            }

            if (remaining == 0) {
                overflowSearches.remove(sourceKey);
            } else if (!search.unknownFrontier.isEmpty()) {
                search.frontier.addAll(search.unknownFrontier);
                search.unknownFrontier.clear();
                searchLimited = true;
                blocked.add(new BlockedCell<>(sourceKey, remaining, false));
            } else if (budgetExhausted || !search.frontier.isEmpty()) {
                searchLimited = true;
                blocked.add(new BlockedCell<>(sourceKey, remaining, false));
            } else {
                overflowSearches.remove(sourceKey);
                blocked.add(new BlockedCell<>(sourceKey, remaining, !resumedSearch));
                searchLimited |= resumedSearch;
            }
            if (remaining > 0) {
                boolean limited = !blocked.getLast().pressureEligible;
                searchLimited |= limited;
            }
        }

        return new SpreadResult<>(moved, moved, blocked, sources.size(), false, searchLimited);
    }

    private void applyDeltas(
        Map<CellKey<D>, Integer> deltas,
        long tick,
        ToIntFunction<CellKey<D>> capacityAt
    ) {
        for (Map.Entry<CellKey<D>, Integer> entry : deltas.entrySet()) {
            CellKey<D> key = entry.getKey();
            Cell<D> existing = cells.get(key);
            int current = existing == null ? 0 : existing.amount;
            int next = current + entry.getValue();
            if (next <= 0) {
                remove(key);
                continue;
            }
            int rawCapacity = capacityAt.applyAsInt(key);
            int capacity = rawCapacity < 0
                ? (existing == null ? 0 : existing.capacity)
                : boundedCapacity(rawCapacity);
            long emissionTick = existing == null ? tick : existing.lastEmissionTick;
            putCell(key, next, capacity, emissionTick, tick);
            if (existing == null) {
                scheduleIfAbsent(key, tick);
            }
        }
    }

    private List<CellKey<D>> pollDueSources(long tick, int limit) {
        List<CellKey<D>> result = new ArrayList<>(limit);
        discardStaleWork();
        while (result.size() < limit && !workQueue.isEmpty() && workQueue.peek().dueTick <= tick) {
            WorkItem<D> item = workQueue.remove();
            Long due = dueByKey.get(item.key);
            if (due == null || due != item.dueTick || !cells.containsKey(item.key)) {
                discardStaleWork();
                continue;
            }
            dueByKey.remove(item.key);
            result.add(item.key);
            discardStaleWork();
        }
        return result;
    }

    private boolean hasDueWork(long tick) {
        discardStaleWork();
        return !workQueue.isEmpty() && workQueue.peek().dueTick <= tick;
    }

    private void discardStaleWork() {
        while (!workQueue.isEmpty()) {
            WorkItem<D> item = workQueue.peek();
            Long due = dueByKey.get(item.key);
            if (due != null && due == item.dueTick && cells.containsKey(item.key)) {
                return;
            }
            workQueue.remove();
        }
    }

    private void scheduleIfAbsent(CellKey<D> key, long tick) {
        if (dueByKey.containsKey(key)) return;
        // Shift the material's cadence origin per position. Cells restored together keep
        // independent phases, and a serviced cell returns to the same phase next cycle.
        int phase = 0;
        if (stagger) {
            int hash = key.x() * 73856093 ^ key.y() * 19349663 ^ key.z() * 83492791 ^ phaseSalt;
            phase = (hash ^ (hash >>> 16)) & Integer.MAX_VALUE;
        }
        long dueTick = nextSimulationTick.applyAsLong(tick - phase) + phase;
        dueByKey.put(key, dueTick);
        workQueue.add(new WorkItem<>(key, dueTick, nextSequence++));
    }

    private void refreshCapacity(CellKey<D> key, int capacity, long tick) {
        Cell<D> existing = cells.get(key);
        int bounded = boundedCapacity(capacity);
        if (existing != null && existing.capacity != bounded) {
            putCell(key, existing.amount, bounded, existing.lastEmissionTick, tick);
        }
    }

    private void putCell(CellKey<D> key, int amount, int capacity, long emissionTick, long updateTick) {
        var old = cells.put(key, new Cell<>(key, amount, capacity, emissionTick, updateTick));
        if (old == null && membership != null) membership.accept(key, true);
        dirtyKeys.add(key);
    }

    private static int boundedCapacity(int capacity) {
        return Math.max(0, Math.min(MAX_AMOUNT, capacity));
    }

    private static int weightedTarget(long totalAmount, int capacity, int totalCapacity) {
        return (int) Math.min(capacity, totalAmount * capacity / totalCapacity);
    }

    private static <D> List<CellKey<D>> neighbors(CellKey<D> key) {
        return offsetNeighbors(key, NEIGHBOR_OFFSETS);
    }

    private static <D> List<CellKey<D>> tinyCellDestinations(CellKey<D> key) {
        return offsetNeighbors(key, TINY_CELL_DESTINATION_OFFSETS);
    }

    private static <D> List<CellKey<D>> offsetNeighbors(CellKey<D> key, int[][] offsets) {
        List<CellKey<D>> neighbors = new ArrayList<>(offsets.length);
        for (int[] offset : offsets) {
            neighbors.add(new CellKey<>(
                key.dimension,
                key.x + offset[0],
                key.y + offset[1],
                key.z + offset[2]
            ));
        }
        return neighbors;
    }

    private static <D> List<TransferEdge<D>> transferEdges(
        CellKey<D> source,
        BiPredicate<CellKey<D>, CellKey<D>> canTransfer
    ) {
        List<TransferEdge<D>> edges = new ArrayList<>(NEIGHBOR_OFFSETS.length);
        for (CellKey<D> destination : neighbors(source)) {
            if (canTransfer.test(source, destination)) {
                edges.add(new TransferEdge<>(source, destination));
            }
        }
        return edges;
    }

    public record CellKey<D>(D dimension, int x, int y, int z) {}

    public record Cell<D>(
        CellKey<D> key,
        int amount,
        int capacity,
        long lastEmissionTick,
        long lastUpdateTick
    ) {}

    public record BlockedCell<D>(CellKey<D> key, int amount, boolean pressureEligible) {}

    public record SpreadResult<D>(
        int moved,
        int overflowMoved,
        List<BlockedCell<D>> blockedCells,
        int sourcesProcessed,
        boolean workRemaining,
        boolean searchLimited
    ) {
        public SpreadResult {
            blockedCells = List.copyOf(blockedCells);
        }

        private static <D> SpreadResult<D> empty(boolean workRemaining) {
            return new SpreadResult<>(0, 0, List.of(), 0, workRemaining, false);
        }

        public int blockedOverflow() {
            return blockedCells.stream().mapToInt(BlockedCell::amount).sum();
        }

        public boolean mayBreakForPressure() {
            return blockedCells.stream().anyMatch(BlockedCell::pressureEligible);
        }
    }

    private record WorkItem<D>(CellKey<D> key, long dueTick, long sequence) {}

    private record TransferEdge<D>(CellKey<D> source, CellKey<D> destination) {}

    private static final class OverflowSearch<D> {
        private final Queue<TransferEdge<D>> frontier;
        private final Set<CellKey<D>> visited = new HashSet<>();
        private final List<TransferEdge<D>> unknownFrontier = new ArrayList<>();

        private OverflowSearch(CellKey<D> source, List<TransferEdge<D>> initialFrontier) {
            frontier = new ArrayDeque<>(initialFrontier);
            visited.add(source);
        }
    }
}
