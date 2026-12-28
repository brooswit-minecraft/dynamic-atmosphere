package io.github.brooswitminecraft.dynamicatmosphere.client;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGridLayout;
import io.github.brooswitminecraft.dynamicatmosphere.VaporColumnIndex;

/** Main-thread state; no Minecraft dependencies so packet/lifecycle behavior is testable. */
public final class AtmosphereClientCache {
    public static final int DEFAULT_CELL_BUDGET = 200_000;
    private static final int TRANSITION_TICKS = 10;

    public record Cell(int x, int y, int z) { }
    public record Chunk(int x, int z) { }
    public record Update(Cell cell, int amount, int capacity) { }
    /** Render amount is interpolated fullness scaled to 0..1000, not stored material. */
    public record VisibleCell(Cell cell, float amount) { }
    private record Amount(float from, float target, long since, int material, int capacity, int duration, long liveGeneration) {
        Amount(float from, float target, long since, int material, int capacity, long liveGeneration) {
            this(from, target, since, material, capacity,
                io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.snapshot().transitionTicks(), liveGeneration);
        }
        Amount confirmed(long generation) {
            // Confirm an identical historical value without resetting its existing opacity transition.
            return liveGeneration == generation ? this
                : new Amount(from, target, since, material, capacity, duration, generation);
        }
        float at(double tick) {
            if (duration == 0) return target;
            double progress = Math.clamp((tick - since) / duration, 0.0, 1.0);
            return (float) (from + (target - from) * progress);
        }
    }

    private final Map<Cell, Amount> cells = new LinkedHashMap<>(16, 0.75f, true);
    // An active cell has no expiry entry. Deadlines can arrive out of order after config reload.
    private final TreeMap<Long, Set<Cell>> fadeExpiries = new TreeMap<>();
    private final Map<Chunk, Set<Cell>> chunkMembers = new LinkedHashMap<>();
    private final Set<Chunk> dirtyChunks = new java.util.LinkedHashSet<>();
    /** Chunks live authority has ever declared for the current dimension/session; a disk restore
     *  must never write into one of these, even if the specific cell it names was never touched. */
    private final Set<Chunk> knownAuthoritative = new HashSet<>();
    private boolean wholeWorldAuthoritative;
    private final AtmosphereLodHierarchy lod;
    private final VaporColumnIndex vaporColumns;
    private final int baseCellSize;
    private final int cellBudget;
    private Predicate<Cell> detailedView = cell -> true;
    private Map<Cell, Update> snapshot;
    private Set<Chunk> snapshotChunks;
    private boolean wholeViewSnapshot;
    private String dimension;
    private boolean hasSnapshot;
    // A committed reset defines a new live authority scope. Previous amounts outside that scope
    // remain fog history without an O(n) demotion scan or a separate unbounded per-cell map.
    private long wispGeneration = 1;
    private long tick;
    private long revision;
    private long detailedRevision = -1;
    private List<Cell> detailedCells = List.of();
    private List<AtmosphereClientView.CoarseCell> coarseCells = List.of();
    private long coarseTick = Long.MIN_VALUE;
    private long viewX = Long.MIN_VALUE;
    private long viewZ = Long.MIN_VALUE;
    private int viewDistance = -1;

    public AtmosphereClientCache() {
        this(io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.snapshot().allocation().cellBudget());
    }

    AtmosphereClientCache(int cellBudget) {
        this(cellBudget, AtmosphereGridLayout.CELL_SIZE, 2, 2, true);
    }

    AtmosphereClientCache(int cellBudget, int baseCellSize, int rootLevel, double reachMultiplier) {
        this(cellBudget, baseCellSize, rootLevel, reachMultiplier, false);
    }

    private AtmosphereClientCache(int cellBudget, int baseCellSize, int rootLevel, double reachMultiplier, boolean indexVapor) {
        this.vaporColumns = indexVapor ? new VaporColumnIndex() : null;
        if (cellBudget < 1) throw new IllegalArgumentException("cell budget must be positive");
        this.cellBudget = cellBudget;
        this.baseCellSize = baseCellSize;
        this.lod = new AtmosphereLodHierarchy(baseCellSize, rootLevel, reachMultiplier);
    }

    void setReachMultiplier(double reach) { lod.setReachMultiplier(reach); }

    public void changeDimension(String nextDimension) {
        if (!Objects.equals(dimension, nextDimension)) {
            clear();
            dimension = nextDimension;
        }
    }

    public void clear() {
        cells.clear();
        fadeExpiries.clear();
        chunkMembers.clear();
        if (vaporColumns != null) vaporColumns.clear();
        dirtyChunks.clear();
        lod.clear();
        snapshot = null;
        snapshotChunks = null;
        detailedView = cell -> true;
        dimension = null;
        hasSnapshot = false;
        wispGeneration = 1;
        knownAuthoritative.clear();
        wholeWorldAuthoritative = false;
        tick = 0;
        revision++;
        detailedRevision = -1;
        detailedCells = List.of();
        coarseCells = List.of();
        coarseTick = Long.MIN_VALUE;
        viewDistance = -1;
    }

