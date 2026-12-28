package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.Objects;
import java.util.Arrays;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import it.unimi.dsi.fastutil.longs.Long2ObjectRBTreeMap;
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

    private static final int[][] NEIGHBOR_OFFSETS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private final AtmosphereSections<D> cells = new AtmosphereSections<>();
    // Tree size tracks distinct deadlines, while equal-deadline cells form a FIFO.
    private final Long2ObjectRBTreeMap<DueBucket<D>> deadlines = new Long2ObjectRBTreeMap<>();
    // Chunk-indexed FIFO: ordinary ticks take a bounded batch; eviction persists only its own chunk.
    private record DirtyChunk<D>(D dimension, int x, int z) { }
    private final Map<DirtyChunk<D>, LinkedHashSet<CellKey<D>>> dirtyChunks = new LinkedHashMap<>();
    private Consumer<CellKey<D>> onFirstDirtyChunk;

    void observeDirtyChunks(Consumer<CellKey<D>> listener) { onFirstDirtyChunk = listener; }

    private void markDirty(CellKey<D> key) {
        var chunk = new DirtyChunk<>(key.dimension(), AtmosphereGridLayout.chunkCoordinate(key.x()),
            AtmosphereGridLayout.chunkCoordinate(key.z()));
        var keys = dirtyChunks.get(chunk);
        if (keys == null) {
            keys = new LinkedHashSet<>();
            dirtyChunks.put(chunk, keys);
            if (onFirstDirtyChunk != null) onFirstDirtyChunk.accept(key);
        }
        keys.add(key);
    }

    boolean hasDirtyKeys() { return !dirtyChunks.isEmpty(); }
    boolean hasDirtyChunk(D dimension, int chunkX, int chunkZ) {
        return dirtyChunks.containsKey(new DirtyChunk<>(dimension, chunkX, chunkZ));
    }
    private final Map<CellKey<D>, OverflowSearch<D>> overflowSearches = new HashMap<>();
    private final LongUnaryOperator nextSimulationTick;
    private final boolean stagger;
    private final int phaseSalt;
    private int cohesionUnits;

    /** Sets the largest amount that still merges whole into a fuller neighbor; 0 turns the merging off. */
    void cohesionUnits(int units) { cohesionUnits = units; }

    private java.util.function.BiConsumer<CellKey<D>, Boolean> membership;
    void observeMembership(java.util.function.BiConsumer<CellKey<D>, Boolean> listener) {
        membership = listener;
        for (var cell : cells.values()) listener.accept(cell.key(), true);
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
        return restore(cell, tick, true);
    }

    /** Data already in the chunk attachment needs no redundant writeback on import. */
    boolean restorePersisted(Cell<D> cell, long tick) {
        return restore(cell, tick, false);
    }

    private boolean restore(Cell<D> cell, long tick, boolean dirty) {
        if (cell.amount <= 0) {
            return false;
        }
        int capacity = boundedCapacity(cell.capacity);
        putCell(
            cell.key,
            Math.min(cell.amount, MAX_STORED_AMOUNT),
            capacity,
            cell.lastEmissionTick,
            cell.lastUpdateTick,
            dirty || cell.amount > MAX_STORED_AMOUNT
        );
        scheduleIfAbsent(cell.key, tick);
        return true;
    }

    public Cell<D> remove(CellKey<D> key) {
        var entry = cells.entry(key);
        if (entry != null && entry.bucket != null) unschedule(entry);
        Cell<D> removed = cells.remove(key);
        if (removed != null) {
            if (membership != null) membership.accept(key, false);
            lastGameplayTick.remove(key);
            overflowSearches.remove(key);
            markDirty(key);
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
        return spread(tick, capacityAt, beforeSpread, shouldSimulate, canTransfer, afterSpread,
            DynamicAtmosphereServerConfig.snapshot().runtime().maxSpreadSourcesPerMaterialPerTick());
    }

    SpreadResult<D> spread(long tick, ToIntFunction<CellKey<D>> capacityAt,
        Consumer<CellKey<D>> beforeSpread, Predicate<CellKey<D>> shouldSimulate,
        BiPredicate<CellKey<D>, CellKey<D>> canTransfer, Consumer<CellKey<D>> afterSpread, int sourceLimit) {
        List<CellKey<D>> dueSources = pollDueSources(tick, sourceLimit);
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
        int consolidated = consolidateThinSources(tick, capacityAt, sources, canTransfer);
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

    /** Merges thin selected sources whole into a fuller neighbor on any face, without creating cells. */
    private int consolidateThinSources(
        long tick,
        ToIntFunction<CellKey<D>> capacityAt,
        List<CellKey<D>> sources,
        BiPredicate<CellKey<D>, CellKey<D>> canTransfer
    ) {
        if (cohesionUnits == 0) return 0;
        int moved = 0;
        Comparator<CellKey<D>> coordinateOrder = Comparator
            .comparingInt((CellKey<D> key) -> key.x)
            .thenComparingInt(key -> key.y)
            .thenComparingInt(key -> key.z);

        for (CellKey<D> sourceKey : sources) {
            Cell<D> source = cells.get(sourceKey);
            if (source == null || source.amount <= 0 || source.amount > cohesionUnits) {
                continue;
            }

            Cell<D> destination = null;
            for (CellKey<D> neighborKey : neighbors(sourceKey)) {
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
                }
            }
            if (destination == null) continue;
            // The callbacks may change this grid or its terrain. Ask once more for the chosen cell's room and
            // whether the way there is still open, then check that both cells are still the ones read above:
            // cells are immutable, so a changed one is another object. If anything changed, the source stays
            // and its next turn chooses again.
            int destinationCapacity = boundedCapacity(capacityAt.applyAsInt(destination.key));
            if ((long) destination.amount + source.amount > destinationCapacity
                || !canTransfer.test(sourceKey, destination.key)
                || cells.get(sourceKey) != source
                || cells.get(destination.key) != destination) {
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
        return drainDirtyKeys(Integer.MAX_VALUE);
    }

    Set<CellKey<D>> drainDirtyKeys(int limit) {
        var drained = new LinkedHashSet<CellKey<D>>();
        var chunks = dirtyChunks.entrySet().iterator();
        while (chunks.hasNext() && drained.size() < limit) {
            var entry = chunks.next();
            var keys = entry.getValue();
            var iter = keys.iterator();
            while (iter.hasNext() && drained.size() < limit) {
                drained.add(iter.next());
                iter.remove();
            }
            if (keys.isEmpty()) chunks.remove();
            else {
                // A continuously changing busy chunk must not starve later chunks.
                var chunk = entry.getKey();
                chunks.remove();
                dirtyChunks.put(chunk, keys);
                break;
            }
        }
        return Collections.unmodifiableSet(drained);
    }

    Set<CellKey<D>> drainDirtyChunk(D dimension, int chunkX, int chunkZ) {
        var keys = dirtyChunks.remove(new DirtyChunk<>(dimension, chunkX, chunkZ));
        return keys == null ? Set.of() : Collections.unmodifiableSet(keys);
    }

    void clearDirtyKeys() {
        dirtyChunks.clear();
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
        var previous = cells.values();
        for (var cell : previous) markDirty(cell.key());
        if (membership != null) for (var cell : previous) membership.accept(cell.key(), false);
        cells.clear();
        lastGameplayTick.clear();
        deadlines.clear();
        overflowSearches.clear();
    }

    /**
     * One call's worth of spreadOneHop scratch state, pooled rather than allocated fresh per
     * call. A nested spreadOneHop call checks out a different frame instance (see
     * {@link #spreadFramePool}), so it can never alias or corrupt an outer call's live frame.
     */
    private static final class SpreadFrame<D> {
        // Open-addressed coordinates: zero means empty, otherwise the value is an index into keys plus one.
        // Checking coordinates before constructing a key also interns empty neighboring positions.
        int[] ids = new int[2], usedSlots = {};
        final List<CellKey<D>> keys = new ArrayList<>();
        final List<AtmosphereSections.Entry<D>> residents = new ArrayList<>();
        // Each source has six fixed face slots in NEIGHBOR_OFFSETS order.
        int[] sourceIds = {}, neighbors = {}, proposedEdges = {}, proposals = {};
        int[] capacity = {}, amount = {}, incoming = {}, delta = {}, changed = {};
        boolean[] touched = {};
        @SuppressWarnings("unchecked")
        final AtmosphereSections.Entry<D>[] faceEntries = (AtmosphereSections.Entry<D>[]) new AtmosphereSections.Entry<?>[6];
        final int[] deficits = new int[6];
        final int[] limits = new int[6];
        final double[] weights = new double[6];
        int changedCount, proposalCount;

        void prepare(int sources) {
            if (sourceIds.length < sources) {
                int slots = Math.max(sources, sourceIds.length + (sourceIds.length >> 1));
                int faces = slots * 6;
                sourceIds = new int[slots];
                neighbors = new int[faces];
                proposals = new int[faces];
                proposedEdges = new int[faces];
                int maxKeys = faces + slots;
                usedSlots = new int[maxKeys];
                // At most seven distinct keys per source. Keep the table at or below half full.
                ids = new int[Integer.highestOneBit(maxKeys * 4 - 1)];
            }
        }

        int slot(D dimension, int x, int y, int z) {
            int hash = x * 73856093 ^ y * 19349663 ^ z * 83492791 ^ Objects.hashCode(dimension);
            int mask = ids.length - 1;
            int slot = (hash ^ (hash >>> 16)) & mask;
            while (ids[slot] != 0) {
                var key = keys.get(ids[slot] - 1);
                if (key.x == x && key.y == y && key.z == z && Objects.equals(key.dimension, dimension)) break;
                slot = (slot + 1) & mask;
            }
            return slot;
        }

        int id(int slot, CellKey<D> key, AtmosphereSections.Entry<D> resident) {
            int stored = ids[slot];
            if (stored != 0) return stored - 1;
            int id = keys.size();
            keys.add(key);
            residents.add(resident);
            usedSlots[id] = slot;
            ids[slot] = id + 1;
            return id;
        }

        void prepareCells() {
            int n = keys.size();
            if (capacity.length < n) {
                n = Math.max(n, capacity.length + (capacity.length >> 1));
                capacity = new int[n];
                amount = new int[n];
                incoming = new int[n];
                delta = new int[n];
                changed = new int[n];
                touched = new boolean[n];
            }
        }

        void propose(int edge, int transfer) {
            if (transfer == 0) return;
            proposedEdges[proposalCount] = edge;
            proposals[proposalCount++] = transfer;
            incoming[neighbors[edge]] += transfer;
        }

        void reset() {
            for (int i = 0; i < proposalCount; i++) incoming[neighbors[proposedEdges[i]]] = 0;
            for (int i = 0; i < changedCount; i++) {
                int id = changed[i];
                delta[id] = 0;
                touched[id] = false;
            }
            proposalCount = changedCount = 0;
            Arrays.fill(faceEntries, null);
            for (int i = 0; i < keys.size(); i++) ids[usedSlots[i]] = 0;
            keys.clear();
            residents.clear();
        }

        void addDelta(int id, int difference) {
            if (!touched[id]) {
                touched[id] = true;
                changed[changedCount++] = id;
            }
            delta[id] += difference;
        }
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
            frame.reset();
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
        frame.prepare(sources.size());
        long membershipVersion = cells.membershipVersion();
        for (int i = 0; i < sources.size(); i++) {
            var source = sources.get(i);
            var sourceEntry = cells.neighborEntries(source, NEIGHBOR_OFFSETS, frame.faceEntries);
            frame.sourceIds[i] = frame.id(frame.slot(source.dimension, source.x, source.y, source.z), source, sourceEntry);
            for (int face = 0; face < NEIGHBOR_OFFSETS.length; face++) {
                int[] offset = NEIGHBOR_OFFSETS[face];
                int x = source.x + offset[0], y = source.y + offset[1], z = source.z + offset[2];
                int slot = frame.slot(source.dimension, x, y, z);
                int known = frame.ids[slot];
                var resident = frame.faceEntries[face];
                CellKey<D> other;
                if (known != 0) other = frame.keys.get(known - 1);
                else if (resident != null) other = resident.value.key();
                else other = new CellKey<>(source.dimension, x, y, z);
                frame.neighbors[i * 6 + face] = canTransfer.test(source, other)
                    ? frame.id(slot, other, resident) : -1;
            }
        }
        frame.prepareCells();
        // Capacity callbacks may re-enter the grid. Complete them before snapshotting any amounts.
        for (int i = 0; i < frame.keys.size(); i++)
            frame.capacity[i] = capacityAt.applyAsInt(frame.keys.get(i));
        // Amount updates keep their slot. Re-entrant removal or insertion invalidates cached slots.
        boolean reuseSlots = membershipVersion == cells.membershipVersion();
        for (int i = 0; i < frame.keys.size(); i++) {
            var entry = reuseSlots ? frame.residents.get(i) : cells.entry(frame.keys.get(i));
            frame.amount[i] = entry == null ? 0 : entry.value.amount;
        }
        for (int i = 0; i < sources.size(); i++) proposeTransfers(frame, i);

        // Accept competing claims against pre-spread capacity, then apply all deltas in
        // first-touch order. Incoming material cannot become a source during this pass.
        for (int i = 0; i < frame.proposalCount; i++) {
            int edge = frame.proposedEdges[i];
            int source = frame.sourceIds[edge / 6];
            int dest = frame.neighbors[edge];
            int requested = frame.incoming[dest];
            int spare = Math.max(0, boundedCapacity(frame.capacity[dest]) - frame.amount[dest]);
            int accepted = (int) ((long) frame.proposals[i] * Math.min(spare, requested) / requested);
            if (accepted == 0) continue;
            recordTransfer(frame.keys.get(source), frame.keys.get(dest), accepted);
            frame.addDelta(source, -accepted);
            frame.addDelta(dest, accepted);
        }
        int moved = 0;
        for (int i = 0; i < frame.changedCount; i++) {
            int id = frame.changed[i];
            int delta = frame.delta[id];
            moved += Math.max(0, delta);
            applyDelta(frame.keys.get(id), delta, tick, capacityAt);
        }
        return moved;
    }

    private void proposeTransfers(SpreadFrame<D> frame, int sourceIndex) {
        int source = frame.sourceIds[sourceIndex];
        int sourceAmount = frame.amount[source];
        if (sourceAmount <= 0 || frame.capacity[source] < 0) return;
        int sourceCapacity = boundedCapacity(frame.capacity[source]);
        int totalCapacity = sourceCapacity;
        long totalAmount = sourceAmount;
        int firstEdge = sourceIndex * 6;
        for (int face = 0; face < 6; face++) {
            int dest = frame.neighbors[firstEdge + face];
            if (dest < 0 || frame.capacity[dest] <= 0) continue;
            totalCapacity += boundedCapacity(frame.capacity[dest]);
            totalAmount += frame.amount[dest];
        }
        if (totalCapacity == 0) return;
        int available = sourceAmount - weightedTarget(totalAmount, sourceCapacity, totalCapacity);
        if (available <= 0) return;
        var key = frame.keys.get(source);
        // One combined direction per source, read once: wind, lift over liquid and whatever joins them later.
        var current = flow == null ? null : flow.current(key);
        double strength = current == null ? 0 : Math.min(1, Math.sqrt(current.lengthSqr()));
        int totalDeficit = 0;
        double totalWeight = 0;
        for (int face = 0; face < 6; face++) {
            int dest = frame.neighbors[firstEdge + face];
            frame.deficits[face] = 0;
            if (dest < 0 || frame.capacity[dest] <= 0) continue;
            int capacity = boundedCapacity(frame.capacity[dest]);
            int deficit = Math.max(0, weightedTarget(totalAmount, capacity, totalCapacity) - frame.amount[dest]);
            if (deficit == 0) continue;
            totalDeficit += deficit;
            double along = strength == 0 ? 0 : along(current, NEIGHBOR_OFFSETS[face]);
            double weight = deficit * directionWeight(along, strength);
            if (weight == 0) continue;
            frame.deficits[face] = deficit;
            frame.weights[face] = weight;
            frame.limits[face] = strength == 0 ? deficit
                : faceLimit(deficit, Math.max(0, capacity - frame.amount[dest]), along);
            totalWeight += weight;
        }
        double remaining = Math.min(available, totalDeficit);
        // A face that cannot take its share is filled to its limit, and the rest is shared again
        // between the others. Every extra round closes at least one face, so six rounds are enough.
        for (boolean closed = true; closed && totalWeight > 0; ) {
            closed = false;
            double share = remaining / totalWeight;
            for (int face = 0; face < 6; face++) {
                if (frame.deficits[face] == 0 || share * frame.weights[face] <= frame.limits[face]) continue;
                frame.propose(firstEdge + face, frame.limits[face]);
                remaining -= frame.limits[face];
                totalWeight -= frame.weights[face];
                frame.deficits[face] = 0;
                closed = true;
            }
        }
        for (int face = 0; face < 6; face++) {
            if (frame.deficits[face] == 0) continue;
            frame.propose(firstEdge + face, (int) (remaining * frame.weights[face] / totalWeight));
        }
    }

    private static double along(net.minecraft.world.phys.Vec3 current, int[] offset) {
        return current.x * offset[0] + current.y * offset[1] + current.z * offset[2];
    }

    /**
     * How much a face counts when outgoing material is divided. {@code strength} is the length of
     * the combined direction (0 to 1) and {@code along} is its part toward the face. Still air gives
     * every face 1. A face square to the direction always keeps 1, while the one ahead grows to 16
     * and the one behind drops to 0 at full strength, so sides matter less and less without ever
     * being shut, and a slanted direction favors every face it leans toward.
     */
    static double directionWeight(double along, double strength) {
        double ahead = Math.max(0, 1 + along);
        return ahead * (1 - strength + strength * ahead * ahead * ahead);
    }

    /**
     * Most that one face may be offered. Even spreading stops at the face's fair share; the
     * combined direction may push a face ahead of it further, up to its free room at full strength.
     */
    static int faceLimit(int fairShare, int spare, double along) {
        if (spare <= fairShare) return spare;
        return fairShare + (int) (Math.max(0, Math.min(1, along)) * (spare - fairShare));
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
                visitsRemaining--;
                CellKey<D> candidate = edge.destination;
                if (search.visited.contains(candidate)) {
                    continue;
                }
                if (!canTransfer.test(edge.source, candidate)) {
                    continue;
                }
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

    private void applyDelta(CellKey<D> key, int delta, long tick, ToIntFunction<CellKey<D>> capacityAt) {
        Cell<D> existing = cells.get(key);
        int current = existing == null ? 0 : existing.amount;
        int next = current + delta;
        if (next <= 0) {
            remove(key);
            return;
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

    private List<CellKey<D>> pollDueSources(long tick, int limit) {
        if (!hasDueWork(tick)) return List.of();
        List<CellKey<D>> result = new ArrayList<>(Math.min(limit, cells.size()));
        while (result.size() < limit && hasDueWork(tick)) {
            var bucket = deadlines.get(deadlines.firstLongKey());
            while (result.size() < limit && bucket.first != null) {
                var entry = bucket.first;
                result.add(entry.value.key());
                unschedule(entry);
            }
        }
        return result;
    }

    boolean hasDueWork(long tick) {
        return !deadlines.isEmpty() && deadlines.firstLongKey() <= tick;
    }

    private void unschedule(AtmosphereSections.Entry<D> entry) {
        var bucket = entry.bucket;
        if (entry.previousDue == null) bucket.first = entry.nextDue;
        else entry.previousDue.nextDue = entry.nextDue;
        if (entry.nextDue == null) bucket.last = entry.previousDue;
        else entry.nextDue.previousDue = entry.previousDue;
        if (bucket.first == null) deadlines.remove(bucket.tick);
        entry.bucket = null;
        entry.previousDue = entry.nextDue = null;
    }

    private void scheduleIfAbsent(CellKey<D> key, long tick) {
        var entry = cells.entry(key);
        if (entry == null || entry.bucket != null) return;
        // Shift the material's cadence origin per position. Cells restored together keep
        // independent phases, and a serviced cell returns to the same phase next cycle.
        int phase = 0;
        if (stagger) {
            int hash = key.x() * 73856093 ^ key.y() * 19349663 ^ key.z() * 83492791 ^ phaseSalt;
            phase = (hash ^ (hash >>> 16)) & Integer.MAX_VALUE;
        }
        long dueTick = nextSimulationTick.applyAsLong(tick - phase) + phase;
        var bucket = deadlines.get(dueTick);
        if (bucket == null) {
            bucket = new DueBucket<>(dueTick);
            deadlines.put(dueTick, bucket);
        }
        entry.bucket = bucket;
        entry.previousDue = bucket.last;
        if (bucket.last == null) bucket.first = entry;
        else bucket.last.nextDue = entry;
        bucket.last = entry;
    }

    private void refreshCapacity(CellKey<D> key, int capacity, long tick) {
        Cell<D> existing = cells.get(key);
        int bounded = boundedCapacity(capacity);
        if (existing != null && existing.capacity != bounded) {
            putCell(key, existing.amount, bounded, existing.lastEmissionTick, tick);
        }
    }

    private void putCell(CellKey<D> key, int amount, int capacity, long emissionTick, long updateTick) {
        putCell(key, amount, capacity, emissionTick, updateTick, true);
    }

    private void putCell(CellKey<D> key, int amount, int capacity, long emissionTick, long updateTick, boolean dirty) {
        var old = cells.put(key, new Cell<>(key, amount, capacity, emissionTick, updateTick));
        if (old == null && membership != null) membership.accept(key, true);
        if (dirty && (old == null || old.amount() != amount)) markDirty(key);
    }

    private static int boundedCapacity(int capacity) {
        return Math.max(0, Math.min(MAX_AMOUNT, capacity));
    }

    private static int weightedTarget(long totalAmount, int capacity, int totalCapacity) {
        return (int) Math.min(capacity, totalAmount * capacity / totalCapacity);
    }

    private static <D> List<CellKey<D>> neighbors(CellKey<D> key) {
        List<CellKey<D>> neighbors = new ArrayList<>(NEIGHBOR_OFFSETS.length);
        for (int[] offset : NEIGHBOR_OFFSETS) {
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

    public record CellKey<D>(D dimension, int x, int y, int z) {
        @Override public int hashCode() {
            int h = Objects.hashCode(dimension) ^ x * 0x9e3779b9 ^ y * 0x85ebca6b ^ z * 0xc2b2ae35;
            h ^= h >>> 16;
            h *= 0x7feb352d;
            h ^= h >>> 15;
            h *= 0x846ca68b;
            return h ^ (h >>> 16);
        }
    }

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

    static final class DueBucket<D> {
        final long tick;
        AtmosphereSections.Entry<D> first, last;
        DueBucket(long tick) { this.tick = tick; }
    }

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