    public void apply(String packetDimension, boolean reset, List<Update> updates) {
        apply(packetDimension, reset, reset, updates);
    }

    public void apply(String packetDimension, boolean reset, boolean snapshotEnd, List<Update> updates) {
        apply(packetDimension, reset, snapshotEnd, List.of(), updates, true);
    }

    public void apply(String packetDimension, boolean reset, boolean snapshotEnd, List<Chunk> authoritativeChunks, List<Update> updates) {
        apply(packetDimension, reset, snapshotEnd, authoritativeChunks, updates, false);
    }

    private void apply(String packetDimension, boolean reset, boolean snapshotEnd, List<Chunk> authoritativeChunks,
                       List<Update> updates, boolean legacyWholeView) {
        if (dimension == null || !dimension.equals(packetDimension)) {
            return;
        }
        if (reset) {
            snapshot = new LinkedHashMap<>();
            snapshotChunks = new HashSet<>();
            wholeViewSnapshot = legacyWholeView;
        }
        if (snapshot != null) {
            snapshotChunks.addAll(authoritativeChunks);
            knownAuthoritative.addAll(authoritativeChunks);
            for (Update update : updates) {
                snapshot.put(update.cell(), update);
            }
            if (!snapshotEnd) {
                return;
            }
            // Everything reconciled for this completed snapshot (including its continuation
            // updates) gets this generation. Unreconciled older cells keep their fog history only.
            wispGeneration++;
            if (wholeViewSnapshot) {
                Map<Cell, Amount> previous = new LinkedHashMap<>(cells);
                cells.clear();
                fadeExpiries.clear();
                dirtyChunks.addAll(chunkMembers.keySet());
                chunkMembers.clear();
                if (vaporColumns != null) vaporColumns.clear();
                lod.clear();
                reconcile(previous, snapshot.values());
                wholeWorldAuthoritative = true;
            } else {
                reconcile(cells, omittedUpdates());
                reconcile(cells, snapshot.values().stream()
                    .filter(update -> snapshotChunks.contains(chunk(update.cell()))).toList());
            }
            snapshot = null;
            snapshotChunks = null;
            hasSnapshot = true;
        } else if (hasSnapshot && !snapshotEnd) {
            knownAuthoritative.addAll(authoritativeChunks);
            reconcile(cells, updates);
        }
        trim();
    }

    private List<Update> omittedUpdates() {
        Cell omitted = null;
        for (Chunk key : snapshotChunks) {
            Set<Cell> members = chunkMembers.get(key);
            if (members == null) continue;
            for (Cell cell : members) {
                if (snapshot.containsKey(cell)) continue;
                if (omitted != null) {
                    // Reconciliation touches the access-ordered cache. Preserve its eviction
                    // order when several missing cells start or continue fading together.
                    var ordered = new ArrayList<Update>();
                    for (var entry : cells.entrySet()) {
                        if (snapshotChunks.contains(chunk(entry.getKey())) && !snapshot.containsKey(entry.getKey())) {
                            ordered.add(new Update(entry.getKey(), 0, entry.getValue().capacity()));
                        }
                    }
                    return ordered;
                }
                omitted = cell;
            }
        }
        return omitted == null ? List.of() : List.of(new Update(omitted, 0, cells.get(omitted).capacity()));
    }

    private Chunk chunk(Cell cell) {
        return new Chunk(Math.floorDiv(cell.x(), 16 / baseCellSize), Math.floorDiv(cell.z(), 16 / baseCellSize));
    }

    /** Raw last-known values, never interpolated opacity. Disk integration owns world/dimension identity. */
    public List<Update> exportUpdates() {
        return cells.entrySet().stream()
            .map(entry -> new Update(entry.getKey(), entry.getValue().material(), entry.getValue().capacity())).toList();
    }

    /**
     * Only the chunks that changed since the last call, keyed by chunk; a chunk mapped to an
     * empty list means every cell it held was removed (explicit deletion signal), so a checkpoint
     * writer never has to re-export or re-serialize chunks that did not change.
     */
    public Map<Chunk, List<Update>> exportDirty() {
        if (dirtyChunks.isEmpty()) return Map.of();
        var result = new LinkedHashMap<Chunk, List<Update>>();
        for (Chunk key : dirtyChunks) {
            Set<Cell> members = chunkMembers.get(key);
            if (members == null || members.isEmpty()) {
                result.put(key, List.of());
            } else {
                var list = new ArrayList<Update>(members.size());
                for (Cell cell : members) {
                    Amount amount = cells.get(cell);
                    list.add(new Update(cell, amount.material(), amount.capacity()));
                }
                result.put(key, list);
            }
        }
        dirtyChunks.clear();
        return result;
    }

    /**
     * Seed before/while receiving authority; cached visuals appear immediately and do not authorize
     * deltas. Only chunks live authority has never declared are eligible: a completed live snapshot
     * must not discard delayed history for chunks it never touched, and a still-in-progress partial
     * snapshot must already exclude the chunks it has declared so far, not just the final set.
     */
    public void restore(List<Update> updates) {
        if (!wholeWorldAuthoritative) {
            for (Update update : updates) {
                if (knownAuthoritative.contains(chunk(update.cell())) || cells.containsKey(update.cell())) continue;
                int material = Math.clamp(update.amount(), 0, io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid.MAX_STORED_AMOUNT);
                int capacity = Math.clamp(update.capacity(), 0, io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid.MAX_AMOUNT);
                float fullness = capacity == 0 ? 0 : Math.min(1000, material * 1000.0f / capacity);
                if (material > 0) {
                    put(update.cell(), new Amount(fullness, fullness, tick, material, capacity, 0), true);
                }
            }
        }
        trim();
        revision++;
    }

    public void setDetailedView(Predicate<Cell> contains) {
        detailedView = Objects.requireNonNull(contains);
        detailedRevision = -1;
        trim();
    }

    public void setView(double cameraX, double cameraZ, int viewChunks) {
        long x = (long) Math.floor(cameraX / 16.0);
        long z = (long) Math.floor(cameraZ / 16.0);
        if (viewX == x && viewZ == z && viewDistance == viewChunks) return;
        viewX = x;
        viewZ = z;
        viewDistance = viewChunks;
        setDetailedView(cell -> {
            Chunk chunk = chunk(cell);
            return AtmosphereClientView.containsChunk(chunk.x(), chunk.z(), cameraX, cameraZ, viewChunks);
        });
    }

    private void trim() {
        if (cells.size() <= cellBudget) return;
        var iterator = cells.entrySet().iterator();
        while (cells.size() > cellBudget && iterator.hasNext()) {
            var entry = iterator.next();
            if (!detailedView.test(entry.getKey())) {
                lod.remove(entry.getKey(), tick);
                cancelExpiry(entry.getKey(), entry.getValue());
                if (vaporColumns != null && entry.getValue().material() > 0) {
                    var cell = entry.getKey();
                    vaporColumns.remove(cell.x(), cell.y(), cell.z());
                }
                markRemoved(entry.getKey());
                iterator.remove();
                revision++;
            }
        }
    }

    private void reconcile(Map<Cell, Amount> previous, Iterable<Update> updates) {
        revision++;
        for (Update update : updates) {
            int material = Math.clamp(update.amount(), 0, io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid.MAX_STORED_AMOUNT);
            int capacity = Math.clamp(update.capacity(), 0, io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid.MAX_AMOUNT);
            float target = capacity == 0 ? 0 : Math.min(1000, material * 1000.0f / capacity);
            Amount old = previous.get(update.cell());
            if (old == null && material == 0) {
                continue;
            }
            if (old != null && old.material() == material && old.capacity() == capacity) {
                // For an already resident cell only provenance can change. Do not touch
                // its LOD/expiry signals; a whole-view rebuild still needs normal insertion.
                Amount confirmed = old.confirmed(wispGeneration);
                if (previous == cells) cells.put(update.cell(), confirmed);
                else put(update.cell(), confirmed, false);
                continue;
            }
            put(update.cell(), new Amount(old == null ? 0 : old.at(tick), target, tick, material, capacity, wispGeneration), true);
        }
    }

    private void put(Cell cell, Amount amount, boolean dirty) {
        Amount prior = cells.put(cell, amount);
        // Repeated authoritative values preserve interpolation, expiry and LOD signals.
        // Whole-view snapshots rebuild into an empty map, so they still seed the hierarchy.
        if (prior == amount) return;
        if (vaporColumns != null) {
            boolean wasOccupied = prior != null && prior.material() > 0;
            boolean occupied = amount.material() > 0;
            if (occupied && !wasOccupied) vaporColumns.add(cell.x(), cell.y(), cell.z());
            if (wasOccupied && !occupied) vaporColumns.remove(cell.x(), cell.y(), cell.z());
        }
        cancelExpiry(cell, prior);
        if (amount.material() == 0) {
            long deadline = amount.since() + amount.duration();
            fadeExpiries.computeIfAbsent(deadline, ignored -> new java.util.LinkedHashSet<>()).add(cell);
        }
        lod.put(cell, amount.from(), amount.target(), amount.since(), tick);
        Chunk key = chunk(cell);
        chunkMembers.computeIfAbsent(key, ignored -> new HashSet<>()).add(cell);
        if (dirty) dirtyChunks.add(key);
    }

    private void cancelExpiry(Cell cell, Amount amount) {
        if (amount == null || amount.material() != 0) return;
        long deadline = amount.since() + amount.duration();
        Set<Cell> bucket = fadeExpiries.get(deadline);
        if (bucket != null) {
            bucket.remove(cell);
            if (bucket.isEmpty()) fadeExpiries.remove(deadline);
        }
    }

    private void markRemoved(Cell cell) {
        Chunk key = chunk(cell);
        Set<Cell> members = chunkMembers.get(key);
        if (members != null) {
            members.remove(cell);
            if (members.isEmpty()) chunkMembers.remove(key);
        }
        dirtyChunks.add(key);
    }

    AtmosphereLodHierarchy.Selection lodSelection(double x, double y, double z, int viewChunks) {
        return lod.select(x, y, z, viewChunks, tick);
    }

    double renderTick(float partialTick) { return tick + Math.clamp(partialTick, 0, 1); }

    public void advance() {
        tick++;
        while (!fadeExpiries.isEmpty() && fadeExpiries.firstKey() <= tick) {
            for (Cell cell : fadeExpiries.pollFirstEntry().getValue()) {
                cells.remove(cell);
                lod.remove(cell, tick);
                markRemoved(cell);
            }
            revision++;
        }
    }

    public List<VisibleCell> visibleDetailed(float partialTick) {
        if (detailedRevision != revision) {
            detailedCells = cells.keySet().stream().filter(detailedView).toList();
            detailedRevision = revision;
        }
        var result = new ArrayList<VisibleCell>(detailedCells.size());
        for (Cell key : detailedCells) {
            Amount value = cells.get(key);
            if (value == null) continue;
            float amount = value.at(tick + Math.clamp(partialTick, 0, 1));
            if (amount > 0) result.add(new VisibleCell(key, amount));
        }
        return result;
    }

    /** Rebuild at most twice per second, never aggregate the entire cache each frame. */
    public List<AtmosphereClientView.CoarseCell> coarseCells() {
        if (coarseTick == Long.MIN_VALUE || tick - coarseTick >= 10) {
            coarseCells = AtmosphereClientView.aggregate(visible(0), baseCellSize);
            coarseTick = tick;
        }
        return coarseCells;
    }

    public List<VisibleCell> visible(float partialTick) {
        List<VisibleCell> result = new ArrayList<>(cells.size());
        for (var entry : cells.entrySet()) {
            float amount = entry.getValue().at(tick + Math.clamp(partialTick, 0, 1));
            if (amount > 0) {
                result.add(new VisibleCell(entry.getKey(), amount));
            }
        }
        return result;
    }

    public int size() {
        return cells.size();
    }

    void collectRainCandidates(int cellX, int cellZ, int minBlockY, int height, BitSet target) {
        if (vaporColumns != null) vaporColumns.collect(cellX, cellZ, minBlockY, height, target);
    }

    boolean rains(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos center,
                  java.util.List<io.github.brooswitminecraft.dynamicatmosphere.VaporRain.Rule> rules) {
        var amount = cells.get(new Cell(center.getX() >> 2,center.getY() >> 2,center.getZ() >> 2));
        return amount != null && io.github.brooswitminecraft.dynamicatmosphere.VaporRain.qualifies(
            level,center,amount.material(),amount.capacity(),rules);
    }

    double formationChance(net.minecraft.client.multiplayer.ClientLevel level, AtmosphereLodHierarchy.Volume leaf) {
        var amount = cells.get(new Cell(leaf.x,leaf.y,leaf.z));
        if (amount == null || amount.material() <= 0) return 0;
        var center = new net.minecraft.core.BlockPos(leaf.x*4+2,leaf.y*4+2,leaf.z*4+2);
        return io.github.brooswitminecraft.dynamicatmosphere.VaporRain.formationChance(
            level,center,amount.material(),amount.capacity());
    }

    /** Raw committed live authority only, never disk-restored historical vapor or a partial snapshot. */
    int liveWispAmount(Cell cell) {
        if (!hasSnapshot || snapshot != null) return 0;
        // Ordinary deltas deliberately omit chunk-scope declarations. Trust the cell's own
        // committed network provenance, not a full-snapshot chunk set or historical cache record.
        Amount amount = cells.get(cell);
        return amount == null || amount.liveGeneration() != wispGeneration ? 0 : amount.material();
    }

    int storedAmount(Cell cell) {
        Amount amount = cells.get(cell);
        return amount == null ? 0 : amount.material();
    }

    int pendingSize() {
        return snapshot == null ? 0 : snapshot.size();
    }
}
