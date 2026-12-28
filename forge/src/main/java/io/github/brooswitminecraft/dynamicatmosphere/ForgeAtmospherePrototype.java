package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Comparator;
import java.util.ArrayList;


import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Optional;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import org.slf4j.Logger;

/**
 * Bounded server-side atmospheric grids and delivery adapter. Each material
 * keeps its own fixed cell size, sparse persistence, and conservative spreading.
 */
final class ForgeAtmospherePrototype {

    private static final Logger LOGGER = LogUtils.getLogger();
    // At most 256 scheduled sources in four 64-source slices per server tick, across all grids.
    // A small slice also bounds the number of terrain capacity queries before yielding.
    static final int SPREAD_SLICE = 64;
    static final int SPREAD_SLICES_PER_TICK = 4;
    static final int DIRTY_KEYS_PER_GRID_PER_TICK = 512;
    static final int MATERIAL_DIRTY_KEYS_PER_TICK = 2048;
    private int simulationCursor;
    private int materialDirtyCursor;

    private static DynamicAtmosphereServerConfig.Snapshot tuning() {
        return DynamicAtmosphereServerConfig.snapshot();
    }

    private static final int UNKNOWN_VIEW_RADIUS = -1;

    private long serverTicks;
    private final ThermalField<ResourceKey<Level>> thermal = new ThermalField<>(this::markDirtyChunkUnsaved);
    private final Map<AtmosphereGrid.CellKey<ResourceKey<Level>>,Integer> thermalMaterialCounts = new HashMap<>();
    private static final int THERMAL_CELLS_PER_TICK = 64;
    private static final int THERMAL_DIRTY_CHUNKS_PER_TICK = 4, THERMAL_DIRTY_MIN_AGE_TICKS = 20;
    private ThermalEnvironment thermalEnvironment;
    private final PlayerWindSender playerWind = new PlayerWindSender();
    private long producerCycles;
    private long producerChecks;
    private long producerSamples;
    private int producerLastCycleChunks;
    private long gridEmissions;
    private long rainEmissions;
    private long darkGroundEmissions;
    private long materialMoved;
    private final OptionalAtmosphereMetrics optionalMetrics = OptionalAtmosphereMetrics.discover();
    private long fanCellsChecked, fanRequests, fanBlocked, fanTransfers, fanMaterialMoved;
    private long evaporationSamples, evaporationTemperatureSkips, evaporationTransfers;
    private long condensationChecks;
    private long waterBlocksCreated;
    private long materialCondensed;
    private long waterRemovalEmissions;
    private int blockedOverflow;
    private int sourcesProcessed;
    private boolean workRemaining;
    private boolean searchLimited;
    private long pressureBreaks;
    private long pressureSearchLimits;
    private int pressureAttempts;
    private int importsRemaining;
    private long payloadsSent;
    private long smokeEmissions;
    private long smokeProducerChecks;
    private long smokeProducerCycles;
    private long smokePayloadsSent;
    private long materialPayloadsSent;
    private UUID worldId;
    private final Map<ResourceKey<Level>, VaporColumnIndex> vaporColumns = new HashMap<>();
    private final AtmosphereGrid<ResourceKey<Level>> grid = AtmosphereGrid.staggered(AtmosphereGridLayout::nextSimulationTick, "dynamicatmosphere:vapor");
    private final Map<ChunkKey, ChunkState> chunks = new HashMap<>();
    private final Map<ChunkKey, LevelChunk> pendingLoads = new LinkedHashMap<>();
    private final AtmosphereProducerSchedule<ChunkKey> producerSchedule = new AtmosphereProducerSchedule<>();
    private final AtmosphereFanSchedule<ChunkKey> fanSchedule = new AtmosphereFanSchedule<>();
    private final AtmosphereSyncPlanner<UUID, ResourceKey<Level>> syncPlanner =
        new AtmosphereSyncPlanner<>(AtmosphereGridPayload.MAX_CELLS_PER_PAYLOAD);
    private final PacedSyncQueue<UUID, AtmosphereSyncPlanner.Update<ResourceKey<Level>>> syncQueue =
        new PacedSyncQueue<>(ForgeAtmospherePrototype::operationWeight, AtmosphereSyncPlanner.Update::reset,
            ForgeAtmospherePrototype::splitAtmosphereUpdate);
    /**
     * MINECRAFT-436 review (second round): a player due for a periodic full resync, found busy
     * (still draining a prior generation) or never reached this tick (an earlier channel in
     * rotation order exhausted the shared budget before this channel's turn), must not simply
     * lose that due-ness -- otherwise repeated due/busy alignment, or a rotation phase-lock, can
     * starve a channel's periodic resync indefinitely even though its ordinary data keeps flowing
     * fine. Each channel remembers "this player is owed a periodic resync" here until it is
     * actually idle and applies it (see {@code syncPlayer}/{@code syncSmokePlayer}/{@code
     * syncMaterialPlayer}), independent of whether this tick's budget or rotation order even
     * reached that channel.
     */
    private final Set<UUID> pendingFullSnapshot = new HashSet<>();
    /**
     * MINECRAFT-436 review (sixth round): a process-wide allocator for {@code ChunkState}'s
     * {@code incarnation} token (see that field's doc) -- handed out once per {@code ChunkState}
     * ever created, whether a fresh import, a replacement at an already-tracked key, or a reload
     * after an unload. A single counter, not a per-coordinate map, so this adds no per-chunk
     * bookkeeping at all.
     */
    private long nextIncarnation = 1;
    /**
     * MINECRAFT-436: the shared cross-tick cache of one chunk's already-built, capacity-resolved
     * cell list, reused across every overlapping player's view. A cache hit requires the SAME
     * (incarnation, amountRevision, terrainGeneration) triple as when the entry was built -- see
     * {@code ChunkState.incarnation}'s doc for why incarnation uniqueness needs no persistent
     * per-coordinate state, and {@code ChunkState.amountRevision}'s doc for the within-incarnation
     * half -- so amount-only, capacity-only, AND chunk-incarnation changes are all still always
     * picked up, just without re-deriving a chunk's cells on a tick where it provably has not
     * changed any of those three ways. Entries are dropped on unload/replacement purely as memory
     * hygiene (see {@code dropSharedChunkCellCache}); it is never required for correctness, since
     * a stale entry's incarnation can never match a new one's.
     */
    private final Map<ChunkKey, CachedChunkCells<AtmosphereSyncPlanner.Cell>> chunkCellCache = new HashMap<>();
    private final AtmosphereGrid<ResourceKey<Level>> smokeGrid =
        AtmosphereGrid.staggered(SmokeGridLayout::nextSimulationTick, "dynamicatmosphere:smoke");
    private final List<RecurringSourcePass> recurringPasses = new ArrayList<>();
    private int nextRecurringPass;
    private final SmokeSyncPlanner<UUID, ResourceKey<Level>> smokeSyncPlanner =
        new SmokeSyncPlanner<>(SmokeGridPayload.MAX_CELLS_PER_PAYLOAD);
    private final PacedSyncQueue<UUID, SmokeSyncPlanner.Update<ResourceKey<Level>>> smokeSyncQueue =
        new PacedSyncQueue<>(ForgeAtmospherePrototype::operationWeight, SmokeSyncPlanner.Update::reset,
            ForgeAtmospherePrototype::splitSmokeUpdate);
    /** See {@link #pendingFullSnapshot}; same latch, for the smoke channel. */
    private final Set<UUID> pendingSmokeFullSnapshot = new HashSet<>();
    /** See {@link #chunkCellCache}; same cross-tick cache, for the smoke channel. */
    private final Map<ChunkKey, CachedChunkCells<SmokeSyncPlanner.Cell>> smokeChunkCellCache = new HashMap<>();
    private final Map<AtmosphereMaterial, AtmosphereGrid<ResourceKey<Level>>> materialGrids =
        createMaterialGrids();
    private final Map<AtmosphereMaterial, SmokeSyncPlanner<UUID, ResourceKey<Level>>> materialSyncPlanners =
        createMaterialSyncPlanners();
    private final Map<AtmosphereMaterial, PacedSyncQueue<UUID, SmokeSyncPlanner.Update<ResourceKey<Level>>>> materialSyncQueues =
        createMaterialSyncQueues();
    /** See {@link #pendingFullSnapshot}; same latch, one per material channel. */
    private final Map<AtmosphereMaterial, Set<UUID>> pendingMaterialFullSnapshot = createMaterialPendingFullSnapshots();
    /** See {@link #chunkCellCache}; one cross-tick cache per material channel. */
    private final Map<AtmosphereMaterial, Map<ChunkKey, CachedChunkCells<SmokeSyncPlanner.Cell>>> materialChunkCellCaches =
        createMaterialChunkCellCaches();
    private final DustGameplay dustGameplay = DustGameplay.create();
    private final ObsidianPowderGameplay obsidianPowderGameplay = ObsidianPowderGameplay.create();
    private final VoidGasGameplay voidGasGameplay = VoidGasGameplay.create();
    private final SlimeGameplay slimeGameplay = SlimeGameplay.create();
    private final ExhaustGameplay exhaustGameplay = ExhaustGameplay.create();
    private final NetherGasGameplay netherGasGameplay = NetherGasGameplay.create();
    private final PortalTransferSink portalTransferSink = PortalTransferSink.create();
    private final Map<AtmosphereMaterial, AtmosphereProducerSchedule<ChunkKey>> materialProducerSchedules =
        createMaterialProducerSchedules();
    private final Map<AtmosphereMaterial, List<AtmosphereMaterialProducer>> materialProducerHooks =
        createMaterialProducerHooks();
    private final Map<AtmosphereMaterial, Long> nextMaterialProducerTicks = createMaterialProducerTicks();
    /**
     * MINECRAFT-435: at most one {@link PortalChunkScanner} scan actually completes per visited
     * chunk per tick, shared by the OBSIDIAN_POWDER and NETHER_GAS producer hooks below -- both
     * need the same chunk's Nether/End portal positions, on whichever of their (independent)
     * cadences visits the chunk first. Cleared every tick in {@link #tick}; never read across
     * ticks, so a stale entry left behind by an unvisited chunk is harmless.
     */
    private final Map<ChunkKey, PortalChunkScanner.Scan> portalScanCache = new HashMap<>();
    /**
     * MINECRAFT-435: in-progress, resumable {@link PortalChunkScanner} state for a chunk whose
     * scan has not yet exhausted every section -- unlike {@link #portalScanCache}, this persists
     * ACROSS ticks (never cleared per-tick) until that chunk's scan finally completes, since the
     * whole point is to spread a dense chunk's section/block scan over several calls instead of
     * paying for it synchronously in one. Cleared on chunk unload/replacement and when a producer
     * schedule drops a stale candidate (see {@link #clearScanCursors}).
     */
    private final Map<ChunkKey, PortalChunkScanner.Progress> portalScanProgress = new HashMap<>();
    private final NetherLavaRain.Budget<ResourceKey<Level>> lavaRainBudget = new NetherLavaRain.Budget<>();
    /** MINECRAFT-435: same resumable-across-ticks shape as {@link #portalScanProgress}, for fire/smoke. */

    /**
     * MINECRAFT-435: a finite, persisted-per-chunk queue of Nether portal positions still owed an
     * Obsidian Powder emission from the most recently completed scan -- populated once a scan
     * exhausts and drained to empty (at most {@code portalTransferSink.maxSourcesPerCall} per
     * call) before a new scan may begin for that chunk's emission leg. An {@link Iterator} over
     * the scan's own result set, rather than a copy into a queue, so handing off an arbitrarily
     * large completed scan's positions costs nothing extra beyond the scan itself.
     */
    private final Map<ChunkKey, Iterator<BlockPos>> obsidianPortalEmissionQueue = new HashMap<>();
    /**
     * MINECRAFT-435: per-material, per-chunk sub-hook completion tracking for {@link
     * #processMaterialProducerChunks} -- a hook that already reported done for the chunk's
     * current (possibly multi-call) visit is skipped on every later call of that same visit,
     * instead of being rerun. Without this, an O(1) hook with its own random sample or chance
     * roll (e.g. the passive Obsidian/Netherrack samples, the End ambient-emission gate) would
     * get an extra, uncounted roll against the shared RNG stream on every call a DIFFERENT hook
     * for the same material needed to resume bounded work -- changing cadence, emission
     * opportunities, and the RNG sequence everything after it in the tick observes.
     */
    private final Map<AtmosphereMaterial, Map<ChunkKey, boolean[]>> materialHookProgress =
        createMaterialHookProgress();

    private static Map<AtmosphereMaterial, Map<ChunkKey, boolean[]>> createMaterialHookProgress() {
        var progress = new java.util.LinkedHashMap<AtmosphereMaterial, Map<ChunkKey, boolean[]>>();
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            progress.put(material, new HashMap<>());
        }
        return progress;
    }

    final NaturalSpawns naturalSpawns = new NaturalSpawns(this);
    final AtmosphereRuleRunner packRules = new AtmosphereRuleRunner(this);

    void installPack(AtmospherePack.Snapshot snapshot) {
        flushMaterialDirtyChunks(null, Integer.MAX_VALUE);
        var active = new LinkedHashSet<>(AtmosphereMaterial.BUILT_INS);
        for (String id : snapshot.materials().keySet()) {
            if (!id.equals("dynamicatmosphere:smoke") && !id.equals("dynamicatmosphere:vapor"))
                active.add(AtmosphereMaterial.fromId(id));
        }
        var added = new LinkedHashSet<>(active);
        added.removeAll(materialGrids.keySet());
        AtmosphereMaterial.activate(List.copyOf(active));
        AtmospherePack.current = snapshot;
        VaporRain.configure(snapshot);
        for (Map<AtmosphereMaterial, ?> map : List.<Map<AtmosphereMaterial, ?>>of(materialGrids,
            materialSyncPlanners, materialSyncQueues, pendingMaterialFullSnapshot, materialChunkCellCaches,
            materialProducerHooks, materialProducerSchedules, nextMaterialProducerTicks, materialHookProgress))
            map.keySet().retainAll(active);
        for (var m : added) {
            var newGrid = AtmosphereGrid.<ResourceKey<Level>>staggered(m::nextSimulationTick, m.key());
            newGrid.observeDirtyChunks(this::markDirtyChunkUnsaved);
            materialGrids.put(m,newGrid);
            materialSyncPlanners.put(m,new SmokeSyncPlanner<>(MaterialGridPayload.MAX_CELLS_PER_PAYLOAD,m::chunkCoordinate));
            materialSyncQueues.put(m,new PacedSyncQueue<>(ForgeAtmospherePrototype::operationWeight,
                SmokeSyncPlanner.Update::reset,ForgeAtmospherePrototype::splitSmokeUpdate));
            pendingMaterialFullSnapshot.put(m,new HashSet<>());
            materialChunkCellCaches.put(m,new HashMap<>());
            materialProducerHooks.put(m,new ArrayList<>());
            materialProducerSchedules.put(m,new AtmosphereProducerSchedule<>());
            nextMaterialProducerTicks.put(m,m.nextProducerTick(serverTicks));
            materialHookProgress.put(m,new HashMap<>());
        }
        naturalSpawns.clear();
        packRules.configure(snapshot,serverTicks);
        recurringPasses.clear();
        nextRecurringPass = 0;
        var passes = new LinkedHashMap<Integer,RecurringSourcePass>();
        var mods = net.neoforged.fml.ModList.get();
        for (var rule : snapshot.recurring()) {
            if (rule.kinetics() != null && (mods == null || !mods.isLoaded("create"))) continue;
            var pass = passes.computeIfAbsent(rule.interval(), RecurringSourcePass::new);
            (rule.kinetics() == null ? pass.burning : pass.kinetic).add(rule);
        }
        recurringPasses.addAll(passes.values());
        grid.cohesionUnits(snapshot.cohesion("dynamicatmosphere:vapor"));
        smokeGrid.cohesionUnits(snapshot.cohesion("dynamicatmosphere:smoke"));
        materialGrids.forEach((material, target) -> target.cohesionUnits(snapshot.cohesion(material.key())));
        for (var entry : chunks.entrySet()) {
            var state=entry.getValue();
            state.materialReadable.retainAll(active);
            state.materialCells.keySet().retainAll(active);
            state.materialAmountRevisions.keySet().retainAll(active);
            for (var m : added) {
                var cells = new LinkedHashMap<AtmosphereGrid.CellKey<ResourceKey<Level>>, MaterialChunkData.Cell>();
                state.materialCells.put(m,cells);
                try {
                    reimportMaterialCells(materialGrids.get(m),entry.getKey().dimension(),state.chunk,m,null,cells,serverTicks);
                    state.materialReadable.add(m);
                } catch (IllegalStateException ex) {
                    LOGGER.warn("Preserving unreadable {} in {}",m.key(),state.chunk.getPos(),ex);
                }
            }
            packRules.chunk(entry.getKey(),true);
        }
        observeMomentum(grid, AtmosphereGrid.CELL_SIZE);
        observeMomentum(smokeGrid, SmokeGridLayout.CELL_SIZE);
        materialGrids.forEach((material, target) -> observeMomentum(target, material.cellSize()));
        var formerlyThermalMaterial = new HashSet<>(thermalMaterialCounts.keySet());
        thermalMaterialCounts.clear();
        grid.observeMembership((key, addedCell) -> {
            thermalMembership(key,addedCell);
            packRules.cell("dynamicatmosphere:vapor", key, addedCell);
            if (addedCell) {
                vaporColumns.computeIfAbsent(key.dimension(), ignored -> new VaporColumnIndex())
                    .add(key.x(), key.y(), key.z());
            } else {
                var index = vaporColumns.get(key.dimension());
                if (index != null) {
                    index.remove(key.x(), key.y(), key.z());
                    if (index.isEmpty()) vaporColumns.remove(key.dimension());
                }
            }
        });
        smokeGrid.observeMembership((key,addedCell) -> {
            thermalMembership(key,addedCell); packRules.cell("dynamicatmosphere:smoke",key,addedCell);
        });
        materialGrids.forEach((m,g) -> g.observeMembership((key,addedCell) -> {
            thermalMembership(key,addedCell); packRules.cell(m.key(),key,addedCell);
        }));
        formerlyThermalMaterial.removeAll(thermalMaterialCounts.keySet());
        formerlyThermalMaterial.forEach(key -> thermal.materialChanged(key,false,serverTicks));
    }

    private void thermalMembership(AtmosphereGrid.CellKey<ResourceKey<Level>> key,boolean added) {
        int old=thermalMaterialCounts.getOrDefault(key,0);
        if(added) {
            thermalMaterialCounts.put(key,old+1);
            if(old==0)thermal.materialChanged(key,true,serverTicks);
        } else if(old==1) {
            thermalMaterialCounts.remove(key);
            thermal.materialChanged(key,false,serverTicks);
        } else if(old>1) thermalMaterialCounts.put(key,old-1);
    }

    private void observeMomentum(AtmosphereGrid<ResourceKey<Level>> target, int size) {
        target.observeFlow(new AtmosphereGrid.Flow<>() {
            private ChunkState state(AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
                return chunks.get(new ChunkKey(key.dimension(), (key.x() * size) >> 4, (key.z() * size) >> 4));
            }

            private int index(AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
                int center = size / 2;
                return AtmosphereMomentum.index(key.x() * size + center, key.y() * size + center, key.z() * size + center);
            }

            public Vec3 current(AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
                var owner = state(key);
                return owner == null ? Vec3.ZERO : AtmosphereMomentum.current(owner.chunk, index(key));
            }

            public void moved(AtmosphereGrid.CellKey<ResourceKey<Level>> from,
                              AtmosphereGrid.CellKey<ResourceKey<Level>> to, int amount) {
                var direction = new Vec3(to.x() - from.x(), to.y() - from.y(), to.z() - from.z()).normalize();
                var source = state(from);
                var destination = state(to);
                int a = index(from), b = index(to);
                if (source != null) AtmosphereMomentum.add(source.chunk, a, direction, amount);
                if (destination != null && (source != destination || a != b))
                    AtmosphereMomentum.add(destination.chunk, b, direction, amount);
            }
        });
    }

    void onMomentumEntityTick(net.neoforged.neoforge.event.tick.EntityTickEvent.Post event) {
        var entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel level) || entity.isRemoved()) return;
        if (entity instanceof ServerPlayer player) {
            MomentumTracers.sample(player, level);
            // Players move themselves on their own client; writing their velocity here and
            // forcing it back with hurtMarked overwrote input and flight every tick. Their
            // push is applied client-side from a sampled current instead (PlayerWind).
            playerWind.tick(player, level);
            return;
        }
        if (entity.isSpectator() || entity.isPassenger()) return;
        // Players never reach here: their push runs on their own client (PlayerWind) above.
        var current = currentAt(entity, level);
        // Ease velocity along the current, preserving perpendicular motion, with limits by entity kind.
        if (current.lengthSqr() >= 1.0e-8) EntityWindTargets.apply(entity, current, level.getGameTime());
    }

    /** The simulated current in this entity's cell; zero in still air or an unloaded chunk. */
    private static Vec3 currentAt(net.minecraft.world.entity.Entity entity, ServerLevel level) {
        var pos = entity.blockPosition();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? Vec3.ZERO
            : AtmosphereMomentum.current(chunk, AtmosphereMomentum.index(pos.getX(), pos.getY(), pos.getZ()));
    }

    void vaporRainCandidates(ServerLevel level, int x, int z, int minY, int height, java.util.BitSet target) {
        var index = vaporColumns.get(level.dimension());
        if (index != null) index.collect(x, z, minY, height, target);
    }

    boolean vaporRainAt(ServerLevel level, BlockPos center, List<VaporRain.Rule> rules) {
        var key = cellKey(level,center);
        var cell = grid.get(key);
        return cell != null && VaporRain.qualifies(level,center,cell.amount(),capacityAt(level,key),rules);
    }

    double fullness(ServerLevel level, BlockPos pos, String material) {
        if (!material.equals("dynamicatmosphere:vapor") && !material.equals("dynamicatmosphere:smoke")) {
            var state = materialState(level, AtmosphereMaterial.fromId(material),pos);
            return state.filter(s -> s.capacity()>0).map(s -> (double)s.amount()/s.capacity()).orElse(0.0);
        }
        var key = cellKey(level,pos);
        boolean smoke = material.equals("dynamicatmosphere:smoke");
        var cell = (smoke ? smokeGrid : grid).get(key);
        if (cell == null) return 0;
        int capacity = smoke ? smokeCapacityAt(level,key) : capacityAt(level,key);
        return capacity > 0 ? (double)cell.amount()/capacity : 0;
    }

    record PackCell(int amount, int capacity) { }

    /** Current amount and capacity of {@code material}'s cell at {@code pos}; capacity 0 when unavailable. */
    PackCell packCell(ServerLevel level, BlockPos pos, String material) {
        if (!material.equals("dynamicatmosphere:vapor") && !material.equals("dynamicatmosphere:smoke"))
            return materialState(level, AtmosphereMaterial.fromId(material), pos)
                .map(state -> new PackCell(state.amount(), state.capacity())).orElse(new PackCell(0, 0));
        var key = cellKey(level,pos);
        boolean smoke = material.equals("dynamicatmosphere:smoke");
        var cell = (smoke ? smokeGrid : grid).get(key);
        int capacity = smoke ? smokeCapacityAt(level,key) : capacityAt(level,key);
        return new PackCell(cell == null ? 0 : cell.amount(), Math.max(0, capacity));
    }

    boolean emitPack(ServerLevel level, BlockPos pos, String material, int amount) {
        return switch (material) {
            case "dynamicatmosphere:vapor" -> emitVapor(level,pos,amount);
            case "dynamicatmosphere:smoke" -> emitSmoke(level,pos,amount);
            default -> emitMaterial(level,AtmosphereMaterial.fromId(material),pos,amount);
        };
    }

    /** Adds what the cell can still store of {@code amount} and returns exactly that much; 0 when it takes none. */
    int returnPack(ServerLevel level, BlockPos pos, String material, int amount) {
        if (!level.hasChunkAt(pos)) return 0;
        int accepted = storable(packCell(level, pos, material).amount(), amount);
        return accepted > 0 && emitPack(level, pos, material, accepted) ? accepted : 0;
    }

    /** How much of {@code amount} a cell holding {@code currentAmount} can store. */
    static int storable(int currentAmount, int amount) {
        return Math.max(0, Math.min(amount, AtmosphereGrid.MAX_STORED_AMOUNT - currentAmount));
    }

    boolean evaporate(ServerLevel level, BlockPos pos, BlockPos destination, AtmospherePack.Rule rule, long dayTime) {
        var exchange = rule.exchange();
        boolean waterToVapor = rule.material().equals("dynamicatmosphere:vapor") && rule.target().toString().equals("minecraft:water");
        if (waterToVapor) evaporationSamples++;
        if (!level.hasChunksAt(pos.offset(-1,-1,-1),pos.offset(1,1,1))
            || !LoadedWriteNeighborhood.ready(level,pos)) return false;
        if (!exchange.acceptsTemperature(LocalTemperature.at(level, pos, exchange.dailyVariation(), dayTime))) {
            if (waterToVapor) evaporationTemperatureSkips++;
            return false;
        }
        var liquid = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(rule.target());
        var source = level.getBlockState(pos);
        if (!source.is(liquid)) return false;
        int units = exchange.unitsToRemove(source);
        int credit = exchange.drainsWholeBlock() ? units : rule.amount();
        var next = FluidExchange.change(source,liquid,-units);
        if (next == null) return false;
        var key = switch (rule.material()) {
            case "dynamicatmosphere:vapor" -> cellKey(level,destination);
            case "dynamicatmosphere:smoke" -> smokeCellKey(level,destination);
            default -> materialCellKey(level,AtmosphereMaterial.fromId(rule.material()),destination);
        };
        var target = packGrid(rule.material());
        var cell = target.get(key);
        int amount = cell == null ? 0 : cell.amount();
        int capacity = packCapacity(level,key,rule.material(),target);
        if (rule.cloudLayer() != null && (long)amount + credit > capacity) return false;
        if (capacity <= 0 || !hasExactHeadroom(amount,credit)) return false;
        double fullness = (double)amount/capacity;
        if (fullness < rule.threshold() || fullness > exchange.maxFullness()) return false;
        // Reserve the exact credit before notifying block listeners. Undo only our credit on failure.
        if (!emitPack(level,destination,rule.material(),credit)) return false;
        if (FluidExchange.write(level,pos,next)) {
            if (waterToVapor) evaporationTransfers++;
            return true;
        }
        var current = target.get(key);
        if (current != null) target.set(key,Math.max(0,current.amount()-credit),serverTicks,capacity);
        return false;
    }

    /**
     * One layer of the block at {@code pos} for exactly {@code amount} units: both happen, or neither. Not at the
     * edge of loaded land, where telling the neighbours of the change would load the next chunk.
     */
    boolean emitLayer(ServerLevel level, BlockPos pos, BlockState state, BlockPos destination, String material, int amount) {
        if (!level.hasChunksAt(pos.offset(-1,-1,-1),pos.offset(1,1,1))
            || !LoadedWriteNeighborhood.ready(level,pos)) return false;
        if (!hasExactHeadroom(packCell(level,destination,material).amount(),amount) || !LayerExchange.canTake(level,pos,state)) return false;
        // The gas first, as in evaporate: neighbours that react to the layer already find it paid out.
        if (!emitPack(level,destination,material,amount)) return false;
        if (LayerExchange.take(level,pos,state)) return true;
        takeBack(level,destination,material,amount);
        return false;
    }

    private void takeBack(ServerLevel level, BlockPos pos, String material, int amount) {
        var key = switch (material) {
            case "dynamicatmosphere:vapor" -> cellKey(level,pos);
            case "dynamicatmosphere:smoke" -> smokeCellKey(level,pos);
            default -> materialCellKey(level,AtmosphereMaterial.fromId(material),pos);
        };
        var target = packGrid(material);
        var current = target.get(key);
        if (current != null) target.set(key,Math.max(0,current.amount()-amount),serverTicks,packCapacity(level,key,material,target));
    }

    private AtmosphereGrid<ResourceKey<Level>> packGrid(String id) {
        return switch (id) {
            case "dynamicatmosphere:vapor" -> grid;
            case "dynamicatmosphere:smoke" -> smokeGrid;
            default -> materialGrids.get(AtmosphereMaterial.fromId(id));
        };
    }

    private int packCapacity(ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key,
                             String id, AtmosphereGrid<ResourceKey<Level>> target) {
        return target == grid ? capacityAt(level,key) : target == smokeGrid ? smokeCapacityAt(level,key)
            : materialCapacityAt(level,AtmosphereMaterial.fromId(id),key);
    }

    void applyCellRule(ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key,AtmospherePack.Rule rule) {
        var target = packGrid(rule.material());
        var cell = target.get(key);
        if (cell == null || level.getChunkSource().getChunkNow(Math.floorDiv(key.x(),4),Math.floorDiv(key.z(),4))==null) return;
        int capacity = packCapacity(level,key,rule.material(),target);
        int cost = Math.max(rule.cost(),(int)Math.round(rule.capacityCost()*capacity));
        if (capacity<=0 || (double)cell.amount()/capacity < rule.threshold() || cell.amount()<cost) return;
        if (rule.exchange()!=null && (double)cell.amount()/capacity > rule.exchange().maxFullness()) return;
        var origin = new BlockPos(key.x()*4,key.y()*4,key.z()*4);
        double chance = rule.chance();
        var exchange = rule.exchange();
        if (exchange != null && exchange.condensation() != null) {
            chance *= exchange.formationChance(level,origin.offset(2,2,2),(double)cell.amount()/capacity);
        }
        if (chance < 1 && level.random.nextDouble() >= chance) return;
        if (cost>0) target.set(key,cell.amount()-cost,serverTicks,capacity);
        boolean waterExchange = rule.exchange()!=null && target==grid && rule.target().toString().equals("minecraft:water");
        if (waterExchange) condensationChecks++;
        if (AtmosphereRuleRunner.perform(level,origin,rule,cost)) {
            if (waterExchange) {
                waterBlocksCreated++;
                materialCondensed += cost;
            }
        } else if (cost>0) {
            target.emit(key,cost,serverTicks,capacity);
        }
    }

    ForgeAtmospherePrototype() {
        grid.observeDirtyChunks(this::markDirtyChunkUnsaved);
        smokeGrid.observeDirtyChunks(this::markDirtyChunkUnsaved);
        materialGrids.values().forEach(candidate -> candidate.observeDirtyChunks(this::markDirtyChunkUnsaved));
        registerMaterialProducer(AtmosphereMaterial.OBSIDIAN_POWDER, this::sampleObsidianPowderPassive);
        registerMaterialProducer(AtmosphereMaterial.OBSIDIAN_POWDER, this::sampleObsidianPowderPortalEmission);
        registerMaterialProducer(AtmosphereMaterial.OBSIDIAN_POWDER, (level, chunk) -> {
            sampleEndEnderGasChunk(level, chunk);
            return true;
        });
        registerMaterialProducer(AtmosphereMaterial.VOID_GAS, (level, chunk) -> {
            voidGasGameplay.onLoadedChunkProducerCheck(level, chunk);
            int x = chunk.getPos().getMinBlockX() + level.random.nextInt(16);
            int z = chunk.getPos().getMinBlockZ() + level.random.nextInt(16);
            int y = level.getMinBuildHeight() + level.random.nextInt(level.getHeight());
            BlockPos pos = new BlockPos(x, y, z);
            voidGasGameplay.onPassiveBlockSample(level, pos, chunk.getBlockState(pos));
            return true;
        });
        registerMaterialProducer(AtmosphereMaterial.SLIME, (level, chunk) -> {
            slimeGameplay.onLoadedChunkProducerCheck(level, chunk);
            return true;
        });

        registerMaterialProducer(AtmosphereMaterial.NETHER_GAS, this::sampleNetherGasPortalTransfer);
        registerMaterialProducer(AtmosphereMaterial.NETHER_FOG, (level, chunk) -> {
            sampleNetherFogChunk(level, chunk);
            return true;
        });
    }

    private static Map<AtmosphereMaterial, AtmosphereGrid<ResourceKey<Level>>> createMaterialGrids() {
        var grids = new java.util.LinkedHashMap<AtmosphereMaterial, AtmosphereGrid<ResourceKey<Level>>>();
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            grids.put(material, AtmosphereGrid.staggered(material::nextSimulationTick, material.key()));
        }
        return grids;
    }

    private static Map<AtmosphereMaterial, SmokeSyncPlanner<UUID, ResourceKey<Level>>> createMaterialSyncPlanners() {
        var planners = new java.util.LinkedHashMap<AtmosphereMaterial,
            SmokeSyncPlanner<UUID, ResourceKey<Level>>>();
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            planners.put(material, new SmokeSyncPlanner<>(
                MaterialGridPayload.MAX_CELLS_PER_PAYLOAD, material::chunkCoordinate));
        }
        return planners;
    }

    private static Map<AtmosphereMaterial, PacedSyncQueue<UUID, SmokeSyncPlanner.Update<ResourceKey<Level>>>>
    createMaterialSyncQueues() {
        var queues = new java.util.LinkedHashMap<AtmosphereMaterial,
            PacedSyncQueue<UUID, SmokeSyncPlanner.Update<ResourceKey<Level>>>>();
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            queues.put(material, new PacedSyncQueue<>(
                ForgeAtmospherePrototype::operationWeight, SmokeSyncPlanner.Update::reset,
                ForgeAtmospherePrototype::splitSmokeUpdate));
        }
        return queues;
    }

    private static Map<AtmosphereMaterial, Set<UUID>> createMaterialPendingFullSnapshots() {
        var sets = new java.util.LinkedHashMap<AtmosphereMaterial, Set<UUID>>();
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            sets.put(material, new HashSet<>());
        }
        return sets;
    }

    private static Map<AtmosphereMaterial, Map<ChunkKey, CachedChunkCells<SmokeSyncPlanner.Cell>>>
    createMaterialChunkCellCaches() {
        var caches = new java.util.LinkedHashMap<AtmosphereMaterial,
            Map<ChunkKey, CachedChunkCells<SmokeSyncPlanner.Cell>>>();
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            caches.put(material, new HashMap<>());
        }
        return caches;
    }

    /**
     * MINECRAFT-436: one chunk's built cell list, stamped with the (incarnation, amountRevision,
     * terrainGeneration) triple it was built under. See {@code ChunkState.incarnation}'s and
     * {@code ChunkState.amountRevision}'s docs for how a cache hit is decided.
     */
    record CachedChunkCells<C>(long incarnation, long amountRevision, long terrainGeneration, List<C> cells) { }

    /** Operation-count weight of one planned batch: chunks plus cells, the unit the budget counts in. */
    private static int operationWeight(AtmosphereSyncPlanner.Update<?> update) {
        return update.authoritativeChunks().size() + update.cells().size();
    }

    private static int operationWeight(SmokeSyncPlanner.Update<?> update) {
        return update.authoritativeChunks().size() + update.cells().size();
    }

    /** Take the prefix that fits this tick and keep the remaining operations together for the next tick. */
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

    static <D> List<SmokeSyncPlanner.Update<D>> splitSmokeUpdate(
        SmokeSyncPlanner.Update<D> update, int maxWeight
    ) {
        var chunks = update.authoritativeChunks();
        var cells = update.cells();
        if (chunks.size() + cells.size() <= maxWeight) return List.of(update);
        int chunkEnd = Math.min(maxWeight, chunks.size());
        int cellEnd = maxWeight - chunkEnd;
        return List.of(
            new SmokeSyncPlanner.Update<>(update.dimension(), update.reset(), false,
                chunks.subList(0, chunkEnd), cells.subList(0, cellEnd)),
            new SmokeSyncPlanner.Update<>(update.dimension(), false, update.snapshotEnd(),
                chunks.subList(chunkEnd, chunks.size()), cells.subList(cellEnd, cells.size())));
    }

    private static Map<AtmosphereMaterial, AtmosphereProducerSchedule<ChunkKey>> createMaterialProducerSchedules() {
        var schedules = new java.util.LinkedHashMap<AtmosphereMaterial, AtmosphereProducerSchedule<ChunkKey>>();
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            schedules.put(material, new AtmosphereProducerSchedule<>());
        }
        return schedules;
    }

    private static Map<AtmosphereMaterial, List<AtmosphereMaterialProducer>> createMaterialProducerHooks() {
        var hooks = new java.util.LinkedHashMap<AtmosphereMaterial, List<AtmosphereMaterialProducer>>();
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            hooks.put(material, new ArrayList<>());
        }
        return hooks;
    }

    private static Map<AtmosphereMaterial, Long> createMaterialProducerTicks() {
        var ticks = new java.util.LinkedHashMap<AtmosphereMaterial, Long>();
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            ticks.put(material, material.nextProducerTick(0));
        }
        return ticks;
    }

    void onServerTick(ServerTickEvent.Post event) {
        tick(event.getServer(), event.getServer().tickRateManager().runsNormally());
    }

    /**
     * MINECRAFT-384: narrow, package-visible, test-only accessor for the freeze-gate regression
     * tests -- there is no other way to observe that {@link #tick} advances {@code serverTicks}
     * by exactly one per accepted call and by zero per frozen call, since {@code serverTicks} is
     * otherwise only read internally. Production code never calls this.
     */
    long serverTicksForTesting() {
        return serverTicks;
    }

    /**
     * MINECRAFT-384: the production dispatch body, split out from {@link #onServerTick} so a
     * test can drive it directly with an explicit {@code runsNormally} flag instead of needing a
     * live {@link ServerTickEvent.Post}. {@code ServerTickEvent.Post} fires unconditionally from
     * {@code MinecraftServer.tickServer} every real server tick, including while
     * {@code tickRateManager().runsNormally()} is false (platform {@code /tick freeze}, which
     * still runs the server loop for control/network work) -- so without this gate, atmosphere
     * transport/decay/reaction previously kept advancing purely because wall-clock ticks kept
     * arriving, even though the simulated world was frozen. {@code runsNormally()} is also true
     * during a sprint or a single stepped tick while frozen, so those still advance correctly;
     * only genuinely frozen-and-not-stepping ticks are skipped, and skipping them skips the
     * {@code serverTicks} counter increment too, so resuming continues from the last real tick
     * with no wall-time-driven catch-up burst.
     */
    void tick(MinecraftServer server, boolean runsNormally) {
        if (!runsNormally) return;
        serverTicks++;
        portalScanCache.clear();
        importsRemaining = tuning().runtime().maxChunkImportsPerTick();
        importPendingChunks(server);
        drainWaterTransitions(server);
        for (ServerLevel level : server.getAllLevels()) {
            ForgeSmokeGameplay.drain(level, (pos, amount) -> emitSmoke(level, pos, amount),
                (pos, amount) -> emitVapor(level, pos, amount));
        }
        if (serverTicks % tuning().vapor().producerIntervalTicks() == 0) {
            beginProducerCycle();
        }
        beginRecurringCycles();
        beginMaterialProducerCyclesIfDue();
        processProducerChunks(server);
        processSmokeProducerChunks(server);
        processMaterialProducerChunks(server);
        pressureAttempts = 0;
        blockedOverflow = 0;
        sourcesProcessed = 0;
        workRemaining = false;
        searchLimited = false;
        naturalSpawns.tick(server);
        packRules.tick(server,serverTicks);
        packRules.seedGeneratedChunks(server);
        processFans(server);
        thermal.advance(serverTicks, THERMAL_CELLS_PER_TICK, thermalEnvironment(server));
        advanceScheduledSimulations(server);
        flushDirtyChunks(null, DIRTY_KEYS_PER_GRID_PER_TICK);
        flushSmokeDirtyChunks(null, DIRTY_KEYS_PER_GRID_PER_TICK);
        flushMaterialDirtyChunks(null, MATERIAL_DIRTY_KEYS_PER_TICK);
        flushDirtyThermalChunks(null, THERMAL_DIRTY_CHUNKS_PER_TICK, THERMAL_DIRTY_MIN_AGE_TICKS);
        int syncIntervalTicks = tuning().runtime().syncIntervalTicks();
        if (serverTicks % syncIntervalTicks == 0) {
            syncAllPlayers(server, serverTicks, syncIntervalTicks, tuning().runtime().fullSnapshotIntervalTicks());
            // Sync may import more chunks. Their changes remain queued for the next budgeted tick.
        }
        if (optionalMetrics.shouldSample(serverTicks)) {
            optionalMetrics.record(sourcesProcessed, workRemaining, pendingLoads.size(), materialMoved);
        }
    }

    void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
            // Load may precede FULL promotion; defer all world queries to the tick.
            boolean newlyGenerated = event.isNewChunk();
            Runnable enqueue = () -> {
                ChunkKey key = chunkKey(level, chunk);
                pendingLoads.put(key, chunk);
                packRules.trackGeneration(key, chunk, newlyGenerated);
            };
            if (level.getServer().isSameThread()) {
                enqueue.run();
            } else {
                level.getServer().execute(enqueue);
            }
        }
    }

    /** A queued update must make an otherwise clean chunk eligible for autosave. */
    private void markDirtyChunkUnsaved(AtmosphereGrid.CellKey<ResourceKey<Level>> cell) {
        var key = new ChunkKey(cell.dimension(), AtmosphereGridLayout.chunkCoordinate(cell.x()),
            AtmosphereGridLayout.chunkCoordinate(cell.z()));
        var state = chunks.get(key);
        if (state != null && state.chunk.getLevel() instanceof ServerLevel level
            && level.getServer().isSameThread()
            && level.getChunkSource().getChunkNow(key.x(), key.z()) == state.chunk) {
            state.chunk.setUnsaved(true);
        }
    }

    /**
     * NeoForge fires Save after the chunk NBT and attachments are encoded, but before writing it.
     * Flush this exact imported chunk only; replace just our three own attachment entries using
     * their normal serializers. Never read server-owned grids from an asynchronous save path.
     */
    void onChunkSave(ChunkDataEvent.Save event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()
            || !(event.getChunk() instanceof LevelChunk chunk)) return;
        ChunkKey key = chunkKey(level, chunk);
        ChunkState state = chunks.get(key);
        if (state == null || state.chunk != chunk) return;
        var dimension = key.dimension();
        boolean vapor = grid.hasDirtyChunk(dimension, key.x(), key.z());
        boolean smoke = smokeGrid.hasDirtyChunk(dimension, key.x(), key.z());
        boolean materials = materialGrids.values().stream()
            .anyMatch(candidate -> candidate.hasDirtyChunk(dimension, key.x(), key.z()));
        boolean heat=state.thermalReadable&&thermal.dirtyChunk(dimension,key.x(),key.z());
        if (!(vapor || smoke || materials || heat)) return;
        flushChunkBeforeEviction(key);
        if (vapor) AtmosphereSaveBarrier.replace(event.getData(), AtmosphereSaveBarrier.Kind.VAPOR,
            ForgeAtmosphereStorage.saveSnapshot(chunk));
        if (smoke) AtmosphereSaveBarrier.replace(event.getData(), AtmosphereSaveBarrier.Kind.SMOKE,
            ForgeSmokeStorage.saveSnapshot(chunk));
        if (materials) AtmosphereSaveBarrier.replace(event.getData(), AtmosphereSaveBarrier.Kind.MATERIALS,
            ForgeMaterialStorage.saveSnapshot(chunk));
        if(heat)AtmosphereSaveBarrier.replace(event.getData(),AtmosphereSaveBarrier.Kind.THERMAL,ForgeThermalStorage.saveSnapshot(chunk));
    }

    void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
            Runnable unload = () -> {
                ForgeTerrainFacts.clear(chunk);
                ChunkKey key = chunkKey(level, chunk);
                pendingLoads.remove(key, chunk);
                packRules.untrackGeneration(key, chunk);
                // MINECRAFT-435: an in-progress resumable section scan for this position must
                // never resume against whatever chunk instance loads here next.
                clearScanCursors(key);
                ChunkState state = chunks.get(key);
                if (state != null && state.chunk == chunk) {
                    flushChunkBeforeEviction(key);
                    chunks.remove(key);
                    packRules.chunk(key,false);
                    state.cells.keySet().forEach(grid::remove);
                    state.smokeCells.keySet().forEach(smokeGrid::remove);
                    for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
                        state.materialCells.get(material).keySet().forEach(materialGrids.get(material)::remove);
                    }
                    discardEvictedDirtyKeys(key);
                    dropSharedChunkCellCache(key);
                }
            };
            if (level.getServer().isSameThread()) {
                unload.run();
            } else {
                level.getServer().execute(unload);
            }
        }
    }

    void onRegisterCommands(RegisterCommandsEvent event) {
        registerCommands(event.getDispatcher());
    }

    void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncPlanner.disconnect(player.getUUID());
            syncQueue.release(player.getUUID());
            pendingFullSnapshot.remove(player.getUUID());
            smokeSyncPlanner.disconnect(player.getUUID());
            smokeSyncQueue.release(player.getUUID());
            pendingSmokeFullSnapshot.remove(player.getUUID());
            materialSyncPlanners.values().forEach(planner -> planner.disconnect(player.getUUID()));
            materialSyncQueues.values().forEach(queue -> queue.release(player.getUUID()));
            pendingMaterialFullSnapshot.values().forEach(pending -> pending.remove(player.getUUID()));
        }
    }

    void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncPlanner.reset(player.getUUID());
            smokeSyncPlanner.reset(player.getUUID());
            materialSyncPlanners.values().forEach(planner -> planner.reset(player.getUUID()));
        }
    }

    // Graceful stop is a durability barrier before the server saves and closes levels.
    void onServerStopping(ServerStoppingEvent event) {
        flushDirtyChunks(null, Integer.MAX_VALUE);
        flushSmokeDirtyChunks(null, Integer.MAX_VALUE);
        flushMaterialDirtyChunks(null, Integer.MAX_VALUE);
        flushDirtyThermalChunks(null,Integer.MAX_VALUE,0);
    }

    void onServerStopped(ServerStoppedEvent event) {
        optionalMetrics.reset();
        serverTicks = 0;
        simulationCursor = materialDirtyCursor = 0;
        producerCycles = 0;
        producerChecks = 0;
        producerSamples = 0;
        producerLastCycleChunks = 0;
        gridEmissions = 0;
        rainEmissions = 0;
        darkGroundEmissions = 0;
        materialMoved = 0;
        fanCellsChecked = fanRequests = fanBlocked = fanTransfers = fanMaterialMoved = 0;
        evaporationSamples = evaporationTemperatureSkips = evaporationTransfers = 0;
        condensationChecks = 0;
        waterBlocksCreated = 0;
        materialCondensed = 0;
        FallingCondensation.resetCounters();
        waterRemovalEmissions = 0;
        blockedOverflow = 0;
        sourcesProcessed = 0;
        workRemaining = false;
        searchLimited = false;
        pressureBreaks = 0;
        pressureSearchLimits = 0;
        pressureAttempts = 0;
        payloadsSent = 0;
        smokeEmissions = 0;
        smokeProducerChecks = 0;
        smokeProducerCycles = 0;
        smokePayloadsSent = 0;
        materialPayloadsSent = 0;
        worldId = null;
        thermal.clear();
        thermalMaterialCounts.clear();
        thermalEnvironment = null;
        grid.clear();
        grid.clearDirtyKeys();
        smokeGrid.clear();
        smokeGrid.clearDirtyKeys();
        materialGrids.values().forEach(materialGrid -> {
            materialGrid.clear();
            materialGrid.clearDirtyKeys();
        });
        chunks.clear();
        packRules.configure(new AtmospherePack.Snapshot(Map.of(),List.of(),Map.of()),0);
        naturalSpawns.clear();
        pendingLoads.clear();
        packRules.clearGeneration(false);
        portalScanCache.clear();
        portalScanProgress.clear();
        lavaRainBudget.clear();

        obsidianPortalEmissionQueue.clear();
        materialHookProgress.values().forEach(Map::clear);
        portalTransferSink.clearAllPendingWork();
        producerSchedule.clear();
        fanSchedule.clear();
        recurringPasses.clear();
        materialProducerSchedules.values().forEach(AtmosphereProducerSchedule::clear);
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            nextMaterialProducerTicks.put(material, material.nextProducerTick(0));
        }
        AtmosphereWaterTransitions.clear();
        syncPlanner.clear();
        syncQueue.clear();
        pendingFullSnapshot.clear();
        chunkCellCache.clear();
        smokeSyncPlanner.clear();
        smokeSyncQueue.clear();
        pendingSmokeFullSnapshot.clear();
        smokeChunkCellCache.clear();
        materialSyncPlanners.values().forEach(SmokeSyncPlanner::clear);
        materialSyncQueues.values().forEach(PacedSyncQueue::clear);
        pendingMaterialFullSnapshot.values().forEach(Set::clear);
        materialChunkCellCaches.values().forEach(Map::clear);
    }

    // Package-visible so the disposable command-tree fixture tests cover the
    // actual Brigadier wiring, rather than a parallel helper representation.
    void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("dynamicatmosphere")
            .requires(source -> source.hasPermission(AtmosphericDumpSafety.REQUIRED_PERMISSION_LEVEL))
            .then(Commands.literal("status").executes(context -> status(context.getSource())))
            .then(Commands.literal("delete-material-data")
                .executes(context -> explainDeleteMaterialData(context.getSource()))
                .then(Commands.literal(AtmosphericDumpSafety.CONFIRM_LITERAL)
                    .executes(context -> deleteLoadedMaterialData(context.getSource()))))
            .then(Commands.literal("smoke")
                .then(Commands.literal("status").executes(context -> smokeStatus(context.getSource())))));
    }

    /**
     * This deliberately requires a second, literal confirmation.  The command is
     * temporary operational tooling, so its first invocation must never mutate a
     * world merely because a console operator pasted the command root.
     */
    private int explainDeleteMaterialData(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal(AtmosphericDumpSafety.confirmationMessage()), false);
        return 0;
    }

    /**
     * Safely removes data the mod has already imported from loaded chunks.  NeoForge
     * exposes attachments through a ChunkAccess only; it has no public region scan
     * API for unloaded chunks.  Do not substitute raw region-file mutation here: it
     * would risk overwriting unrelated or unreadable payloads.
     */
    private int deleteLoadedMaterialData(CommandSourceStack source) {
        var dimensionedTargets = new ArrayList<Map.Entry<ResourceKey<Level>, AtmosphericDumpSafety.LoadedChunkTarget>>();
        for (var entry : chunks.entrySet()) {
            ChunkKey key = entry.getKey();
            ChunkState state = entry.getValue();
            ServerLevel level = source.getServer().getLevel(key.dimension());
            if (level == null || level.getChunkSource().getChunkNow(key.x(), key.z()) != state.chunk) {
                continue;
            }
            flushChunkBeforeEviction(key);
            dimensionedTargets.add(Map.entry(key.dimension(), toLoadedChunkTarget(state)));
        }
        Map<ResourceKey<Level>, DumpReport> report =
            AtmosphericDumpSafety.cleanLoadedChunksByDimension(dimensionedTargets);

        AtmosphericDumpSafety.clearRuntimeState(
            pendingLoads::clear,
            () -> packRules.clearGeneration(true),
            producerSchedule::clear,
            fanSchedule::clear,
            () -> recurringPasses.forEach(RecurringSourcePass::clear),
            () -> materialProducerSchedules.values().forEach(AtmosphereProducerSchedule::clear),
            syncPlanner::clear,
            syncQueue::clear,
            pendingFullSnapshot::clear,
            chunkCellCache::clear,
            smokeSyncPlanner::clear,
            smokeSyncQueue::clear,
            pendingSmokeFullSnapshot::clear,
            smokeChunkCellCache::clear,
            () -> materialSyncPlanners.values().forEach(SmokeSyncPlanner::clear),
            () -> materialSyncQueues.values().forEach(PacedSyncQueue::clear),
            () -> pendingMaterialFullSnapshot.values().forEach(Set::clear),
            () -> materialChunkCellCaches.values().forEach(Map::clear));

        source.sendSuccess(() -> Component.literal(
            "Deleted loaded Dynamic Atmosphere data only: " + formatDumpReport(report)
                + ". Unloaded persisted chunk attachments were NOT scanned or deleted: "
                + "NeoForge's supported attachment API requires an already-loaded ChunkAccess; "
                + "no raw region files were modified."), true);
        return 1;
    }

    private AtmosphericDumpSafety.LoadedChunkTarget toLoadedChunkTarget(ChunkState state) {
        return new AtmosphericDumpSafety.LoadedChunkTarget() {
            public boolean vaporReadable() { return state.readable; }
            public int deleteVapor() {
                int cells = state.cells.size();
                ForgeAtmosphereStorage.write(state.chunk, List.of());
                state.cells.keySet().forEach(grid::remove);
                state.cells.clear();
                return cells;
            }
            public boolean smokeReadable() { return state.smokeReadable; }
            public int deleteSmoke() {
                int cells = state.smokeCells.size();
                ForgeSmokeStorage.write(state.chunk, List.of());
                state.smokeCells.keySet().forEach(smokeGrid::remove);
                state.smokeCells.clear();
                return cells;
            }
            public boolean materialReadable(AtmosphereMaterial material) { return state.materialReadable.contains(material); }
            public int deleteMaterial(AtmosphereMaterial material) {
                var cells = state.materialCells.get(material);
                int count = cells.size();
                ForgeMaterialStorage.write(state.chunk, material, List.of());
                cells.keySet().forEach(materialGrids.get(material)::remove);
                cells.clear();
                return count;
            }
            public void clearCapacities() {
                ForgeTerrainFacts.clear(state.chunk);
            }
        };
    }

    static String formatDumpReport(Map<ResourceKey<Level>, DumpReport> report) {
        if (report.isEmpty()) return "no loaded Dynamic Atmosphere chunks";
        return report.entrySet().stream()
            .sorted(Map.Entry.comparingByKey(Comparator.comparing(key -> key.location().toString())))
            .map(entry -> entry.getKey().location() + " {vapor=" + entry.getValue().vapor
                + ", smoke=" + entry.getValue().smoke
                + ", materials=" + entry.getValue().materials
                + ", unreadableSkipped=" + entry.getValue().unreadable + "}")
            .reduce((left, right) -> left + "; " + right).orElseThrow();
    }

    private int status(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal(
            "Dynamic Atmosphere grid: active; cellSize=" + AtmosphereGrid.CELL_SIZE
                + ", cells=" + grid.size()
                + ", loadedChunks=" + chunks.size()
                + ", pendingImports=" + pendingLoads.size()
                + ", simulationInterval=" + AtmosphereGridLayout.simulationIntervalTicks()
                + ", producerInterval=" + tuning().runtime().producerIntervalTicks()
                + ", producerChance=" + tuning().vapor().producerChance()
                + ", producerCycles=" + producerCycles
                + ", producerChecks=" + producerChecks
                + ", producerSamples=" + producerSamples
                + ", producerBacklog=" + producerSchedule.pending()
                + ", producerLastCycleChunks=" + producerLastCycleChunks
                + ", syncInterval=" + tuning().runtime().syncIntervalTicks()
                + ", fullSnapshotInterval=" + tuning().runtime().fullSnapshotIntervalTicks()
                + ", emissions=" + gridEmissions
                + ", rainEmissions=" + rainEmissions
                + ", darkGroundEmissions=" + darkGroundEmissions
                + ", materialMoved=" + materialMoved
                + ", fanCellsChecked=" + fanCellsChecked + ", fanRequests=" + fanRequests
                + ", fanBlocked=" + fanBlocked + ", fanTransfers=" + fanTransfers
                + ", fanMaterialMoved=" + fanMaterialMoved
                + ", fanInterval=" + tuning().integrations().createFanIntervalTicks()
                + ", fanCycles=" + fanSchedule.cycles() + ", fanBacklog=" + fanSchedule.pending()
                + ", evaporationWaterSamples=" + evaporationSamples
                + ", evaporationTemperatureSkips=" + evaporationTemperatureSkips
                + ", evaporationTransfers=" + evaporationTransfers
                + ", condensationChecks=" + condensationChecks
                + ", waterBlocksCreated=" + waterBlocksCreated
                + ", materialCondensed=" + materialCondensed
                + ", " + FallingCondensation.status()
                + ", waterRemovalEmissions=" + waterRemovalEmissions
                + ", blockedOverflow=" + blockedOverflow
                + ", sourcesProcessed=" + sourcesProcessed
                + ", workRemaining=" + workRemaining
                + ", searchLimited=" + searchLimited
                + ", pressureBreaks=" + pressureBreaks
                + ", pressureAttempts=" + pressureAttempts + "/" + ForgeAtmospherePressure.MAX_BREAKS_PER_PASS
                + ", pressureSearchLimits=" + pressureSearchLimits
                + ", payloads=" + payloadsSent
                + ", " + playerWind.status()
                + ". Server authoritative; no passive decay; six-neighbor spreading with air-space capacity."), false);
        return 1;
    }

    private int smokeStatus(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal(
            "Smoke grid: cells=" + smokeGrid.size()
                + ", emissions=" + smokeEmissions
                + ", producerChecks=" + smokeProducerChecks
                + ", producerCycles=" + smokeProducerCycles
                + ", producerBacklog=" + recurringPasses.stream().mapToInt(p -> p.schedule.pending()).sum()
                + ", payloads=" + smokePayloadsSent), false);
        return 1;
    }

    boolean isVaporMoreThanHalfFull(ServerLevel level, BlockPos pos) {
        var key = cellKey(level, pos);
        ChunkState state = chunks.get(new ChunkKey(level.dimension(),
            AtmosphereGridLayout.chunkCoordinate(key.x()), AtmosphereGridLayout.chunkCoordinate(key.z())));
        if (state == null || !state.readable || level.getChunkSource().getChunkNow(
            AtmosphereGridLayout.chunkCoordinate(key.x()), AtmosphereGridLayout.chunkCoordinate(key.z())) != state.chunk) {
            return false;
        }
        var cell = grid.get(key);
        if (cell == null) return false;
        int capacity = capacityAt(level, key);
        return capacity > 0 && (long) cell.amount() * 2 > capacity;
    }

    /**
     * The order every producer cycle visits chunks in: dimension id, then x, then z. Ids are turned
     * into text once per dimension, since a sort compares each key many times.
     */
    static List<ChunkKey> producerOrder(java.util.Collection<ChunkKey> keys) {
        var ids = new java.util.IdentityHashMap<ResourceKey<Level>, String>();
        for (ChunkKey key : keys) ids.computeIfAbsent(key.dimension(), dimension -> dimension.location().toString());
        var ordered = new ArrayList<>(keys);
        ordered.sort(Comparator.comparing((ChunkKey key) -> ids.get(key.dimension()))
            .thenComparingInt(ChunkKey::x).thenComparingInt(ChunkKey::z));
        return ordered;
    }

    private void beginProducerCycle() {
        List<ChunkKey> loaded = producerOrder(chunks.keySet()).stream()
            .filter(key -> chunks.get(key).readable).toList();
        if (producerSchedule.beginCycle(loaded)) {
            producerCycles++;
            producerLastCycleChunks = loaded.size();
        }
    }

    private void beginRecurringCycles() {
        for (var pass : recurringPasses) {
            int interval = pass.interval == 0 ? tuning().runtime().producerIntervalTicks() : pass.interval;
            if (serverTicks % interval == 0 && pass.schedule.beginCycle(chunks.keySet())) smokeProducerCycles++;
        }
    }

    private void processSmokeProducerChunks(MinecraftServer server) {
        int idle = 0;
        int budget = tuning().runtime().maxSmokeProducerChunksPerTick();
        while (idle < recurringPasses.size() && budget > 0) {
            var pass = recurringPasses.get(nextRecurringPass);
            nextRecurringPass = (nextRecurringPass + 1) % recurringPasses.size();
            if (pass.schedule.pending() == 0) { idle++; continue; }
            idle = 0;
            budget--;
            for (var key : pass.schedule.poll(1, candidate -> true)) {
                var level = server.getLevel(key.dimension());
                var state = chunks.get(key);
                if (level == null || state == null || level.getChunkSource().getChunkNow(key.x(), key.z()) != state.chunk) {
                    pass.cursors.remove(key);
                    continue;
                }
                smokeProducerChecks++;
                pass.visit(this, level, state.chunk, key, tuning().runtime().maxScanSectionsPerCall());
            }
        }
    }

    /**
     * MINECRAFT-435: drops any in-progress resumable section-scan state for a chunk the
     * scheduler has just determined is no longer a valid candidate (unloaded, or replaced by a
     * different chunk instance at the same position) -- a stale cursor left behind would
     * otherwise resume against the WRONG chunk instance's content the next time this position
     * becomes a candidate again, silently skipping sections that were never actually scanned.
     */
    private void clearScanCursors(ChunkKey key) {
        recurringPasses.forEach(p -> p.cursors.remove(key));
        portalScanProgress.remove(key);
        obsidianPortalEmissionQueue.remove(key);
        materialHookProgress.values().forEach(progress -> progress.remove(key));
        portalTransferSink.clearPendingWork(key.dimension(), ChunkPos.asLong(key.x(), key.z()));
    }

    private void beginMaterialProducerCyclesIfDue() {
        List<ChunkKey> ordered = null; // Materials due on the same tick share one sort.
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            if (materialProducerHooks.get(material).isEmpty()
                || serverTicks < nextMaterialProducerTicks.get(material)) continue;
            nextMaterialProducerTicks.put(material, material.nextProducerTick(serverTicks));
            var schedule = materialProducerSchedules.get(material);
            if (schedule.pending() > 0) continue; // beginCycle would turn the new list away.
            if (ordered == null) ordered = producerOrder(chunks.keySet());
            schedule.beginCycle(ordered.stream()
                .filter(key -> chunks.get(key).materialReadable.contains(material)).toList());
        }
    }

    /**
     * MINECRAFT-435: tracks per-hook completion across however many calls one chunk's (possibly
     * bounded, multi-call) visit takes -- see {@link #materialHookProgress}. A hook that already
     * reported done this visit is skipped on every later call, so e.g. a trivial always-true
     * ambient/passive hook sharing a material with a resumable hook runs exactly once per visit,
     * not once per call.
     */
    private void processMaterialProducerChunks(MinecraftServer server) {
        long activeMaterials = materialProducerHooks.values().stream().filter(hooks -> !hooks.isEmpty()).count();
        if (activeMaterials == 0) return;
        int perMaterialBudget = Math.max(1, tuning().runtime().maxProducerChunksPerTick() / (int) activeMaterials);
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            List<AtmosphereMaterialProducer> hooks = List.copyOf(materialProducerHooks.get(material));
            if (hooks.isEmpty()) continue;
            var schedule = materialProducerSchedules.get(material);
            var progressByChunk = materialHookProgress.get(material);
            for (ChunkKey key : schedule.poll(perMaterialBudget, candidate -> {
                boolean active = isMaterialProducerChunkActive(server, candidate, material);
                if (!active) clearScanCursors(candidate);
                return active;
            })) {
                ServerLevel level = server.getLevel(key.dimension());
                ChunkState state = chunks.get(key);
                if (level == null || state == null) continue;
                boolean[] done = progressByChunk.computeIfAbsent(key, ignored -> new boolean[hooks.size()]);
                boolean allDone = true;
                for (int i = 0; i < hooks.size(); i++) {
                    if (done[i]) continue;
                    if (hooks.get(i).sampleLoadedChunk(level, state.chunk)) {
                        done[i] = true;
                    } else {
                        allDone = false;
                    }
                }
                if (allDone) {
                    progressByChunk.remove(key);
                } else {
                    schedule.requeue(key);
                }
            }
        }
    }

    void registerMaterialProducer(AtmosphereMaterial material, AtmosphereMaterialProducer producer) {
        materialProducerHooks.get(Objects.requireNonNull(material, "material"))
            .add(Objects.requireNonNull(producer, "producer"));
    }

    /**
     * MINECRAFT-435: the passive block sample is a single random position, unrelated to portal
     * scanning; registered as its own hook (see {@link #materialHookProgress}) so it rolls exactly
     * once per visit regardless of how many calls {@link #sampleObsidianPowderPortalEmission}
     * needs to finish its own bounded work this same visit.
     */
    private boolean sampleObsidianPowderPassive(ServerLevel level, LevelChunk chunk) {
        int x = chunk.getPos().getMinBlockX() + level.random.nextInt(16);
        int z = chunk.getPos().getMinBlockZ() + level.random.nextInt(16);
        int y = level.getMinBuildHeight()
            + level.random.nextInt(level.getMaxBuildHeight() - level.getMinBuildHeight());
        BlockPos sample = new BlockPos(x, y, z);
        obsidianPowderGameplay.onPassiveBlockSample(level, sample, chunk.getBlockState(sample));
        return true;
    }

    /**
     * MINECRAFT-435: emits for at most {@code portalTransferSink.maxSourcesPerCall} queued Nether
     * portal positions per call -- queued once {@link #scanPortalsBounded} completes a full
     * section/block pass, and drained to empty (never looped over in a single call) before a new
     * scan may begin for this chunk's emission leg.
     */
    private boolean sampleObsidianPowderPortalEmission(ServerLevel level, LevelChunk chunk) {
        ChunkKey key = chunkKey(level, chunk);
        Iterator<BlockPos> queue = obsidianPortalEmissionQueue.get(key);
        if (queue == null) {
            Optional<PortalChunkScanner.Scan> scan = scanPortalsBounded(level, chunk);
            if (scan.isEmpty()) return false;
            if (scan.get().netherPortals().isEmpty()) return true;
            queue = scan.get().netherPortals().iterator();
            obsidianPortalEmissionQueue.put(key, queue);
        }
        int budget = tuning().portalTransferSink().maxSourcesPerCall();
        var batch = new HashSet<BlockPos>(budget);
        for (int i = 0; i < budget && queue.hasNext(); i++) batch.add(queue.next());
        obsidianPowderGameplay.onLoadedChunkProducerCheck(level, batch);
        if (!queue.hasNext()) {
            obsidianPortalEmissionQueue.remove(key);
            return true;
        }
        return false;
    }

    /**
     * MINECRAFT-435: ambient Netherrack sampling, unrelated to portal scanning; registered as its
     * own hook (see {@link #materialHookProgress}) so it rolls exactly once per visit regardless
     * of how many calls {@link #sampleNetherGasPortalTransfer} needs to finish its own bounded
     * work this same visit.
     */
    private boolean sampleNetherGasAmbient(ServerLevel level, LevelChunk chunk) {
        netherGasGameplay.onLoadedChunkProducerCheck(level, chunk);
        return true;
    }

    /**
     * MINECRAFT-435: if a prior discovery's transfer pass is still being drained for this chunk,
     * continues it directly (never re-triggering {@link #scanPortalsBounded}, which would
     * otherwise restart a whole new section/block scan from scratch); only once that pass is
     * fully drained does this ask for the next completed scan to start a new one.
     */
    private boolean sampleNetherGasPortalTransfer(ServerLevel level, LevelChunk chunk) {
        if (portalTransferSink.hasPendingWork(level.dimension(), chunk.getPos().toLong())) {
            return portalTransferSink.drainPending(level, chunk);
        }
        Optional<PortalChunkScanner.Scan> scan = scanPortalsBounded(level, chunk);
        if (scan.isEmpty()) return false;
        return portalTransferSink.onLoadedChunkProducerCheck(level, chunk, scan.get().netherPortals(), scan.get().endPortals());
    }

    /**
     * MINECRAFT-1 (B3): ultraWarm dimensions only. Palette-gates loaded sections; only a chunk
     * with a section that actually contains lava pays a single bounded random sample. Harvests
     * at most one lava source block per pass into Nether Fog, equal to one full block's capacity
     * share (the same constant {@link #condenseNetherFog} uses, so the cycle neither drains nor
     * floods lava). The existing Smoke "lava disappeared" emission is deliberately not fired.
     *
     * <p>All-or-nothing: {@link #hasExactHeadroom} is checked against the destination cell
     * <em>before</em> the lava is touched, so a saturated or otherwise-unemittable destination
     * declines the whole harvest rather than destroying a lava source for a partial, clamped, or
     * entirely refused emission. The notifying block write requires the same loaded-neighbor
     * containment {@link #condenseNetherFog} already applies, since it can touch adjacent chunks.
     * If the write still somehow fails after that, or emission unexpectedly fails despite the
     * precheck, the lava source is restored rather than left destroyed with nothing produced.
     */
    private void sampleNetherFogChunk(ServerLevel level, LevelChunk chunk) {
        var netherFog = tuning().netherFog();
        if (netherFog.lavaRain()) {
            sampleNetherrackFog(level, chunk, netherFog);
            return;
        }
        if (!level.dimensionType().ultraWarm()) return;
        boolean anyLava = false;
        for (LevelChunkSection section : chunk.getSections()) {
            if (section.maybeHas(block -> block.is(Blocks.LAVA))) {
                anyLava = true;
                break;
            }
        }
        if (!anyLava) return;
        int x = chunk.getPos().getMinBlockX() + level.random.nextInt(16);
        int z = chunk.getPos().getMinBlockZ() + level.random.nextInt(16);
        int y = level.getMinBuildHeight() + level.random.nextInt(level.getHeight());
        BlockPos pos = new BlockPos(x, y, z);
        BlockState state = chunk.getBlockState(pos);
        if (!state.is(Blocks.LAVA) || !state.getFluidState().isSource()) return;
        // The notifying write below can touch neighboring chunks; require them loaded first,
        // the same containment condenseNetherFog already applies.
        for (int dx = -16; dx <= 16; dx += 16) {
            for (int dz = -16; dz <= 16; dz += 16) {
                if (!level.hasChunkAt(pos.offset(dx, 0, dz))) return;
            }
        }

        if (!LoadedWriteNeighborhood.ready(level,pos)) return;
        int amount = AtmosphereMaterial.NETHER_FOG.capacityForAirBlocks(1);
        var fogKey = materialCellKey(level, AtmosphereMaterial.NETHER_FOG, pos);
        int capacity = materialCapacityAt(level, AtmosphereMaterial.NETHER_FOG, fogKey);
        if (capacity <= 0) return;
        var fogGrid = materialGrids.get(AtmosphereMaterial.NETHER_FOG);
        var existing = fogGrid.get(fogKey);
        if (!hasExactHeadroom(existing == null ? 0 : existing.amount(), amount)) return;

        if (!level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3)) return;
        if (!fogGrid.emit(fogKey, amount, serverTicks, capacity)) {
            // The precheck above should make this unreachable; restore rather than destroy lava
            // for nothing if it somehow still happens.
            level.setBlock(pos, Blocks.LAVA.defaultBlockState(), 3);
        }
    }

    /**
     * MINECRAFT-1 (B3): true only if adding {@code amount} to {@code currentAmount} would land
     * at or under {@link AtmosphereGrid#MAX_STORED_AMOUNT} exactly -- not merely nonzero after
     * {@link AtmosphereGrid#emit} would silently clamp it. Package-private and pure so the exact
     * headroom check the production harvest relies on is directly testable.
     */
    static boolean hasExactHeadroom(int currentAmount, int amount) {
        return amount > 0 && (long) currentAmount + amount <= AtmosphereGrid.MAX_STORED_AMOUNT;
    }

    /**
     * MINECRAFT-1 (B3): the reverse of the harvest above -- at high fullness, places one lava
     * source into a random air block in the cell (ultraWarm only, neighboring chunks loaded),
     * costing exactly what a harvest yields. No explosions: a direct block-state write, the same
     * technique the existing magma-regrowth feature uses.
     */
    private boolean condenseNetherFog(
        ServerLevel level,
        AtmosphereGrid<ResourceKey<Level>> materialGrid,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt
    ) {
        if (tuning().netherFog().lavaRain()) return rainNetherFog(level, materialGrid, key, capacityAt);
        var cell = materialGrid.get(key);
        int capacity = capacityAt.applyAsInt(key);
        if (level == null || !level.dimensionType().ultraWarm() || cell == null || capacity <= 0) return false;
        int cost = AtmosphereMaterial.NETHER_FOG.capacityForAirBlocks(1);
        if (cell.amount() < cost) return false;
        if (!AtmosphereCondensation.shouldCondense(cell.amount(), capacity, level.random.nextDouble(),
            tuning().netherFog().maxCondensationChance())) {
            return false;
        }

        int size = AtmosphereMaterial.NETHER_FOG.cellSize();
        BlockPos origin = materialCellOrigin(AtmosphereMaterial.NETHER_FOG, key);
        if (!level.hasChunkAt(origin)) return false;
        // Vanilla placement notifies neighboring blocks; defer at unloaded edges.
        for (int dx = -16; dx <= 16; dx += 16) {
            for (int dz = -16; dz <= 16; dz += 16) {
                if (!level.hasChunkAt(origin.offset(dx, 0, dz))) return false;
            }
        }
        BlockPos chosen = null;
        int airBlocks = 0;
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        // Reservoir sampling chooses uniformly among air blocks without allocating a list.
        for (int x = 0; x < size; x++) {
            for (int y = 0; y < size; y++) {
                for (int z = 0; z < size; z++) {
                    probe.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
                    if (!level.isOutsideBuildHeight(probe) && level.getBlockState(probe).isAir()
                        && level.random.nextInt(++airBlocks) == 0) chosen = probe.immutable();
                }
            }
        }
        if (chosen == null || !LoadedWriteNeighborhood.ready(level,chosen)) return false;
        boolean falls = tuning().fallingLiquid().enabled() && !FluidExchange.holds(level, chosen.below());
        if (falls ? !FallingCondensation.spawn(level, chosen, (net.minecraft.world.level.block.LiquidBlock) Blocks.LAVA,
                new LiquidLoad(LiquidLoad.MAX_UNITS, cost), AtmosphereMaterial.NETHER_FOG.key(), NetherLavaRain.SOURCE_RULE)
            : !level.setBlockAndUpdate(chosen, Blocks.LAVA.defaultBlockState())) return false;
        materialGrid.set(key, cell.amount() - cost, serverTicks, capacityAt.applyAsInt(key));
        return true;
    }

    /**
     * Lava rain source: a few random checks per chunk, only in sections that hold netherrack and
     * stand in an ultraWarm dimension or a Nether biome. Exposed netherrack, full or Layered Blocks'
     * layered netherrack, gives off fog into the open block above it (or below it, for a ceiling)
     * until that cell reaches the configured fullness. Nothing is removed from the world; Overworld builds outside Nether biomes stay quiet.
     */
    private void sampleNetherrackFog(ServerLevel level, LevelChunk chunk, DynamicAtmosphereServerConfig.NetherFog config) {
        if (config.netherrackEmission() <= 0 || config.netherrackSamplesPerChunk() <= 0) return;
        boolean ultraWarm = level.dimensionType().ultraWarm();
        LevelChunkSection[] sections = chunk.getSections();
        int[] eligible = new int[sections.length];
        int count = 0;
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (NetherLavaRain.sectionMayEmit(ultraWarm,
                    test -> section.maybeHas(state -> test.test(blockId(state))),
                    () -> section.getBiomes().maybeHas(biome -> biome.is(net.minecraft.tags.BiomeTags.IS_NETHER))))
                eligible[count++] = i;
        }
        if (count == 0) return;
        for (int sample = 0; sample < config.netherrackSamplesPerChunk(); sample++) {
            int sectionIndex = eligible[level.random.nextInt(count)];
            int baseY = net.minecraft.core.SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(sectionIndex));
            BlockPos pos = new BlockPos(chunk.getPos().getMinBlockX() + level.random.nextInt(16),
                baseY + level.random.nextInt(16), chunk.getPos().getMinBlockZ() + level.random.nextInt(16));
            if (!NetherLavaRain.isNetherrackSource(blockId(chunk.getBlockState(pos)))) continue;
            BlockPos target = level.isInWorldBounds(pos.above()) && chunk.getBlockState(pos.above()).isAir() ? pos.above()
                : level.isInWorldBounds(pos.below()) && chunk.getBlockState(pos.below()).isAir() ? pos.below() : null;
            if (target == null) continue;
            if (!ultraWarm && !level.getBiome(pos).is(net.minecraft.tags.BiomeTags.IS_NETHER)) continue;
            if (fullness(level, target, AtmosphereMaterial.NETHER_FOG.key()) >= config.netherrackMaxFullness()) continue;
            emitMaterial(level, AtmosphereMaterial.NETHER_FOG, target, config.netherrackEmission());
        }
    }

    private static net.minecraft.resources.ResourceLocation blockId(BlockState state) {
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
    }

    /**
     * Lava rain sink, replacing the lava-source placement above while {@code netherFog.lavaRain} is
     * on. A ready fog cell picks one column in its footprint and falls from its bottom layer through
     * air to the first floor; outside ultraWarm dimensions that whole column, start to landing,
     * must be in Nether biomes. Only a sturdy, non-fluid floor
     * at least {@link NetherLavaRain#MIN_DROP} blocks down catches it; walls, ledges, fluid and long
     * drops stop the shower. Every shower spends fog and shows falling lava to nearby players. A
     * rarer, per-dimension-budgeted shower also writes one flowing (never source) lava block into
     * the air on the floor, under the bounded finite policy of {@link NetherLavaRain#mayDeposit}:
     * vanilla dries it on its next fluid tick, Flowing Fluids keeps it as a small finite puddle.
     * Nothing ever removes lava, and no block other than air is ever written.
     */
    private boolean rainNetherFog(
        ServerLevel level,
        AtmosphereGrid<ResourceKey<Level>> materialGrid,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt
    ) {
        var config = tuning().netherFog();
        var cell = materialGrid.get(key);
        int capacity = capacityAt.applyAsInt(key);
        if (level == null || cell == null
            || !NetherLavaRain.ready(cell.amount(), capacity, config.lavaRainMinFullness(), config.lavaRainCost())
            || level.random.nextDouble() >= config.lavaRainChance()) return false;
        int size = AtmosphereMaterial.NETHER_FOG.cellSize();
        BlockPos origin = materialCellOrigin(AtmosphereMaterial.NETHER_FOG, key);
        if (!level.hasChunkAt(origin)) return false;
        int x = origin.getX() + level.random.nextInt(size);
        int z = origin.getZ() + level.random.nextInt(size);
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        // Biome is checked on the chosen column itself, from the rain's start to its landing,
        // not on the fog cell: a cell across the overlay's border must not rain on its other side.
        int landing = NetherLavaRain.rainLanding(level.dimensionType().ultraWarm(), origin.getY(),
            level.getMinBuildHeight(), config.lavaRainMaxFall(), y -> {
                probe.set(x, y, z);
                if (!level.hasChunkAt(probe)) return NetherLavaRain.Column.BLOCKED;
                BlockState state = level.getBlockState(probe);
                if (state.isAir()) return NetherLavaRain.Column.AIR;
                return state.getFluidState().isEmpty() && state.isFaceSturdy(level, probe, Direction.UP)
                    ? NetherLavaRain.Column.FLOOR : NetherLavaRain.Column.BLOCKED;
            }, y -> level.getBiome(probe.set(x, y, z)).is(net.minecraft.tags.BiomeTags.IS_NETHER));
        if (landing == NetherLavaRain.NO_LANDING) return false;
        boolean deposits = level.random.nextDouble() < config.lavaDepositChance()
            && mayDepositLava(level, new BlockPos(x, landing, z))
            && lavaRainBudget.tryTake(level.dimension(), serverTicks, config.maxLavaDepositsPerMinute());
        materialGrid.set(key, cell.amount() - config.lavaRainCost(), serverTicks, capacity);
        if (deposits && !depositLavaDrop(level, new BlockPos(x, landing, z), origin.getY(), config)) {
            // Nothing formed (no room for a drop, or the block was refused): the fog and the deposit's
            // turn go back whole, and a later shower tries again. Only a visual shower spends fog for nothing.
            materialGrid.emit(key, config.lavaRainCost(), serverTicks, capacity);
            lavaRainBudget.giveBack(level.dimension());
            return false;
        }
        level.sendParticles(ParticleTypes.FALLING_LAVA, x + 0.5, origin.getY() + 0.2, z + 0.5, 3, 0.3, 0.1, 0.3, 0);
        // True only when a block changed, so the caller refreshes its cached capacities.
        return deposits && !tuning().fallingLiquid().enabled();
    }

    /** Sends the deposit down, or places it at once while falling drops are off. False when nothing formed. */
    private boolean depositLavaDrop(ServerLevel level, BlockPos landing, int startY, DynamicAtmosphereServerConfig.NetherFog config) {
        if (tuning().fallingLiquid().enabled()) {
            // No block changes yet: the drop places its lava when it lands, or hands the fog back.
            return FallingCondensation.spawn(level, landing.atY(startY), (net.minecraft.world.level.block.LiquidBlock) Blocks.LAVA,
                new LiquidLoad(NetherLavaRain.DROP_AMOUNT, config.lavaRainCost()), AtmosphereMaterial.NETHER_FOG.key(), NetherLavaRain.DROP_RULE);
        }
        return LoadedWriteNeighborhood.ready(level,landing)
            && level.setBlockAndUpdate(landing, net.minecraft.world.level.material.Fluids.FLOWING_LAVA
            .getFlowing(NetherLavaRain.DROP_AMOUNT, false).createLegacyBlock());
    }

    /** The whole landing policy of a lava deposit, asked when a shower starts and again where its drop lands. */
    boolean mayDepositLava(ServerLevel level, BlockPos landing) {
        // Vanilla placement notifies neighbors; defer at unloaded edges, as the legacy cycle does.
        for (int dx = -16; dx <= 16; dx += 16) {
            for (int dz = -16; dz <= 16; dz += 16) {
                if (!level.hasChunkAt(landing.offset(dx, 0, dz))) return false;
            }
        }
        boolean air = level.getBlockState(landing).isAir();
        return (level.dimensionType().ultraWarm() || level.getBiome(landing).is(net.minecraft.tags.BiomeTags.IS_NETHER))
            && NetherLavaRain.mayDeposit(air, air && lavaDepositContained(level, landing),
                air ? lavaWithinSpacing(level, landing) : 0);
    }

    /**
     * Every block of the deposit's area at the landing's height is either air on a sturdy, dry floor
     * or a solid, dry block (a wall), so the finite lava it becomes stays on that floor.
     */
    private static boolean lavaDepositContained(ServerLevel level, BlockPos landing) {
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        int r = NetherLavaRain.DROP_RADIUS;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                probe.set(landing.getX() + dx, landing.getY(), landing.getZ() + dz);
                BlockState state = level.getBlockState(probe);
                if (!state.getFluidState().isEmpty()) return false;
                if (!state.isAir()) continue;
                probe.move(Direction.DOWN);
                BlockState floor = level.getBlockState(probe);
                if (!floor.getFluidState().isEmpty() || !floor.isFaceSturdy(level, probe, Direction.UP)) return false;
            }
        }
        return true;
    }

    /** Blocks holding lava of any origin within {@link NetherLavaRain#SPACING_RADIUS}, one block up or down. */
    private static int lavaWithinSpacing(ServerLevel level, BlockPos landing) {
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        int r = NetherLavaRain.SPACING_RADIUS, found = 0;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    if (level.getFluidState(probe.set(landing.getX() + dx, landing.getY() + dy, landing.getZ() + dz))
                        .is(FluidTags.LAVA)) found++;
                }
            }
        }
        return found;
    }

    /**
     * MINECRAFT-1 (B4): End only, near the dimension's build-height ceiling. A chunk gate
     * mirrors Vapor's own producerChance; the fixed near-the-top Y mirrors Void Gas's own
     * literal world-bottom producer convention.
     */
    private void sampleEndEnderGasChunk(ServerLevel level, LevelChunk chunk) {
        if (level.dimension() != Level.END) return;
        var config = DynamicAtmosphereServerConfig.snapshot().obsidianPowder();
        if (!AtmosphereProducerSchedule.passesChance(config.endGateChance(), level.random.nextDouble())) return;
        int x = chunk.getPos().getMinBlockX() + level.random.nextInt(16);
        int z = chunk.getPos().getMinBlockZ() + level.random.nextInt(16);
        BlockPos pos = new BlockPos(x, level.getMaxBuildHeight() - 1, z);
        emitMaterial(level, AtmosphereMaterial.OBSIDIAN_POWDER, pos, config.endEmission());
    }

    /**
     * MINECRAFT-1 (B4): End only. At high fullness, a dense Ender Gas cell occasionally
     * condenses into an End Sand block at a reservoir-sampled air position in the cell; the
     * placed block schedules its own first rise tick the same way a player placement would
     * (EndSandBlock.onPlace), so condensed and player-placed End Sand behave identically.
     */
    private boolean condenseEndSand(
        ServerLevel level,
        AtmosphereGrid<ResourceKey<Level>> materialGrid,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt
    ) {
        if (level == null || level.dimension() != Level.END) return false;
        var cell = materialGrid.get(key);
        int capacity = capacityAt.applyAsInt(key);
        if (cell == null || capacity <= 0) return false;
        if (!AtmosphereCondensation.shouldCondense(cell.amount(), capacity, level.random.nextDouble(),
            DynamicAtmosphereServerConfig.snapshot().obsidianPowder().endSandCondensationChance())) {
            return false;
        }

        int size = AtmosphereMaterial.OBSIDIAN_POWDER.cellSize();
        BlockPos origin = materialCellOrigin(AtmosphereMaterial.OBSIDIAN_POWDER, key);
        if (!level.hasChunkAt(origin)) return false;
        // Vanilla placement notifies neighboring blocks; defer at unloaded edges.
        for (int dx = -16; dx <= 16; dx += 16) {
            for (int dz = -16; dz <= 16; dz += 16) {
                if (!level.hasChunkAt(origin.offset(dx, 0, dz))) return false;
            }
        }
        BlockPos chosen = null;
        int airBlocks = 0;
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        // Reservoir sampling chooses uniformly among air blocks without allocating a list.
        for (int x = 0; x < size; x++) {
            for (int y = 0; y < size; y++) {
                for (int z = 0; z < size; z++) {
                    probe.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
                    if (!level.isOutsideBuildHeight(probe) && level.getBlockState(probe).isAir()
                        && level.random.nextInt(++airBlocks) == 0) chosen = probe.immutable();
                }
            }
        }
        if (chosen == null || !LoadedWriteNeighborhood.ready(level,chosen)
            || !level.setBlockAndUpdate(chosen, DynamicAtmosphereRegistry.END_SAND_BLOCK.get().defaultBlockState())) {
            return false;
        }
        int consumed = AtmosphereCondensation.consumedAmount(cell.amount());
        materialGrid.set(key, cell.amount() - consumed, serverTicks, capacityAt.applyAsInt(key));
        return true;
    }

    private boolean isMaterialProducerChunkActive(
        MinecraftServer server, ChunkKey key, AtmosphereMaterial material
    ) {
        ServerLevel level = server.getLevel(key.dimension());
        ChunkState state = chunks.get(key);
        return level != null && state != null && state.materialReadable.contains(material)
            && level.getChunkSource().getChunkNow(key.x(), key.z()) == state.chunk;
    }

    /**
     * MINECRAFT-435: palette-gates loaded sections; only sections containing actual fire pay the
     * scan, and at most {@link DynamicAtmosphereServerConfig.RuntimeTuning#maxScanSectionsPerCall}
     * of those are walked per call -- a chunk with more matching sections than that resumes on a
     * later call instead of scanning them all synchronously. Returns {@code true} once this
     * chunk's scan is exhausted for this visit.
     */
    private void drainWaterTransitions(MinecraftServer server) {
        for (var entry : AtmosphereWaterTransitions.drain().entrySet()) {
            var key = entry.getKey();
            ServerLevel level = server.getLevel(key.dimension());
            ChunkKey chunkKey = new ChunkKey(key.dimension(), AtmosphereGridLayout.chunkCoordinate(key.x()),
                AtmosphereGridLayout.chunkCoordinate(key.z()));
            ChunkState state = chunks.get(chunkKey);
            if (level == null || state == null || !state.readable
                || level.getChunkSource().getChunkNow(chunkKey.x(), chunkKey.z()) != state.chunk) {
                continue;
            }
            int capacity = capacityAt(level, key);
            if (capacity >= 0 && grid.emit(key, entry.getValue().material(), serverTicks, capacity)) {
                waterRemovalEmissions += entry.getValue().removals();
                gridEmissions++;
            }
        }
    }

    /** A cycle is never replaced while backlogged; bounded work continues on following ticks. */
    private void processProducerChunks(MinecraftServer server) {
        Set<SourceKey> emittedSources = new HashSet<>();
        for (ChunkKey key : producerSchedule.poll(tuning().runtime().maxProducerChunksPerTick(),
            candidate -> isProducerChunkActive(server, candidate))) {
            sampleAutomaticChunk(server, key, emittedSources);
        }
    }

    private boolean isProducerChunkActive(MinecraftServer server, ChunkKey key) {
        ServerLevel level = server.getLevel(key.dimension());
        ChunkState state = chunks.get(key);
        return level != null && state != null && state.readable
            && level.getChunkSource().getChunkNow(key.x(), key.z()) == state.chunk;
    }

    void advanceScheduledSimulations(MinecraftServer server) {
        var materials = AtmosphereMaterial.values();
        int count = materials.length + 2;
        int limit = Math.min(SPREAD_SLICE, tuning().runtime().maxSpreadSourcesPerMaterialPerTick());
        simulationCursor = AtmosphereTickBudget.run(count, simulationCursor, SPREAD_SLICES_PER_TICK,
            next -> {
                var selected = next == 0 ? grid : next == 1 ? smokeGrid : materialGrids.get(materials[next - 2]);
                return selected.hasDueWork(serverTicks);
            }, next -> {
                if (next == 0) advanceSimulation(server, limit);
                else if (next == 1) advanceSmokeSimulation(server, limit);
                else advanceMaterialSimulation(server, materials[next - 2], limit);
            });
        workRemaining |= grid.hasDueWork(serverTicks) || smokeGrid.hasDueWork(serverTicks)
            || materialGrids.values().stream().anyMatch(candidate -> candidate.hasDueWork(serverTicks));
    }

    private void advanceSimulation(MinecraftServer server, int limit) {
        if (!grid.hasDueWork(serverTicks)) return;
        var capacities = new HashMap<AtmosphereGrid.CellKey<ResourceKey<Level>>, Integer>();
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt = key ->
            capacities.computeIfAbsent(key, candidate -> capacityAt(server.getLevel(candidate.dimension()), candidate));
        BiPredicate<AtmosphereGrid.CellKey<ResourceKey<Level>>,
            AtmosphereGrid.CellKey<ResourceKey<Level>>> canTransfer =
                (source, destination) -> canTransferDown(server, source, destination, false);
        var spread = grid.spread(serverTicks, capacityAt, key -> {
            applyPreferredHeightDrift(server, grid, key, AtmosphereGrid.CELL_SIZE, (level,pos) -> AtmospherePack.home("dynamicatmosphere:vapor",vaporHome(level),level,pos), capacityAt, canTransfer);
            if (!grid.gameplayDue(key, serverTicks, tuning().runtime().gameplayIntervalTicks())) return;
            growPlants(server.getLevel(key.dimension()), grid, key, AtmosphereGrid.CELL_SIZE, capacityAt);
            capacities.clear();
            if (evaluateVaporEvents(server.getLevel(key.dimension()), key, capacityAt.applyAsInt(key))) capacities.clear();
        }, key -> server.getLevel(key.dimension()) != null, canTransfer, ignored -> { }, limit);
        materialMoved += spread.moved();
        blockedOverflow += spread.blockedOverflow();
        sourcesProcessed += spread.sourcesProcessed();
        workRemaining |= spread.workRemaining();
        searchLimited |= spread.searchLimited();
        relievePressure(server, grid, capacityAt, canTransfer, spread,
            AtmosphereGridLayout.CELL_SIZE, capacities::clear);
    }

    private void relievePressure(
        MinecraftServer server,
        AtmosphereGrid<ResourceKey<Level>> materialGrid,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt,
        BiPredicate<AtmosphereGrid.CellKey<ResourceKey<Level>>,
            AtmosphereGrid.CellKey<ResourceKey<Level>>> canTransfer,
        AtmosphereGrid.SpreadResult<ResourceKey<Level>> spread,
        int cellSize,
        Runnable clearCapacities
    ) {
        if (!spread.mayBreakForPressure() || spread.searchLimited() || spread.workRemaining()) {
            return;
        }
        for (var blocked : spread.blockedCells()) {
            if (!blocked.pressureEligible()) {
                continue;
            }
            var source = blocked.key();
            ServerLevel level = server.getLevel(source.dimension());
            while (level != null && pressureAttempts < ForgeAtmospherePressure.MAX_BREAKS_PER_PASS) {
                // A resumed search cannot authorize destruction against changed world state.
                clearCapacities.run();
                // A provisional neutral thermal capacity keeps normal producers working, but it
                // cannot establish a fully explored destructive-pressure frontier.
                ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> verifiedCapacity = key -> {
                    int cap=capacityAt.applyAsInt(key);
                    return ThermalField.pressureCapacity(cap,thermal.verified(key));
                };
                var fresh = materialGrid.redistributeOverflow(serverTicks, verifiedCapacity, List.of(source), canTransfer);
                materialMoved += fresh.moved();
                searchLimited |= fresh.searchLimited();
                if (fresh.searchLimited() || fresh.workRemaining() || !fresh.blockedCells().stream()
                    .anyMatch(cell -> cell.key().equals(source) && cell.pressureEligible())) {
                    break;
                }
                var current = materialGrid.get(source);
                int capacity = verifiedCapacity.applyAsInt(source);
                if (current == null || capacity < 0 || current.amount() <= capacity) {
                    break;
                }
                pressureAttempts++;
                var pressure = ForgeAtmospherePressure.breakForPressure(level, source,
                    key -> verifiedCapacity.applyAsInt(key) >= 0, canTransfer, cellSize);
                if (pressure.searchLimited()) {
                    pressureSearchLimits++;
                }
                if (pressure.broken().isEmpty()) {
                    break;
                }
                var broken = pressure.broken().orElseThrow();
                pressureBreaks++;
                clearCapacities.run();
                int newCapacity = capacityAt.applyAsInt(broken.cell());
                materialGrid.emit(broken.cell(), broken.addedMaterial(), serverTicks, newCapacity);
                Set<AtmosphereGrid.CellKey<ResourceKey<Level>>> overflowSources = new LinkedHashSet<>();
                overflowSources.add(source);
                overflowSources.add(broken.cell());
                var retry = materialGrid.redistributeOverflow(serverTicks, verifiedCapacity, overflowSources, canTransfer);
                materialMoved += retry.moved();
                searchLimited |= retry.searchLimited();
                if (retry.searchLimited() || !retry.blockedCells().stream()
                    .anyMatch(cell -> cell.key().equals(source) && cell.pressureEligible())) {
                    break;
                }
            }
        }
    }

    private void advanceSmokeSimulation(MinecraftServer server, int limit) {
        if (!smokeGrid.hasDueWork(serverTicks)) return;
        var capacities = new HashMap<AtmosphereGrid.CellKey<ResourceKey<Level>>, Integer>();
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt = key ->
            capacities.computeIfAbsent(key,
                candidate -> smokeCapacityAt(server.getLevel(candidate.dimension()), candidate));
        BiPredicate<AtmosphereGrid.CellKey<ResourceKey<Level>>,
            AtmosphereGrid.CellKey<ResourceKey<Level>>> canTransfer =
                (source, destination) -> canTransferDown(server, source, destination, true);
        var spread = smokeGrid.spread(serverTicks, capacityAt, key -> {
            applyPreferredHeightDrift(server, smokeGrid, key, SmokeGridLayout.CELL_SIZE,
                (level,pos) -> AtmospherePack.home("dynamicatmosphere:smoke",tuning().smoke().preferredHeight(),level,pos),
                capacityAt, canTransfer);
            if (!smokeGrid.gameplayDue(key, serverTicks, tuning().runtime().gameplayIntervalTicks())) return;
            ServerLevel level = server.getLevel(key.dimension());
            var cell = smokeGrid.get(key);
            if (level == null || cell == null) return;
            int size = SmokeGridLayout.CELL_SIZE;
            int used = ForgeSmokeGameplay.processTurn(level,
                new BlockPos(key.x() * size, key.y() * size, key.z() * size), cell.amount());
            capacities.clear();
            var current = smokeGrid.get(key);
            if (used > 0 && current != null) smokeGrid.set(key,
                Math.max(0, current.amount() - used), serverTicks, capacityAt.applyAsInt(key));

        }, key -> server.getLevel(key.dimension()) != null, canTransfer, ignored -> { }, limit);
        materialMoved += spread.moved();
        blockedOverflow += spread.blockedOverflow();
        sourcesProcessed += spread.sourcesProcessed();
        workRemaining |= spread.workRemaining();
        searchLimited |= spread.searchLimited();
        relievePressure(server, smokeGrid, capacityAt, canTransfer, spread,
            SmokeGridLayout.CELL_SIZE, capacities::clear);
    }

    private void advanceMaterialSimulation(MinecraftServer server, AtmosphereMaterial material, int limit) {
        var materialGrid = materialGrids.get(material);
        if (!materialGrid.hasDueWork(serverTicks)) return;
        var capacities = new HashMap<AtmosphereGrid.CellKey<ResourceKey<Level>>, Integer>();
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt = key ->
            capacities.computeIfAbsent(key,
                candidate -> materialCapacityAt(server.getLevel(candidate.dimension()), material, candidate));
        BiPredicate<AtmosphereGrid.CellKey<ResourceKey<Level>>,
            AtmosphereGrid.CellKey<ResourceKey<Level>>> canTransfer =
                (source, destination) -> canMaterialTransferDown(server, material, source, destination);
        var spread = materialGrid.spread(serverTicks, capacityAt, key -> {
            applyPreferredHeightDrift(server, materialGrid, key, material.cellSize(), material::home,
                capacityAt, canTransfer);
            if (!materialGrid.gameplayDue(key, serverTicks, tuning().runtime().gameplayIntervalTicks())) return;
            ServerLevel cellLevel = server.getLevel(key.dimension());
            if (cellLevel == null) return;
            BlockPos origin = materialCellOrigin(material, key);
            if (material == AtmosphereMaterial.VOID_GAS) {
                voidGasGameplay.onProcessedCell(cellLevel, origin);
                dissipateHeavyGas(cellLevel, materialGrid, key, capacityAt);
            }
            if (material == AtmosphereMaterial.SLIME) {
                if (evaluateSlimePrecipitation(cellLevel, materialGrid, key, origin, capacityAt,
                    materialGrid.get(key))) {
                    capacities.clear();
                }
                var preDissipationCell = materialGrid.get(key);
                if (dissipateHeavyGas(cellLevel, materialGrid, key, capacityAt) > 0 && preDissipationCell != null) {
                    slimeGameplay.onDissipation(cellLevel, origin,
                        preDissipationCell.amount(), preDissipationCell.capacity());
                }
            }
            if (material == AtmosphereMaterial.ZOMBIE_FOG) {
                evaluateZombieFogHeatSink(cellLevel, materialGrid, key, origin, capacityAt);
            }
            if (material == AtmosphereMaterial.OBSIDIAN_POWDER) {
                dissipateHeavyGas(cellLevel, materialGrid, key, capacityAt);
                if (condenseEndSand(cellLevel, materialGrid, key, capacityAt)) {
                    capacities.clear();
                }
            }
            if (material == AtmosphereMaterial.NETHER_GAS) {
                dissipateHeavyGas(cellLevel, materialGrid, key, capacityAt);
            }
            if (material == AtmosphereMaterial.EXHAUST) {
                int size = material.cellSize();
                exhaustGameplay.processTurn(cellLevel, origin,
                    () -> cellLevel.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                        new net.minecraft.world.phys.AABB(origin).expandTowards(size - 1, size - 1, size - 1)));
                growPlants(cellLevel, materialGrid, key, size, capacityAt);
                capacities.clear();
            }
            if (material == AtmosphereMaterial.DUST) {
                ServerLevel level = server.getLevel(key.dimension());
                if (level != null && DustTransformations.process(level,
                    materialCellOrigin(material, key), level.random::nextDouble) != DustTransformations.Result.NONE) {
                    capacities.clear();
                }
                dissipateDust(level, materialGrid, key, capacityAt);
            }
            if (material == AtmosphereMaterial.NETHER_FOG
                && condenseNetherFog(cellLevel, materialGrid, key, capacityAt)) {
                capacities.clear();
            }
        }, key -> server.getLevel(key.dimension()) != null, canTransfer, ignored -> { }, limit);
        materialMoved += spread.moved();
        blockedOverflow += spread.blockedOverflow();
        sourcesProcessed += spread.sourcesProcessed();
        workRemaining |= spread.workRemaining();
        searchLimited |= spread.searchLimited();
        relievePressure(server, materialGrid, capacityAt, canTransfer, spread,
            material.cellSize(), capacities::clear);
    }

    private void dissipateDust(
        ServerLevel level,
        AtmosphereGrid<ResourceKey<Level>> materialGrid,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt
    ) {
        if (level == null) return;
        var cell = materialGrid.get(key);
        if (cell == null) return;
        var dustConfig = tuning().dust();
        double multiplier = DimensionAtmosphereConfigs.forDimension(key.dimension()).globalDissipationMultiplier();
        double chance = Math.min(1.0, dustConfig.dissipationChance() * multiplier);
        int loss = DustDissipation.amount(cell.amount(), level.random::nextDouble, chance, dustConfig.dissipationAmount());
        if (loss > 0) {
            materialGrid.set(key, cell.amount() - loss, serverTicks, capacityAt.applyAsInt(key));
        }
    }

    /**
     * Void Gas, Obsidian Powder and Slime dissipation, shared via {@link HeavyGasDissipation}.
     * Returns the amount actually lost (0 if the cell was absent or the roll missed), so Slime
     * can gate its dissipation-triggered spawn on a real loss.
     */
    private int dissipateHeavyGas(
        ServerLevel level,
        AtmosphereGrid<ResourceKey<Level>> materialGrid,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt
    ) {
        if (level == null) return 0;
        var cell = materialGrid.get(key);
        if (cell == null) return 0;
        double multiplier = DimensionAtmosphereConfigs.forDimension(key.dimension()).globalDissipationMultiplier();
        double factor = tuning().heavyGas().dissipationFactor() / multiplier;
        int loss = HeavyGasDissipation.amount(cell.amount(), factor, level.random::nextDouble);
        if (loss > 0) {
            materialGrid.set(key, cell.amount() - loss, serverTicks, capacityAt.applyAsInt(key));
        }
        return loss;
    }

    /**
     * Dense Smoke occasionally spawns a Ghast (spec sections 30/46): the second,
     * independent proof that Lightning's event/action machinery is genuinely generic,
     * not a Vapor special case. Smoke never precipitates, so the context's
     * {@code precipitating} flag is always false here; the Ghast event simply never
     * conditions on it.
     */
    private boolean evaluateSmokeEvents(
        ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key, int capacity
    ) {
        var cell = smokeGrid.get(key);
        if (level == null || cell == null || capacity <= 0) return false;
        int size = SmokeGridLayout.CELL_SIZE;
        BlockPos origin = new BlockPos(key.x() * size, key.y() * size, key.z() * size);
        if (!level.hasChunkAt(origin)) return false;
        var context = io.github.brooswitminecraft.dynamicatmosphere.engine.event.EventContext.of(
            cell.amount(), capacity, false, 0);
        var events = AtmosphericEvents.smokeEvents(tuning());
        var fired = io.github.brooswitminecraft.dynamicatmosphere.engine.event.AtmosphericEventEngine.evaluate(
            events, context, level.random.nextDouble());
        if (fired.isEmpty()) return false;
        int cost = Math.max(1, (int) Math.round(fired.get().materialCost() * capacity));
        if (cell.amount() < cost) return false;
        if (!AtmosphericActionExecutor.executeAtMostOneAction(level, origin, fired.get().actions(), fired.get().id())) {
            return false;
        }
        smokeGrid.set(key, cell.amount() - cost, serverTicks, capacity);
        return true;
    }

    /**
     * Slime Fog's precipitation (spec section 44): in rain it occasionally drops a slimeball, where
     * the biome is warm enough. Slime reaches the ground as layers through the {@code slime_settles}
     * rule instead. Independent of (and does not touch) {@link SlimeGameplay#onDissipation}, which is
     * MINECRAFT-18's dissipation-triggered additive spawn and stays exactly as it is.
     */
    private boolean evaluateSlimePrecipitation(
        ServerLevel level,
        AtmosphereGrid<ResourceKey<Level>> materialGrid,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key,
        BlockPos origin,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt,
        AtmosphereGrid.Cell<ResourceKey<Level>> cell
    ) {
        if (level == null || cell == null || !level.hasChunkAt(origin)) return false;
        int capacity = capacityAt.applyAsInt(key);
        if (capacity <= 0) return false;
        boolean precipitating = !level.dimensionType().ultraWarm() && level.isRainingAt(origin);
        if (!precipitating) return false;
        double biomeTemperature = level.getBiome(origin).value().getModifiedClimateSettings().temperature();
        var context = io.github.brooswitminecraft.dynamicatmosphere.engine.event.EventContext.of(
            cell.amount(), capacity, true, biomeTemperature);
        var config = tuning().slimePrecipitation();
        double roll = level.random.nextDouble();
        for (var rule : AtmosphericEvents.slimePrecipitation(tuning())) {
            var fired = io.github.brooswitminecraft.dynamicatmosphere.engine.event.AtmosphericEventEngine
                .evaluatePrecipitation(rule, context, roll);
            if (fired.isEmpty()) continue;
            int cost = AtmosphericEvents.slimeballCost(rule.materialCost(), capacity);
            var current = materialGrid.get(key);
            if (current == null || current.amount() < cost) return false;
            BlockPos target = PrecipitationTargeting.findSurface(level, origin, AtmosphereMaterial.SLIME.cellSize(),
                rule.direction(), config.surfaceSearchAttempts());
            if (target == null) return false;
            if (!AtmosphericActionExecutor.execute(level, target, fired.get().action())) return false;
            materialGrid.set(key, current.amount() - cost, serverTicks, capacity);
            return true;
        }
        return false;
    }

    /**
     * Zombie Fog's heat sink (spec section 47: "heat should remove it relatively
     * quickly"). A threshold-based event (section 26) whose actions list is empty: it
     * only consumes material, which is a generic sink expressed with no new engine
     * code at all.
     */
    private boolean evaluateZombieFogHeatSink(
        ServerLevel level,
        AtmosphereGrid<ResourceKey<Level>> materialGrid,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key,
        BlockPos origin,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt
    ) {
        if (level == null) return false;
        var cell = materialGrid.get(key);
        int capacity = capacityAt.applyAsInt(key);
        if (cell == null || capacity <= 0) return false;
        double biomeTemperature = level.getBiome(origin).value().getModifiedClimateSettings().temperature();
        var context = io.github.brooswitminecraft.dynamicatmosphere.engine.event.EventContext.of(
            cell.amount(), capacity, false, biomeTemperature);
        var events = AtmosphericEvents.zombieFogEvents(tuning());
        var fired = io.github.brooswitminecraft.dynamicatmosphere.engine.event.AtmosphericEventEngine.evaluate(
            events, context, level.random.nextDouble());
        if (fired.isEmpty()) return false;
        int cost = Math.max(1, (int) Math.round(fired.get().materialCost() * capacity));
        if (cell.amount() < cost) return false;
        // Actionless by design (spec section 26): executeAtMostOneAction sees zero actions
        // and trivially returns true, so the sink always debits its cost.
        if (!AtmosphericActionExecutor.executeAtMostOneAction(level, origin, fired.get().actions(), fired.get().id())) {
            return false;
        }
        materialGrid.set(key, cell.amount() - cost, serverTicks, capacity);
        return true;
    }

    DustGameplay dustGameplay() { return dustGameplay; }
    ObsidianPowderGameplay obsidianPowderGameplay() { return obsidianPowderGameplay; }
    VoidGasGameplay voidGasGameplay() { return voidGasGameplay; }
    ExhaustGameplay exhaustGameplay() { return exhaustGameplay; }

    private void processFans(MinecraftServer server) {
        var config = tuning().integrations();
        if (config.createFanTransportPerRpm() <= 0) { fanSchedule.clear(); return; }
        for (var chunkKey : fanSchedule.poll(serverTicks, config.createFanIntervalTicks(),
            config.maxFanChunksPerTick(), chunks.keySet(), key -> {
                var level = server.getLevel(key.dimension());
                var state = chunks.get(key);
                return level != null && state != null
                    && level.getChunkSource().getChunkNow(key.x(), key.z()) == state.chunk;
            })) {
            var level = server.getLevel(chunkKey.dimension());
            var state = chunks.get(chunkKey);
            var fanCache = ForgeFanTransport.ChunkFanCache.forLevel(level, config.createFanTransportPerRpm());
            var positions = fanCache.positionsInChunk(chunkKey.x(), chunkKey.z());
            if (positions.isEmpty()) continue;
            if (state.readable) applyFanCells(level, positions, grid, AtmosphereGrid.CELL_SIZE, fanCache,
                key -> capacityAt(level, key), (from, to) -> canTransferDown(server, from, to, false));
            if (state.smokeReadable) applyFanCells(level, positions, smokeGrid, SmokeGridLayout.CELL_SIZE, fanCache,
                key -> smokeCapacityAt(level, key), (from, to) -> canTransferDown(server, from, to, true));
            for (var material : AtmosphereMaterial.values()) {
                if (state.materialReadable.contains(material)) applyFanCells(level, positions,
                    materialGrids.get(material), material.cellSize(), fanCache,
                    key -> materialCapacityAt(level, material, key),
                    (from, to) -> canMaterialTransferDown(server, material, from, to));
            }
        }
    }

    private void applyFanCells(ServerLevel level, List<BlockPos> positions,
        AtmosphereGrid<ResourceKey<Level>> target, int size, ForgeFanTransport.ChunkFanCache fanCache,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacity,
        BiPredicate<AtmosphereGrid.CellKey<ResourceKey<Level>>, AtmosphereGrid.CellKey<ResourceKey<Level>>> canTransfer) {
        if (!AtmosphereFanTransport.supportsCellSize(size)) return;
        var seen = new HashSet<AtmosphereGrid.CellKey<ResourceKey<Level>>>();
        for (var pos : positions) {
            var key = new AtmosphereGrid.CellKey<>(level.dimension(), Math.floorDiv(pos.getX(), size),
                Math.floorDiv(pos.getY(), size), Math.floorDiv(pos.getZ(), size));
            if (seen.add(key)) applyFans(level, target, key, size, fanCache, capacity, canTransfer);
        }
    }

    private void applyFans(ServerLevel level, AtmosphereGrid<ResourceKey<Level>> target,
        AtmosphereGrid.CellKey<ResourceKey<Level>> source, int size, ForgeFanTransport.ChunkFanCache fanCache,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacity,
        BiPredicate<AtmosphereGrid.CellKey<ResourceKey<Level>>, AtmosphereGrid.CellKey<ResourceKey<Level>>> canTransfer) {
        fanCellsChecked++;
        if (level == null) return;
        int sourceCapacity = capacity.applyAsInt(source);
        if (sourceCapacity < 0) return;
        BlockPos origin = new BlockPos(source.x() * size, source.y() * size, source.z() * size);
        for (var request : fanCache.requestsInCell(origin, size)) {
            fanRequests++;
            var current = target.get(source);
            var directions = Direction.values();
            var neighbors = new ArrayList<AtmosphereGrid.CellKey<ResourceKey<Level>>>(6);
            int[] amounts = new int[6];
            int[] capacities = new int[6];
            boolean[] canPull = new boolean[6];
            boolean[] canPush = new boolean[6];
            int facing = 0;
            for (int i = 0; i < directions.length; i++) {
                var direction = directions[i];
                var neighbor = new AtmosphereGrid.CellKey<>(source.dimension(), source.x() + direction.getStepX(),
                    source.y() + direction.getStepY(), source.z() + direction.getStepZ());
                neighbors.add(neighbor);
                capacities[i] = capacity.applyAsInt(neighbor);
                var existing = target.get(neighbor);
                amounts[i] = existing == null ? 0 : existing.amount();
                canPull[i] = capacities[i] >= 0 && canTransfer.test(neighbor, source);
                canPush[i] = capacities[i] >= 0 && canTransfer.test(source, neighbor);
                if (direction == request.direction()) facing = i;
            }
            int rotation = (int) ((serverTicks / tuning().integrations().createFanIntervalTicks()) % 6);
            var exchange = AtmosphereFanTransport.exchange(request.amount(), current == null ? 0 : current.amount(),
                sourceCapacity, amounts, capacities, canPull, canPush, facing, request.reverse(), rotation);
            int moved = 0;
            for (int i = 0; i < neighbors.size(); i++) {
                int edgeMoved = exchange.pulled()[i] + exchange.pushed()[i];
                if (edgeMoved == 0) continue;
                target.set(neighbors.get(i), amounts[i] - exchange.pulled()[i] + exchange.pushed()[i],
                    serverTicks, capacities[i]);
                target.recordTransfer(neighbors.get(i), source, exchange.pulled()[i]);
                target.recordTransfer(source, neighbors.get(i), exchange.pushed()[i]);
                moved += edgeMoved;
                fanTransfers++;
            }
            if (moved == 0) { fanBlocked++; continue; }
            target.set(source, exchange.centerAmount(), serverTicks, sourceCapacity);
            materialMoved += moved;
            fanMaterialMoved += moved;
        }
    }

    private void growPlants(ServerLevel level, AtmosphereGrid<ResourceKey<Level>> target,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key, int size,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacity) {
        var cell = target.get(key);
        if (level == null || cell == null || cell.amount() < AtmospherePlantGrowth.minimumCost()) return;
        // Gas stays a moment longer than its chunk; reading a block there would load the chunk again.
        if (level.getChunkSource().getChunkNow(AtmosphereGridLayout.chunkCoordinate(key.x()),
            AtmosphereGridLayout.chunkCoordinate(key.z())) == null) return;
        BlockPos origin = new BlockPos(key.x() * size, key.y() * size, key.z() * size);
        java.util.function.IntFunction<BlockPos> position = index ->
            origin.offset(index % size, index / (size * size), index / size % size);
        int used = AtmospherePlantGrowth.attempt(cell.amount(), size, level.random::nextDouble, index -> {
            BlockPos pos = position.apply(index);
            var state = level.getBlockState(pos);
            return (state.getBlock() instanceof net.minecraft.world.level.block.CropBlock
                || state.getBlock() instanceof net.minecraft.world.level.block.SaplingBlock)
                && state.getBlock() instanceof net.minecraft.world.level.block.BonemealableBlock plant
                && plant.isValidBonemealTarget(level, pos, state);
        }, index -> {
            BlockPos pos = position.apply(index);
            var state = level.getBlockState(pos);
            if (state.getBlock() instanceof net.minecraft.world.level.block.SaplingBlock
                && !level.hasChunksAt(pos.offset(-32, 0, -32), pos.offset(32, 0, 32))) return false;
            if (!(state.getBlock() instanceof net.minecraft.world.level.block.BonemealableBlock plant)
                || !plant.isValidBonemealTarget(level, pos, state)
                || !plant.isBonemealSuccess(level, level.random, pos, state)) return false;
            plant.performBonemeal(level, level.random, pos, state);
            return true;
        });
        if (used > 0) {
            var current = target.get(key);
            if (current != null) target.set(key, Math.max(0, current.amount() - used), serverTicks,
                capacity.applyAsInt(key));
        }
    }

    boolean emitMaterial(ServerLevel level, AtmosphereMaterial material, BlockPos source, int amount) {
        if (level == null || material == null || source == null || amount <= 0
            || !level.getServer().isSameThread()) return false;
        var key = materialCellKey(level, material, source);
        ChunkState state = chunks.get(new ChunkKey(level.dimension(), material.chunkCoordinate(key.x()),
            material.chunkCoordinate(key.z())));
        if (state == null || !state.materialReadable.contains(material)
            || level.getChunkSource().getChunkNow(material.chunkCoordinate(key.x()),
                material.chunkCoordinate(key.z())) != state.chunk) return false;
        int capacity = materialCapacityAt(level, material, key);
        return capacity > 0 && materialGrids.get(material).emit(key, amount, serverTicks, capacity);
    }

    private boolean emitSmoke(ServerLevel level, BlockPos source, int amount) {
        var key = smokeCellKey(level, source);
        ChunkState state = chunks.get(new ChunkKey(level.dimension(), Math.floorDiv(source.getX(), 16),
            Math.floorDiv(source.getZ(), 16)));
        if (state == null || !state.smokeReadable) return false;
        int capacity = smokeCapacityAt(level, key);
        if (capacity < 0 || !smokeGrid.emit(key, amount, serverTicks, capacity)) return false;
        smokeEmissions++;
        return true;
    }

    boolean emitVapor(ServerLevel level, BlockPos source, int amount) {
        if (level == null || source == null || amount <= 0 || !level.getServer().isSameThread()) return false;
        var key = cellKey(level, source);
        ChunkState state = chunks.get(new ChunkKey(level.dimension(),
            AtmosphereGridLayout.chunkCoordinate(key.x()), AtmosphereGridLayout.chunkCoordinate(key.z())));
        if (state == null || !state.readable || level.getChunkSource().getChunkNow(
            AtmosphereGridLayout.chunkCoordinate(key.x()), AtmosphereGridLayout.chunkCoordinate(key.z())) != state.chunk) {
            return false;
        }
        int capacity = capacityAt(level, key);
        return capacity > 0 && grid.emit(key, amount, serverTicks, capacity);
    }

    Optional<AtmosphereMaterialState> materialState(
        ServerLevel level, AtmosphereMaterial material, BlockPos source
    ) {
        if (!isMaterialCellAvailable(level, material, source)) return Optional.empty();
        var key = materialCellKey(level, material, source);
        int capacity = materialCapacityAt(level, material, key);
        if (capacity < 0) return Optional.empty();
        var cell = materialGrids.get(material).get(key);
        return Optional.of(new AtmosphereMaterialState(cell == null ? 0 : cell.amount(), capacity));
    }

    boolean consumeMaterial(ServerLevel level, AtmosphereMaterial material, BlockPos source, int amount) {
        if (amount <= 0 || !isMaterialCellAvailable(level, material, source)) return false;
        var key = materialCellKey(level, material, source);
        var cell = materialGrids.get(material).get(key);
        if (cell == null || cell.amount() < amount) return false;
        int capacity = materialCapacityAt(level, material, key);
        return capacity >= 0 && materialGrids.get(material).set(key, cell.amount() - amount, serverTicks, capacity);
    }

    private boolean isMaterialCellAvailable(
        ServerLevel level, AtmosphereMaterial material, BlockPos source
    ) {
        if (level == null || material == null || source == null || !level.getServer().isSameThread()) return false;
        var key = materialCellKey(level, material, source);
        ChunkState state = chunks.get(new ChunkKey(level.dimension(), material.chunkCoordinate(key.x()),
            material.chunkCoordinate(key.z())));
        return state != null && state.materialReadable.contains(material)
            && level.getChunkSource().getChunkNow(material.chunkCoordinate(key.x()),
                material.chunkCoordinate(key.z())) == state.chunk;
    }

    /**
     * Lightning (spec sections 25/40/41/46): the generic event/action system's proof
     * case. A dense, precipitating Vapor/Cloud cell occasionally spawns a lightning
     * bolt at a precipitation_surface target and consumes material -- repeated
     * lightning is what makes a severe storm dissipate itself. No electrical charge
     * simulation and no thunderstorm material/subsystem exist; this is exactly one
     * entry in a generic {@code List<AtmosphericEvent>}, evaluated by the same
     * {@link io.github.brooswitminecraft.dynamicatmosphere.engine.event.AtmosphericEventEngine}
     * used for the Ghast-from-Smoke event below and the Zombie Fog heat sink.
     */
    private boolean evaluateVaporEvents(
        ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key, int capacity
    ) {
        var cell = grid.get(key);
        if (level == null || cell == null || capacity <= 0) return false;
        int size = AtmosphereGridLayout.CELL_SIZE;
        BlockPos origin = new BlockPos(key.x() * size, key.y() * size, key.z() * size);
        if (!level.hasChunkAt(origin)) return false;
        boolean precipitating = !level.dimensionType().ultraWarm() && level.isRainingAt(origin);
        double biomeTemperature = level.getBiome(origin).value().getModifiedClimateSettings().temperature();
        var context = io.github.brooswitminecraft.dynamicatmosphere.engine.event.EventContext.of(
            cell.amount(), capacity, precipitating, biomeTemperature);
        var events = AtmosphericEvents.vaporEvents(tuning());
        var fired = io.github.brooswitminecraft.dynamicatmosphere.engine.event.AtmosphericEventEngine.evaluate(
            events, context, level.random.nextDouble());
        if (fired.isEmpty()) return false;
        int cost = Math.max(1, (int) Math.round(fired.get().materialCost() * capacity));
        if (cell.amount() < cost) return false;
        BlockPos target = PrecipitationTargeting.findSurface(level, origin, size,
            io.github.brooswitminecraft.dynamicatmosphere.engine.event.PrecipitationDirection.DOWN,
            tuning().lightning().surfaceSearchAttempts());
        if (target == null) return false;
        if (!AtmosphericActionExecutor.executeAtMostOneAction(level, target, fired.get().actions(), fired.get().id())) {
            return false;
        }
        grid.set(key, cell.amount() - cost, serverTicks, capacity);
        return true;
    }

    void seedChunkConditions(ServerLevel level, LevelChunk chunk, ChunkKey key) {
        sampleAutomaticChunk(level.getServer(), key, new HashSet<>());
        slimeGameplay.onLoadedChunkProducerCheck(level, chunk);
        voidGasGameplay.onLoadedChunkProducerCheck(level, chunk);
        sampleEndEnderGasChunk(level, chunk);
    }

    private void sampleAutomaticChunk(MinecraftServer server, ChunkKey key, Set<SourceKey> emittedSources) {
        ServerLevel level = server.getLevel(key.dimension());
        ChunkState state = chunks.get(key);
        if (level == null || state == null || !state.readable) return;
        producerChecks++;
        if (!AtmosphereProducerSchedule.passesChance(tuning().vapor().producerChance(), level.random.nextDouble())) return;
        producerSamples++;

        int localX = level.random.nextInt(16);
        int localZ = level.random.nextInt(16);
        int x = state.chunk.getPos().getMinBlockX() + localX;
        int z = state.chunk.getPos().getMinBlockZ() + localZ;
        int surfaceY = state.chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, localX, localZ) + 1;
        BlockPos surface = new BlockPos(x, surfaceY - 1, z);
        if (!level.isInWorldBounds(surface)) return;

        sampleLandingSources(level, state.chunk, x, z, localX, localZ, emittedSources);
        if (!state.chunk.getFluidState(surface).is(FluidTags.WATER) && surfaceY >= level.getSeaLevel() + tuning().vapor().highTerrainBlocksAboveSeaLevel()) {
            AtmosphereGrid.CellKey<ResourceKey<Level>> cell = cellKey(level, new BlockPos(x, surfaceY + 5, z));
            SourceKey source = new SourceKey(SourceKind.HIGH_TERRAIN, level.dimension(), surface.immutable());
            emitSource(level, emittedSources, source, cell, tuning().vapor().highTerrainEmission());
        }
    }

    private void sampleLandingSources(
        ServerLevel level,
        LevelChunk chunk,
        int x,
        int z,
        int localX,
        int localZ,
        Set<SourceKey> emittedSources
    ) {
        BlockPos landing = new BlockPos(x, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, localX, localZ) + 1, z);
        BlockPos surface = landing.below();
        if (!level.isInWorldBounds(landing)
            || !level.isInWorldBounds(surface)
            || chunk.getBlockState(surface).isAir()) {
            return;
        }

        BlockPos frozenSurface = new BlockPos(x, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, localX, localZ), z);
        var surfaceState = chunk.getBlockState(frozenSurface);
        if (level.isInWorldBounds(frozenSurface.above())
            && (surfaceState.is(BlockTags.ICE) || surfaceState.is(Blocks.SNOW)
            || surfaceState.is(Blocks.SNOW_BLOCK) || surfaceState.is(Blocks.POWDER_SNOW))) {
            SourceKey frozenSource = new SourceKey(SourceKind.SNOW_ICE, level.dimension(), frozenSurface);
            emitSource(level, emittedSources, frozenSource, cellKey(level, frozenSurface.above()), tuning().vapor().snowIceEmission());
        }

        var rainSampling = RainCloudSampling.forLanding(
            landing.getY(), tuning().vapor().rainCloudHeight());
        BlockPos cloud = new BlockPos(x, rainSampling.cloudY(), z);
        if (RainCloudSampling.isEligible(
            level.dimensionType().ultraWarm(), level.dimensionType().hasCeiling(),
            level.isInWorldBounds(cloud), chunk.getBlockState(cloud).isAir(), level.isRainingAt(cloud))) {
            var rain = AtmosphereSourceStrength.splitRain(
                tuning().vapor().rainCloudEmission(), level.random.nextInt(tuning().vapor().rainCloudEmission() + 1));
            BlockPos airborne = new BlockPos(x,
                landing.getY() + level.random.nextInt(rainSampling.airborneUpperY() - landing.getY() + 1), z);
            SourceKey rainSource = new SourceKey(SourceKind.RAIN_CLOUD, level.dimension(), airborne);
            SourceKey groundSource = new SourceKey(SourceKind.RAIN_GROUND, level.dimension(), landing);
            boolean emittedGround = rain.ground() > 0
                && emitSource(level, emittedSources, groundSource, cellKey(level, landing), rain.ground());
            boolean emittedCloud = rain.cloud() > 0
                && emitSource(level, emittedSources, rainSource, cellKey(level, airborne), rain.cloud());
            if (emittedGround || emittedCloud) rainEmissions++;
        }

        int darkGroundEmission = AtmosphereSourceStrength.lightToEmission(
            level.getMaxLocalRawBrightness(landing));
        SourceKey darkGroundSource = new SourceKey(
            SourceKind.DARK_GROUND, level.dimension(), landing.immutable());
        if (darkGroundEmission > 0
            && level.canSeeSky(landing)
            && chunk.getFluidState(surface).isEmpty()
            && emitSource(level, emittedSources, darkGroundSource, cellKey(level, landing), darkGroundEmission)) {
            darkGroundEmissions++;
        }
    }

    private boolean emitSource(
        ServerLevel level,
        Set<SourceKey> emittedSources,
        SourceKey source,
        AtmosphereGrid.CellKey<ResourceKey<Level>> cell,
        int amount
    ) {
        if (emittedSources.contains(source)) {
            return false;
        }
        int capacity = capacityAt(level, cell);
        if (capacity >= 0 && AtmosphereGrid.emitSourceOnce(
            emittedSources, source, grid, cell, amount, serverTicks, capacity)) {
            gridEmissions++;
            return true;
        }
        return false;
    }

    /**
     * The tracking view's own radius, used only to tell a real view-distance change apart from the tracked-chunk
     * set sliding because the player crossed a chunk boundary. {@code ChunkTrackingView.EMPTY} (pre-subscription)
     * has no radius to report; its sentinel never collides with a real {@code Positioned} radius, which is always
     * non-negative.
     */
    private static int viewRadiusOf(ChunkTrackingView view) {
        return view instanceof ChunkTrackingView.Positioned positioned
            ? positioned.viewDistance()
            : UNKNOWN_VIEW_RADIUS;
    }

    private record TrackedSyncChunk(ChunkKey key, ChunkState state, long terrainGeneration) { }

    private record PlayerSyncView(int radius, SharedChunkWalk<TrackedSyncChunk> chunks) { }

    // One player's synchronous planning pass. A channel that only drains its queue does no chunk work.
    private PlayerSyncView syncView(ServerPlayer player) {
        ChunkTrackingView view = player.getChunkTrackingView();
        ServerLevel level = player.serverLevel();
        var dimension = level.dimension();
        return new PlayerSyncView(viewRadiusOf(view), new SharedChunkWalk<>(visitor -> view.forEach(pos -> {
            ChunkState state = ensureImported(level, pos.x, pos.z);
            if (state != null) {
                visitor.accept(new TrackedSyncChunk(new ChunkKey(dimension, pos.x, pos.z), state,
                    ForgeTerrainFacts.generation(state.chunk)));
            }
        })));
    }

    /** The first planner visits as chunks are imported. Later planners reuse that ordered sequence. */
    static final class SharedChunkWalk<T> {
        private final Consumer<Consumer<T>> source;
        private List<T> entries;

        SharedChunkWalk(Consumer<Consumer<T>> source) { this.source = source; }

        void forEach(Consumer<T> visitor) {
            if (entries == null) {
                var collected = new ArrayList<T>();
                source.accept(entry -> {
                    collected.add(entry);
                    visitor.accept(entry);
                });
                entries = collected;
            } else {
                entries.forEach(visitor);
            }
        }
    }

    @FunctionalInterface
    private interface PlayerSyncChannel {
        /** Syncs one channel for one player under at most {@code budget} operations; returns ops actually sent. */
        int sync(ServerPlayer player, PlayerSyncView view, int budget);
    }

    /**
     * MINECRAFT-436 review: staggering must be computed in units the actual sync cadence can
     * reach. {@code tick()} only invokes sync when {@code serverTicks % syncIntervalTicks == 0},
     * so staggering against raw {@code serverTicks} modulo {@code fullSnapshotIntervalTicks} left
     * most phases permanently unreachable whenever {@code fullSnapshotIntervalTicks} is not an
     * exact multiple of {@code syncIntervalTicks} (e.g. defaults 200/20 leave only 10 of 200
     * phases reachable). Staggering is instead computed against {@code callIndex} (how many sync
     * calls have happened so far, {@code serverTicks / syncIntervalTicks} -- every non-negative
     * integer value occurs) and {@code slotsPerInterval} (how many sync calls fit in one
     * {@code fullSnapshotIntervalTicks} window), so every phase in {@code [0, slotsPerInterval)}
     * is reachable by construction and each player is due for exactly one periodic full snapshot
     * per {@code slotsPerInterval} consecutive sync calls.
     */
    static boolean dueForStaggeredFullSnapshot(UUID player, long callIndex, int slotsPerInterval) {
        int phase = Math.floorMod(player.hashCode(), slotsPerInterval);
        return Math.floorMod(callIndex, slotsPerInterval) == phase;
    }

    /**
     * MINECRAFT-436 review: the main grid, smoke, and each of the nine materials previously each
     * received the *full* per-player operation budget independently every sync tick -- up to 11x
     * the configured cap in one tick. Which channel is served first now rotates by one every sync
     * tick (a pure function of the tick's own call index), so a channel is never permanently
     * first (and therefore never permanently starved by channels ahead of it) across many ticks,
     * even though whichever channel goes first in a given tick can still claim as much of that
     * tick's shared pool as it needs.
     */
    static int rotationFor(long callIndex, int channelCount) {
        return Math.floorMod(callIndex, channelCount);
    }

    private void syncAllPlayers(MinecraftServer server, long serverTicks, int syncIntervalTicks,
            int fullSnapshotIntervalTicks) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        List<UUID> connected = players.stream().map(ServerPlayer::getUUID).toList();
        syncPlanner.retainPlayers(connected);
        syncQueue.retainPlayers(connected);
        pendingFullSnapshot.retainAll(connected);
        smokeSyncPlanner.retainPlayers(connected);
        smokeSyncQueue.retainPlayers(connected);
        pendingSmokeFullSnapshot.retainAll(connected);
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            materialSyncPlanners.get(material).retainPlayers(connected);
            materialSyncQueues.get(material).retainPlayers(connected);
            pendingMaterialFullSnapshot.get(material).retainAll(connected);
        }
        if (players.isEmpty()) return;

        var capacities = new HashMap<AtmosphereGrid.CellKey<ResourceKey<Level>>, Integer>();
        var channels = new ArrayList<PlayerSyncChannel>();
        channels.add((player, view, budget) -> syncPlayer(player, view, budget, capacities));
        channels.add(this::syncSmokePlayer);
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            SmokeSyncPlanner<UUID, ResourceKey<Level>> planner = materialSyncPlanners.get(material);
            PacedSyncQueue<UUID, SmokeSyncPlanner.Update<ResourceKey<Level>>> queue = materialSyncQueues.get(material);
            Set<UUID> pending = pendingMaterialFullSnapshot.get(material);
            channels.add((player, view, budget) -> syncMaterialPlayer(player, view, material, planner, queue, pending, budget));
        }

        int channelCount = channels.size();
        long callIndex = serverTicks / syncIntervalTicks;
        int slotsPerInterval = Math.max(1, fullSnapshotIntervalTicks / syncIntervalTicks);
        int rotation = rotationFor(callIndex, channelCount);

        int totalBudget = tuning().runtime().maxSyncOperationsPerPlayerPerTick();
        for (ServerPlayer player : players) {
            UUID id = player.getUUID();
            // MINECRAFT-436 review (second round): latch "due" into every channel's own pending
            // set unconditionally, BEFORE budget allocation -- never only for channels this
            // tick's rotation/budget actually reaches -- so a channel skipped this tick (budget
            // exhausted by earlier channels, or still busy) still owes this player a periodic
            // resync and will apply it the moment it is next idle, not lose it silently.
            if (dueForStaggeredFullSnapshot(id, callIndex, slotsPerInterval)) {
                pendingFullSnapshot.add(id);
                pendingSmokeFullSnapshot.add(id);
                for (Set<UUID> pending : pendingMaterialFullSnapshot.values()) pending.add(id);
            }
            PlayerSyncView view = syncView(player);
            List<BudgetedChannel> bound = channels.stream()
                .<BudgetedChannel>map(channel -> budget -> channel.sync(player, view, budget))
                .toList();
            distributeBudget(bound, totalBudget, rotation);
        }
    }

    @FunctionalInterface
    interface BudgetedChannel {
        int sync(int budget);
    }

    /**
     * MINECRAFT-436 review: shares one player's total per-tick operation budget fairly across
     * every sync channel (previously each of the 11 channels -- main grid, smoke, and nine
     * materials -- independently received the *full* budget, up to 11x the configured cap in one
     * tick). Channels are served in rotated order (see {@link #rotationFor}) and each is offered
     * only whatever remains of the shared pool; total consumption can never exceed {@code
     * totalBudget}. Pulled out as a pure, player-independent function (no {@code ServerPlayer}
     * involved) specifically so this allocation arithmetic is directly unit-testable without the
     * {@code MinecraftServer}/{@code ServerPlayer} harness this repo does not have.
     */
    static int distributeBudget(List<BudgetedChannel> channels, int totalBudget, int rotation) {
        int remaining = totalBudget;
        int channelCount = channels.size();
        for (int i = 0; i < channelCount && remaining > 0; i++) {
            BudgetedChannel channel = channels.get(Math.floorMod(rotation + i, channelCount));
            remaining -= channel.sync(remaining);
        }
        return totalBudget - remaining;
    }

    /**
     * Returns {@code key}'s cached cell list if it is still valid -- same {@code incarnation}
     * (see {@code ChunkState.incarnation}'s doc), same {@code amountRevision} (see {@code
     * ChunkState.amountRevision}'s doc), and same {@code terrainGeneration} (the caller's current
     * {@link ForgeTerrainFacts#generation}) as when it was built -- or rebuilds it via {@code
     * builder} and caches the fresh result otherwise. {@code builder} does the actual grid read,
     * capacity resolution, and {@code Cell} construction (one implementation per grid: {@code
     * atmosphereCellsForChunk}/{@code smokeCellsForChunk}/{@code materialCellsForChunk}); this
     * method is the single place that decides WHETHER that work is needed at all. A pure, static,
     * key-type-generic algorithm (taking all three freshness components as plain values rather
     * than deriving them from a {@code ChunkState} itself) specifically so it is directly
     * unit-testable with no {@code LevelChunk}/{@code ChunkState} involved at all.
     */
    static <K, C> List<C> cachedChunkCells(Map<K, CachedChunkCells<C>> cache, K key,
            long incarnation, long amountRevision, long terrainGeneration, Supplier<List<C>> builder) {
        CachedChunkCells<C> cached = cache.get(key);
        if (cached != null && cached.incarnation() == incarnation && cached.amountRevision() == amountRevision
                && cached.terrainGeneration() == terrainGeneration) {
            return cached.cells();
        }
        List<C> cells = builder.get();
        cache.put(key, new CachedChunkCells<>(incarnation, amountRevision, terrainGeneration, cells));
        return cells;
    }

    /**
     * Builds one chunk's immutable list of visible cells (capacity already resolved) -- the
     * actual per-chunk work {@link #cachedChunkCells} decides whether to redo. {@code capacities}
     * memoizes {@link #capacityAt} by cell key for the lifetime of one sync tick, same as before
     * this change.
     */
    private List<AtmosphereSyncPlanner.Cell> atmosphereCellsForChunk(ServerLevel level, ChunkState state,
            Map<AtmosphereGrid.CellKey<ResourceKey<Level>>, Integer> capacities) {
        var cells = new ArrayList<AtmosphereSyncPlanner.Cell>(state.cells.size());
        for (var key : state.cells.keySet()) {
            var cell = grid.get(key);
            if (cell == null) continue;
            int capacity = capacities.computeIfAbsent(key, k -> capacityAt(level, k));
            if (capacity >= 0) {
                cells.add(new AtmosphereSyncPlanner.Cell(key.x(), key.y(), key.z(), cell.amount(), capacity));
            }
        }
        return List.copyOf(cells);
    }

    /** See {@link #atmosphereCellsForChunk}'s doc; the smoke-grid equivalent, shared across the smoke channel. */
    private List<SmokeSyncPlanner.Cell> smokeCellsForChunk(ServerLevel level, ChunkState state) {
        var cells = new ArrayList<SmokeSyncPlanner.Cell>(state.smokeCells.size());
        for (var key : state.smokeCells.keySet()) {
            var cell = smokeGrid.get(key);
            if (cell == null) continue;
            int capacity = smokeCapacityAt(level, key);
            if (capacity >= 0) {
                cells.add(new SmokeSyncPlanner.Cell(key.x(), key.y(), key.z(), cell.amount(), capacity));
            }
        }
        return List.copyOf(cells);
    }

    /** See {@link #atmosphereCellsForChunk}'s doc; the per-material equivalent, shared across each material channel. */
    private List<SmokeSyncPlanner.Cell> materialCellsForChunk(ServerLevel level, AtmosphereMaterial material, ChunkState state) {
        var cells = new ArrayList<SmokeSyncPlanner.Cell>();
        for (var key : state.materialCells.get(material).keySet()) {
            var cell = materialGrids.get(material).get(key);
            if (cell == null) continue;
            int capacity = materialCapacityAt(level, material, key);
            if (capacity >= 0) {
                cells.add(new SmokeSyncPlanner.Cell(key.x(), key.y(), key.z(), cell.amount(), capacity));
            }
        }
        return List.copyOf(cells);
    }

    /**
     * MINECRAFT-436 review: a fresh plan is requested either when nothing from an earlier
     * generation is still queued, or -- regardless of queue state -- the moment a genuine
     * dimension or view-distance change is detected ({@link AtmosphereSyncPlanner#wouldForceResetChunked},
     * a cheap peek needing only the dimension/viewRadius already in hand, no chunk/cell gather),
     * so a real change still supersedes immediately even mid-drain ("superseding immediately on
     * genuine dimension/view changes"). The periodic trigger is different: it is only ever
     * honored when the queue is already idle, consuming the latch in {@link #pendingFullSnapshot}
     * (set unconditionally in {@code syncAllPlayers}, regardless of whether this channel's turn
     * and budget are even reached that tick -- MINECRAFT-436 review, second round: a periodic
     * due-ness must never be silently lost to busy/skipped alignment), so a periodic refresh can
     * never interrupt -- and thereby discard -- its own still-in-flight predecessor, yet is also
     * never simply forgotten if this channel is busy or starved right on its one due tick.
     * Skipping planning while idle-but-not-due, or busy-but-unchanged, also bounds the queue to
     * at most one generation's worth of batches at a time, regardless of elapsed ticks or arrival
     * rate ("bound or coalesce pending deltas").
     */
    private int syncPlayer(ServerPlayer player, PlayerSyncView view, int budget,
        Map<AtmosphereGrid.CellKey<ResourceKey<Level>>, Integer> capacities) {
        UUID id = player.getUUID();
        ResourceKey<Level> dimension = player.serverLevel().dimension();
        int viewRadius = view.radius();
        boolean idle = !syncQueue.hasPending(id);
        boolean genuineChange = !idle && syncPlanner.wouldForceResetChunked(id, dimension, viewRadius);
        if (idle || genuineChange) {
            if (idle && pendingFullSnapshot.remove(id)) syncPlanner.reset(id);
            var chunkCells = new ArrayList<AtmosphereSyncPlanner.ChunkCells>();
            // Use Minecraft's subscription, including changes to client/server view distance.
            // ensureImported only reads already loaded chunks and retains its per-tick budget.
            // MINECRAFT-436: one chunk's cell list (with capacity already resolved) is cached
            // across ticks (see #cachedChunkCells) and reused for every player whose view
            // includes it, instead of every overlapping player independently re-reading the grid
            // and recomputing capacity for the same cells on every tick. The per-chunk revision
            // and terrain generation are also fed into planChunks itself, so the planner can skip
            // an unchanged chunk entirely instead of re-diffing the player's whole visible map.
            view.chunks().forEach(chunk -> {
                ChunkState state = chunk.state();
                if (!state.readable) {
                    return;
                }
                ChunkKey key = chunk.key();
                long terrainGeneration = chunk.terrainGeneration();
                List<AtmosphereSyncPlanner.Cell> cells = cachedChunkCells(chunkCellCache, key,
                    state.incarnation, state.amountRevision, terrainGeneration,
                    () -> atmosphereCellsForChunk(player.serverLevel(), state, capacities));
                chunkCells.add(new AtmosphereSyncPlanner.ChunkCells(new AtmosphereSyncPlanner.Chunk(key.x(), key.z()),
                    state.incarnation, state.amountRevision, terrainGeneration, cells));
            });
            ChunkPos center = player.chunkPosition();
            syncPlanner.nearbyFirst(id, dimension, viewRadius, chunkCells, center.x, center.z);
            syncQueue.enqueue(id, syncPlanner.planChunks(id, dimension, viewRadius, chunkCells));
        }

        int consumed = 0;
        for (AtmosphereSyncPlanner.Update<ResourceKey<Level>> update : syncQueue.drain(id, budget)) {
            List<AtmosphereGridPayload.Chunk> chunks = update.authoritativeChunks().stream()
                .map(chunk -> new AtmosphereGridPayload.Chunk(chunk.x(), chunk.z()))
                .toList();
            List<AtmosphereGridPayload.Cell> cells = update.cells().stream()
                .map(cell -> new AtmosphereGridPayload.Cell(cell.x(), cell.y(), cell.z(), cell.amount(), cell.capacity()))
                .toList();
            PacketDistributor.sendToPlayer(player, new AtmosphereGridPayload(
                update.dimension().location(), worldId(player.serverLevel().getServer()),
                update.reset(), update.snapshotEnd(), chunks, cells));
            payloadsSent++;
            consumed += chunks.size() + cells.size();
        }
        return consumed;
    }

    /** See {@link #syncPlayer(ServerPlayer, PlayerSyncView, int, Map)}'s doc for the idle/genuine-change/pending-due gate. */
    private int syncSmokePlayer(ServerPlayer player, PlayerSyncView view, int budget) {
        UUID id = player.getUUID();
        ResourceKey<Level> dimension = player.serverLevel().dimension();
        int viewRadius = view.radius();
        boolean idle = !smokeSyncQueue.hasPending(id);
        boolean genuineChange = !idle && smokeSyncPlanner.wouldForceResetChunked(id, dimension, viewRadius);
        if (idle || genuineChange) {
            if (idle && pendingSmokeFullSnapshot.remove(id)) smokeSyncPlanner.reset(id);
            var chunkCells = new ArrayList<SmokeSyncPlanner.ChunkCells>();
            // MINECRAFT-436: cross-tick shared chunk cell cache; see #cachedChunkCells's doc.
            view.chunks().forEach(chunk -> {
                ChunkState state = chunk.state();
                if (!state.smokeReadable) return;
                ChunkKey key = chunk.key();
                long terrainGeneration = chunk.terrainGeneration();
                List<SmokeSyncPlanner.Cell> cells = cachedChunkCells(smokeChunkCellCache, key,
                    state.incarnation, state.smokeAmountRevision, terrainGeneration,
                    () -> smokeCellsForChunk(player.serverLevel(), state));
                chunkCells.add(new SmokeSyncPlanner.ChunkCells(new SmokeSyncPlanner.Chunk(key.x(), key.z()),
                    state.incarnation, state.smokeAmountRevision, terrainGeneration, cells));
            });
            smokeSyncQueue.enqueue(id, smokeSyncPlanner.planChunks(id, dimension, viewRadius, chunkCells));
        }

        int consumed = 0;
        for (var update : smokeSyncQueue.drain(id, budget)) {
            List<SmokeGridPayload.Chunk> payloadChunks = update.authoritativeChunks().stream()
                .map(chunk -> new SmokeGridPayload.Chunk(chunk.x(), chunk.z())).toList();
            List<SmokeGridPayload.Cell> payloadCells = update.cells().stream()
                .map(cell -> new SmokeGridPayload.Cell(
                    cell.x(), cell.y(), cell.z(), cell.amount(), cell.capacity())).toList();
            PacketDistributor.sendToPlayer(player, new SmokeGridPayload(
                update.dimension().location(), worldId(player.serverLevel().getServer()),
                update.reset(), update.snapshotEnd(), payloadChunks, payloadCells));
            smokePayloadsSent++;
            consumed += payloadChunks.size() + payloadCells.size();
        }
        return consumed;
    }

    /** See {@link #syncPlayer(ServerPlayer, PlayerSyncView, int, Map)}'s doc for the idle/genuine-change/pending-due gate. */
    private int syncMaterialPlayer(
        ServerPlayer player,
        PlayerSyncView view,
        AtmosphereMaterial material,
        SmokeSyncPlanner<UUID, ResourceKey<Level>> planner,
        PacedSyncQueue<UUID, SmokeSyncPlanner.Update<ResourceKey<Level>>> queue,
        Set<UUID> pendingFullSnapshotForMaterial,
        int budget
    ) {
        UUID id = player.getUUID();
        ResourceKey<Level> dimension = player.serverLevel().dimension();
        int viewRadius = view.radius();
        boolean idle = !queue.hasPending(id);
        boolean genuineChange = !idle && planner.wouldForceResetChunked(id, dimension, viewRadius);
        if (idle || genuineChange) {
            if (idle && pendingFullSnapshotForMaterial.remove(id)) planner.reset(id);
            var chunkCells = new ArrayList<SmokeSyncPlanner.ChunkCells>();
            Map<ChunkKey, CachedChunkCells<SmokeSyncPlanner.Cell>> materialChunkCellCache =
                materialChunkCellCaches.get(material);
            // MINECRAFT-436: cross-tick shared chunk cell cache; see #cachedChunkCells's doc.
            view.chunks().forEach(chunk -> {
                ChunkState state = chunk.state();
                if (!state.materialReadable.contains(material)) return;
                ChunkKey key = chunk.key();
                long materialRevision = state.materialAmountRevision(material);
                long terrainGeneration = chunk.terrainGeneration();
                List<SmokeSyncPlanner.Cell> cells = cachedChunkCells(materialChunkCellCache, key,
                    state.incarnation, materialRevision, terrainGeneration,
                    () -> materialCellsForChunk(player.serverLevel(), material, state));
                chunkCells.add(new SmokeSyncPlanner.ChunkCells(new SmokeSyncPlanner.Chunk(key.x(), key.z()),
                    state.incarnation, materialRevision, terrainGeneration, cells));
            });
            queue.enqueue(id, planner.planChunks(id, dimension, viewRadius, chunkCells));
        }

        int consumed = 0;
        for (var update : queue.drain(id, budget)) {
            List<MaterialGridPayload.Chunk> payloadChunks = update.authoritativeChunks().stream()
                .map(chunk -> new MaterialGridPayload.Chunk(chunk.x(), chunk.z())).toList();
            List<MaterialGridPayload.Cell> payloadCells = update.cells().stream()
                .map(cell -> new MaterialGridPayload.Cell(
                    cell.x(), cell.y(), cell.z(), cell.amount(), cell.capacity())).toList();
            PacketDistributor.sendToPlayer(player, new MaterialGridPayload(
                material, update.dimension().location(), worldId(player.serverLevel().getServer()),
                update.reset(), update.snapshotEnd(), payloadChunks, payloadCells));
            materialPayloadsSent++;
            consumed += payloadChunks.size() + payloadCells.size();
        }
        return consumed;
    }

    private UUID worldId(MinecraftServer server) {
        if (worldId == null) {
            worldId = AtmosphereWorldIdentity.get(server);
        }
        return worldId;
    }

    private int thermalCapacity(ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key, int base) {
        if (base < 0) return -1;
        return thermal.capacity(key,base,serverTicks,thermalEnvironment(level.getServer()));
    }

    void thermalGeometryChanged(ServerLevel level,BlockPos pos) {
        thermal.geometryChanged(new AtmosphereGrid.CellKey<>(level.dimension(),AtmosphereGrid.cellCoordinate(pos.getX()),
            AtmosphereGrid.cellCoordinate(pos.getY()),AtmosphereGrid.cellCoordinate(pos.getZ())));
    }

    void thermalSourceChanged(ServerLevel level,BlockPos pos) {
        int x=AtmosphereGrid.cellCoordinate(pos.getX()), y=AtmosphereGrid.cellCoordinate(pos.getY()),
            z=AtmosphereGrid.cellCoordinate(pos.getZ());
        thermal.invalidateSource(new AtmosphereGrid.CellKey<>(level.dimension(),x,y,z));
        // The one-block shell only touches face neighbors. No new thermal cell is created by block edits.
        for (int[] d:ThermalField.FACES)
            thermal.invalidateSource(new AtmosphereGrid.CellKey<>(level.dimension(),x+d[0],y+d[1],z+d[2]));
    }

    /** Shared authoritative local temperature; no day/night adjustment by consumers. */
    java.util.OptionalDouble localTemperature(ServerLevel level, BlockPos pos) {
        if (!level.getServer().isSameThread() || !level.isInWorldBounds(pos)) return java.util.OptionalDouble.empty();
        var key = new AtmosphereGrid.CellKey<>(level.dimension(),AtmosphereGrid.cellCoordinate(pos.getX()),
            AtmosphereGrid.cellCoordinate(pos.getY()),AtmosphereGrid.cellCoordinate(pos.getZ()));
        var env = thermalEnvironment(level.getServer());
        LevelChunk chunk = env.loaded(key);
        if(chunk==null){thermal.deferProbe(key,false);return java.util.OptionalDouble.empty();}
        // Public consumers only read an existing structural cache. On a cold/invalidated
        // cache, enqueue the scheduler's bounded probe; never call scanCell from here.
        var facts = ForgeTerrainFacts.existing(chunk);
        int volume = facts==null?-1:facts.emptyBlockCount(key.x(),key.y(),key.z());
        if(volume<0){thermal.deferProbe(key,true);return java.util.OptionalDouble.empty();}
        double temperature = thermal.actualTemperature(key,volume,serverTicks,env);
        return Double.isFinite(temperature) ? java.util.OptionalDouble.of(temperature) : java.util.OptionalDouble.empty();
    }

    private ThermalEnvironment thermalEnvironment(MinecraftServer server) {
        if (thermalEnvironment == null || thermalEnvironment.server != server) thermalEnvironment = new ThermalEnvironment(server);
        return thermalEnvironment;
    }

    private final class ThermalEnvironment implements ThermalField.Environment<ResourceKey<Level>> {
        private final MinecraftServer server;
        ThermalEnvironment(MinecraftServer server) { this.server = server; }
        private LevelChunk loaded(AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
            ServerLevel level = server.getLevel(key.dimension());
            if (level == null) return null;
            long originY = (long) key.y()*AtmosphereGrid.CELL_SIZE;
            if (originY >= level.getMaxBuildHeight() || originY+AtmosphereGrid.CELL_SIZE<=level.getMinBuildHeight()) return null;
            int x=AtmosphereGridLayout.chunkCoordinate(key.x()), z=AtmosphereGridLayout.chunkCoordinate(key.z());
            ChunkState state=chunks.get(new ChunkKey(key.dimension(),x,z));
            if (state==null || !state.thermalReadable || level.getChunkSource().getChunkNow(x,z)!=state.chunk) return null;
            return state.chunk;
        }
        @Override public int volume(AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
            LevelChunk chunk=loaded(key);
            if (chunk==null) return -1;
            ServerLevel level=server.getLevel(key.dimension());
            return ForgeTerrainFacts.get(chunk).emptyBlockCount(key.x(),key.y(),key.z(),
                () -> scanCell(level,chunk,key.x(),key.y(),key.z(),AtmosphereGrid.CELL_SIZE));
        }
        @Override public ThermalField.Facts facts(AtmosphereGrid.CellKey<ResourceKey<Level>> key,int volume) {
            LevelChunk chunk=loaded(key);
            if (chunk==null) return null;
            return ForgeThermalTerrain.scan(server.getLevel(key.dimension()),chunk,key.x(),key.y(),key.z(),volume);
        }
        @Override public double outdoor(AtmosphereGrid.CellKey<ResourceKey<Level>> key,double baseline) {
            ServerLevel level=server.getLevel(key.dimension());
            if (level==null) return baseline;
            long time=level.dimensionType().fixedTime().orElse(level.getDayTime());
            int phase=level.dimensionType().moonPhase(level.getDayTime());
            double moon=1-Math.min(phase,8-phase)/4.;
            return ThermalField.outdoorTarget(baseline,time,moon);
        }
        @Override public void capacityChanged(AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
            LevelChunk chunk=loaded(key);
            if (chunk==null) return;
            // Empty thermal cells have no visible material snapshot to invalidate.
            if (materialPresent(key)) ForgeTerrainFacts.get(chunk).thermalCapacityChanged();
        }
        @Override public boolean materialPresent(AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
            return thermalMaterialCounts.containsKey(key);
        }
    }

    /** Negative means unknown, including loaded chunks whose import is budget-deferred. */
    private int capacityAt(ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
        if (level == null || !level.dimension().equals(key.dimension())) {
            return -1;
        }
        long originY = (long) key.y() * AtmosphereGridLayout.CELL_SIZE;
        if (originY >= level.getMaxBuildHeight() || originY + AtmosphereGridLayout.CELL_SIZE <= level.getMinBuildHeight()) {
            return 0;
        }
        ChunkState state = ensureImported(level, AtmosphereGridLayout.chunkCoordinate(key.x()),
            AtmosphereGridLayout.chunkCoordinate(key.z()));
        if (state == null) return -1;
        var facts = ForgeTerrainFacts.get(state.chunk);
        int base = sharedCapacity(state.readable, facts, key.x(), key.y(), key.z(),
            () -> scanCell(level, state.chunk, key.x(), key.y(), key.z(), AtmosphereGrid.CELL_SIZE),
            AtmosphereGridLayout::capacityForAirBlocks);
        return state.thermalReadable?thermalCapacity(level,key,base):base;
    }

    private int smokeCapacityAt(ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
        if (level == null || !level.dimension().equals(key.dimension())) return -1;
        long originY = (long) key.y() * SmokeGridLayout.CELL_SIZE;
        if (originY >= level.getMaxBuildHeight()
            || originY + SmokeGridLayout.CELL_SIZE <= level.getMinBuildHeight()) return 0;
        ChunkState state = ensureImported(level, SmokeGridLayout.chunkCoordinate(key.x()),
            SmokeGridLayout.chunkCoordinate(key.z()));
        if (state == null) return -1;
        var facts = ForgeTerrainFacts.get(state.chunk);
        int base = sharedCapacity(state.smokeReadable, facts, key.x(), key.y(), key.z(),
            () -> scanCell(level, state.chunk, key.x(), key.y(), key.z(), SmokeGridLayout.CELL_SIZE),
            SmokeGridLayout::capacityForAirBlocks);
        return state.thermalReadable?thermalCapacity(level,key,base):base;
    }

    private int materialCapacityAt(
        ServerLevel level,
        AtmosphereMaterial material,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key
    ) {
        if (level == null || !level.dimension().equals(key.dimension())) return -1;
        int size = material.cellSize();
        long originY = (long) key.y() * size;
        if (originY >= level.getMaxBuildHeight() || originY + size <= level.getMinBuildHeight()) return 0;
        ChunkState state = ensureImported(level, material.chunkCoordinate(key.x()), material.chunkCoordinate(key.z()));
        if (state == null) return -1;
        var facts = ForgeTerrainFacts.get(state.chunk);
        int base = sharedCapacity(state.materialReadable.contains(material), facts, key.x(), key.y(), key.z(),
            () -> scanCell(level, state.chunk, key.x(), key.y(), key.z(), size),
            material::capacityForAirBlocks);
        return state.thermalReadable?thermalCapacity(level,key,base):base;
    }

    /**
     * The production seam every one of Vapor/Smoke/material capacity lookups funnels through:
     * an unreadable grid returns -1 regardless of what another grid has already warmed into the
     * shared {@code facts} cache (so a warmed cache never authorizes an unreadable grid's capacity
     * or downward transfer), and a readable grid derives its own capacity from the shared terrain
     * facts, scanning (and caching) only when those facts are not already known.
     */
    static int sharedCapacity(
        boolean readable,
        TerrainFactsCache facts,
        int cellX,
        int cellY,
        int cellZ,
        Supplier<TerrainFactsCache.Scan> scan,
        IntUnaryOperator capacityForAirBlocks
    ) {
        if (!readable) return -1;
        int air = facts.emptyBlockCount(cellX, cellY, cellZ, scan);
        return capacityForAirBlocks.applyAsInt(air);
    }

    private static TerrainFactsCache.Scan scanCell(
        ServerLevel level,
        LevelChunk chunk,
        int cellX,
        int cellY,
        int cellZ,
        int size
    ) {
        int air = 0;
        boolean bedrock = false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 0; y < size; y++) {
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    pos.set(cellX * size + x, cellY * size + y, cellZ * size + z);
                    if (level.isInWorldBounds(pos)) {
                        var block = chunk.getBlockState(pos);
                        if (ForgeCapacityBlockClassifier.isEmptySpace(block)) air++;
                        if (ForgeCapacityBlockClassifier.blocksDownwardTransfer(block)) bedrock = true;
                    }
                }
            }
        }
        return new TerrainFactsCache.Scan(air, bedrock);
    }

    private boolean canTransferDown(
        MinecraftServer server,
        AtmosphereGrid.CellKey<ResourceKey<Level>> source,
        AtmosphereGrid.CellKey<ResourceKey<Level>> destination,
        boolean smoke
    ) {
        if (destination.y() >= source.y()) return true;
        ServerLevel level = server.getLevel(source.dimension());
        if (level == null || !source.dimension().equals(destination.dimension())) return false;
        int capacity = smoke ? smokeCapacityAt(level, source) : capacityAt(level, source);
        if (capacity < 0) return false;
        ChunkState state = chunks.get(new ChunkKey(source.dimension(),
            (smoke ? SmokeGridLayout.chunkCoordinate(source.x()) : AtmosphereGridLayout.chunkCoordinate(source.x())),
            (smoke ? SmokeGridLayout.chunkCoordinate(source.z()) : AtmosphereGridLayout.chunkCoordinate(source.z()))));
        if (state == null) return false;
        int bedrock = ForgeTerrainFacts.get(state.chunk).downwardBarrier(source.x(), source.y(), source.z());
        return bedrock == 0;
    }

    private boolean canMaterialTransferDown(
        MinecraftServer server,
        AtmosphereMaterial material,
        AtmosphereGrid.CellKey<ResourceKey<Level>> source,
        AtmosphereGrid.CellKey<ResourceKey<Level>> destination
    ) {
        if (!source.dimension().equals(destination.dimension())) return false;
        if (destination.y() >= source.y()) return true;
        ServerLevel level = server.getLevel(source.dimension());
        if (level == null || materialCapacityAt(level, material, source) < 0) return false;
        ChunkState state = chunks.get(new ChunkKey(source.dimension(), material.chunkCoordinate(source.x()),
            material.chunkCoordinate(source.z())));
        return state != null
            && ForgeTerrainFacts.get(state.chunk).downwardBarrier(source.x(), source.y(), source.z()) == 0;
    }

    /**
     * MINECRAFT-1 (B1): Vapor's preferred resting height (home), per dimension. Overworld uses the
     * existing rainCloudHeight; the Nether and End have no rain clouds, so they get their own
     * configured cloudline instead.
     */
    private int vaporHome(ServerLevel level) {
        var vapor = tuning().vapor();
        if (level.dimension() == Level.NETHER) return vapor.netherCloudlineHeight();
        if (level.dimension() == Level.END) return level.getMaxBuildHeight() - vapor.endCloudlineBlocksBelowTop();
        return vapor.rainCloudHeight();
    }

    /**
     * MINECRAFT-1 (B1): moves {@code driftFraction} of the cell's amount toward (if thin) or away
     * from (if dense) its material's home, split up/down by {@link PreferredHeightDrift}. Runs in
     * beforeSpread, independent of the later equalization step. Any amount that can't be delivered
     * (no room, or the downward barrier blocks it) simply stays in the source cell.
     */
    private void applyPreferredHeightDrift(
        MinecraftServer server,
        AtmosphereGrid<ResourceKey<Level>> target,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key,
        int cellSize,
        java.util.function.ToIntBiFunction<ServerLevel, BlockPos> homeAt,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt,
        BiPredicate<AtmosphereGrid.CellKey<ResourceKey<Level>>,
            AtmosphereGrid.CellKey<ResourceKey<Level>>> canTransferDownBarrier
    ) {
        if (!DimensionAtmosphereConfigs.forDimension(key.dimension()).honorPreferredAltitude()) return;
        ServerLevel level = server.getLevel(key.dimension());
        var cell = target.get(key);
        int capacity = capacityAt.applyAsInt(key);
        if (level == null || cell == null || capacity <= 0) return;
        var movement = tuning().verticalMovement();
        // home, deadBand and w are all specified in blocks; compare against the cell's own
        // origin in block units too, rather than converting home down to cell units, so a
        // configured deadBand of N blocks stays exactly N blocks regardless of cellSize.
        int middle = cellSize / 2;
        BlockPos center = new BlockPos(key.x()*cellSize+middle,key.y()*cellSize+middle,key.z()*cellSize+middle);
        int home = homeAt.applyAsInt(level,center);
        int y = cellOriginY(key.y(), cellSize);
        var split = target == grid
            ? PreferredHeightDrift.vaporSplit(home, y, cell.amount(), capacity, movement.w(), movement.deadBand(),
                movement.driftFraction(), movement.vaporHomeBias(), level.random.nextDouble())
            : PreferredHeightDrift.split(home, y, cell.amount(), capacity,
                movement.w(), movement.deadBand(), movement.driftFraction());
        if (split.up() > 0) {
            var upKey = new AtmosphereGrid.CellKey<>(key.dimension(), key.x(), key.y() + 1, key.z());
            transferPreferredHeightDrift(target, key, upKey, split.up(), capacityAt);
        }
        if (split.down() > 0) {
            var downKey = new AtmosphereGrid.CellKey<>(key.dimension(), key.x(), key.y() - 1, key.z());
            if (canTransferDownBarrier.test(key, downKey)) {
                transferPreferredHeightDrift(target, key, downKey, split.down(), capacityAt);
            }
        }
    }

    /**
     * MINECRAFT-1 (B1): the block Y of a cell's own origin, for comparing against a home/deadBand
     * that are both specified in blocks. Package-private and Minecraft-free so the unit
     * conversion itself — not just {@link PreferredHeightDrift}'s formula — is directly testable.
     */
    static int cellOriginY(int cellY, int cellSize) {
        return cellY * cellSize;
    }

    private void transferPreferredHeightDrift(
        AtmosphereGrid<ResourceKey<Level>> target,
        AtmosphereGrid.CellKey<ResourceKey<Level>> source,
        AtmosphereGrid.CellKey<ResourceKey<Level>> destination,
        int amount,
        ToIntFunction<AtmosphereGrid.CellKey<ResourceKey<Level>>> capacityAt
    ) {
        int destinationCapacity = capacityAt.applyAsInt(destination);
        if (destinationCapacity <= 0) return;
        var sourceCell = target.get(source);
        if (sourceCell == null) return;
        var destinationCell = target.get(destination);
        int destinationAmount = destinationCell == null ? 0 : destinationCell.amount();
        int moved = Math.min(amount, Math.max(0, destinationCapacity - destinationAmount));
        if (moved <= 0) return;
        target.set(source, sourceCell.amount() - moved, serverTicks, capacityAt.applyAsInt(source));
        target.set(destination, destinationAmount + moved, serverTicks, destinationCapacity);
        target.recordTransfer(source, destination, moved);
    }

    boolean readyForGeneration(ChunkKey key, LevelChunk chunk) {
        var state = chunks.get(key);
        return state != null && state.chunk == chunk;
    }

    private void importPendingChunks(MinecraftServer server) {
        var deferred = new LinkedHashMap<ChunkKey, LevelChunk>();
        var iterator = pendingLoads.entrySet().iterator();
        int examined = 0;
        while (iterator.hasNext() && examined++ < tuning().runtime().maxChunkImportsPerTick() && importsRemaining > 0) {
            var entry = iterator.next();
            ChunkKey key = entry.getKey();
            LevelChunk expected = entry.getValue();
            iterator.remove();
            ServerLevel level = server.getLevel(key.dimension());
            if (level == null) {
                continue;
            }
            if (level.getChunkSource().getChunkNow(key.x(), key.z()) == null) {
                deferred.put(key, expected);
                continue;
            }
            ensureImported(level, key.x(), key.z());
        }
        pendingLoads.putAll(deferred);
    }

    private ChunkState ensureImported(ServerLevel level, int chunkX, int chunkZ) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (chunk == null) {
            return null;
        }
        ChunkKey key = new ChunkKey(level.dimension(), chunkX, chunkZ);
        ChunkState previous = chunks.get(key);
        if (previous != null && previous.chunk == chunk) {
            return previous;
        }
        if (importsRemaining <= 0) {
            pendingLoads.put(key, chunk);
            return null;
        }
        importsRemaining--;
        if (previous != null) {
            // Normal unloading already persisted it; never merge two chunk incarnations.
            flushChunkBeforeEviction(key);
            previous.cells.keySet().forEach(grid::remove);
            previous.smokeCells.keySet().forEach(smokeGrid::remove);
            // Material eviction is folded into reimportMaterialCells below so the old
            // incarnation's eviction and the new incarnation's import for the same material run
            // back-to-back as one seam -- see that method's Javadoc.
            // MINECRAFT-435: this chunk instance is being replaced WITHOUT an intervening
            // onChunkUnload callback (that path already calls clearScanCursors itself) -- any
            // resumable per-chunk state keyed by this position (section cursors, accumulated
            // portal positions, pending emission/transfer queues, hook-completion flags) still
            // describes the OLD chunk incarnation and must never resume against the new one.
            clearScanCursors(key);
            // MINECRAFT-436 review (sixth round): the new ChunkState below always gets a fresh,
            // process-wide-unique incarnation token, so its cross-tick cell-cache freshness key
            // always differs from the old incarnation's -- no explicit cache eviction is needed
            // here for correctness (an incarnation mismatch alone forces a rebuild). Freeing the
            // old incarnation's now-unreachable shared-cache entry here is still worthwhile
            // hygiene, not a correctness requirement, so it is done unconditionally below for both
            // this path and the normal unload path via dropSharedChunkCellCache.
            dropSharedChunkCellCache(key);
        }
        ChunkState state = new ChunkState(chunk, nextIncarnation++);
        chunks.put(key, state);
        packRules.chunk(key,true);
        pendingLoads.remove(key, chunk);
        try {
            thermal.restore(level.dimension(),ForgeThermalStorage.read(chunk),serverTicks);
        } catch(IllegalStateException failure){
            state.thermalReadable=false;
            thermal.removeChunk(key.dimension(),key.x(),key.z());
            LOGGER.warn("Skipping thermal simulation for chunk {} in {}: {}",chunk.getPos(),level.dimension().location(),failure.getMessage());
        }
        try {
            for (AtmosphereChunkData.Cell cell : ForgeAtmosphereStorage.read(chunk)) {
                var cellKey = new AtmosphereGrid.CellKey<>(level.dimension(), cell.x(), cell.y(), cell.z());
                state.cells.put(cellKey, cell);
                grid.restorePersisted(new AtmosphereGrid.Cell<>(cellKey, cell.amount(), 0, Long.MIN_VALUE, serverTicks), serverTicks);
            }
        } catch (IllegalStateException exception) {
            state.readable = false;
            LOGGER.warn("Skipping atmospheric simulation for chunk {} in {}: {}", chunk.getPos(),
                level.dimension().location(), exception.getMessage());
        }
        try {
            for (SmokeChunkData.Cell cell : ForgeSmokeStorage.read(chunk)) {
                var cellKey = new AtmosphereGrid.CellKey<>(level.dimension(), cell.x(), cell.y(), cell.z());
                state.smokeCells.put(cellKey, cell);
                smokeGrid.restorePersisted(new AtmosphereGrid.Cell<>(
                    cellKey, cell.amount(), 0, Long.MIN_VALUE, serverTicks), serverTicks);
            }
        } catch (IllegalStateException exception) {
            state.smokeReadable = false;
            LOGGER.warn("Skipping smoke simulation for chunk {} in {}: {}", chunk.getPos(),
                level.dimension().location(), exception.getMessage());
        }
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            Map<AtmosphereGrid.CellKey<ResourceKey<Level>>, MaterialChunkData.Cell> previousMaterialCells =
                previous == null ? null : previous.materialCells.get(material);
            try {
                reimportMaterialCells(materialGrids.get(material), level.dimension(), chunk, material,
                    previousMaterialCells, state.materialCells.get(material), serverTicks);
            } catch (IllegalStateException exception) {
                state.materialReadable.remove(material);
                LOGGER.warn("Skipping {} simulation for chunk {} in {}: {}", material.id(), chunk.getPos(),
                    level.dimension().location(), exception.getMessage());
            }
        }
        return state;
    }

    /**
     * MINECRAFT-437 review follow-up: the material-persistence half of {@link #ensureImported}'s
     * old-incarnation-swap sequence for one material -- evict the old incarnation's cells (if any)
     * from the live grid, then import the new incarnation's own stored cells via
     * {@link ForgeMaterialStorage#read} and restore them into the grid. Extracted as a standalone
     * method operating on real production types ({@link AtmosphereGrid}, {@link ChunkAccess},
     * {@link ForgeMaterialStorage}) with no {@code ChunkState}/{@code LevelChunk}/
     * {@code ServerLevel} dependency, so {@code MaterialIncarnationSwapSeamTest} can call it
     * directly with two {@code ProtoChunk}-backed incarnations at the same coordinates -- this
     * repo's test suite has no {@code ServerLevel} stand-in to drive {@link #ensureImported} itself
     * end to end (see {@code ForgeAtmospherePrototypeFreezeGateTest}'s class Javadoc), so the global
     * {@link #flushDirtyChunks}/{@link #flushSmokeDirtyChunks}/{@link #flushMaterialDirtyChunks}
     * calls that precede this swap in {@code ensureImported} (and already persist a dirty old
     * incarnation before it is evicted) remain covered separately: by this method's caller for
     * wiring, and by {@code MaterialDirtyChunkCollectorTest}/
     * {@code ForgeMaterialStorageProductionChunkTest} for the real collector and
     * {@code writeBatch} pieces that compose them.
     *
     * @param previousMaterialCells the old incarnation's persisted-cells map for this material, or
     *     {@code null} if there was no old incarnation at these coordinates (a first import)
     * @param newMaterialCells the new incarnation's (initially empty) persisted-cells map for this
     *     material, mutated in place exactly as production's inline import loop previously did
     */
    static void reimportMaterialCells(
        AtmosphereGrid<ResourceKey<Level>> materialGrid,
        ResourceKey<Level> dimension,
        ChunkAccess newChunk,
        AtmosphereMaterial material,
        Map<AtmosphereGrid.CellKey<ResourceKey<Level>>, MaterialChunkData.Cell> previousMaterialCells,
        Map<AtmosphereGrid.CellKey<ResourceKey<Level>>, MaterialChunkData.Cell> newMaterialCells,
        long serverTicks
    ) {
        if (previousMaterialCells != null) {
            previousMaterialCells.keySet().forEach(materialGrid::remove);
        }
        for (MaterialChunkData.Cell cell : ForgeMaterialStorage.read(newChunk, material)) {
            var cellKey = new AtmosphereGrid.CellKey<>(dimension, cell.x(), cell.y(), cell.z());
            newMaterialCells.put(cellKey, cell);
            materialGrid.restorePersisted(new AtmosphereGrid.Cell<>(cellKey, cell.amount(), 0, Long.MIN_VALUE, serverTicks),
                serverTicks);
        }
    }

    private void flushChunkBeforeEviction(ChunkKey key) {
        flushDirtyChunks(key, Integer.MAX_VALUE);
        flushSmokeDirtyChunks(key, Integer.MAX_VALUE);
        flushMaterialDirtyChunks(key, Integer.MAX_VALUE);
        flushDirtyThermalChunks(key, Integer.MAX_VALUE,0);
    }

    private void flushDirtyThermalChunks(ChunkKey only,int limit,int minimumAge){
        if(only!=null){flushThermalChunk(only);return;}
        for(var key:thermal.dirtyBatch(limit,serverTicks,minimumAge))flushThermalChunk(new ChunkKey(key.dimension(),key.x(),key.z()));
    }
    private void flushThermalChunk(ChunkKey key){
        if(!thermal.dirtyChunk(key.dimension(),key.x(),key.z()))return;
        var state=chunks.get(key);
        if(state==null||!state.thermalReadable)return;
        // Immutable snapshot is safe for ordinary asynchronous serialization; this exact dirty
        // state is flushed again synchronously by the chunk-save barrier or explicit eviction.
        long started=ThermalField.PROFILE?System.nanoTime():0;
        try {
            ForgeThermalStorage.write(state.chunk,thermal.snapshot(key.dimension(),key.x(),key.z()));
            thermal.saved(key.dimension(),key.x(),key.z());
        } catch(IllegalStateException failure){
            state.thermalReadable=false;thermal.removeChunk(key.dimension(),key.x(),key.z());
            LOGGER.warn("Preserving unreadable thermal chunk {} in {}: {}",state.chunk.getPos(),key.dimension().location(),failure.getMessage());
        } finally {if(ThermalField.PROFILE)thermal.recordStorage(System.nanoTime()-started);}
    }

    private void discardEvictedDirtyKeys(ChunkKey key) {
        grid.drainDirtyChunk(key.dimension(), key.x(), key.z());
        smokeGrid.drainDirtyChunk(key.dimension(), key.x(), key.z());
        materialGrids.values().forEach(candidate -> candidate.drainDirtyChunk(key.dimension(), key.x(), key.z()));
    }

    private static Set<AtmosphereGrid.CellKey<ResourceKey<Level>>> takeDirty(
            AtmosphereGrid<ResourceKey<Level>> grid, ChunkKey only, int limit) {
        return only == null ? grid.drainDirtyKeys(limit) : grid.drainDirtyChunk(only.dimension(), only.x(), only.z());
    }

    private void flushDirtyChunks(ChunkKey only, int limit) {
        var updates = collectChangedCells(takeDirty(grid, only, limit),
            key -> new ChunkKey(key.dimension(), AtmosphereGridLayout.chunkCoordinate(key.x()),
                AtmosphereGridLayout.chunkCoordinate(key.z())),
            key -> {
                var state = chunks.get(key);
                return state == null || !state.readable ? null : state.cells;
            },
            key -> {
                var cell = grid.get(key);
                return cell == null ? 0 : cell.amount();
            }, AtmosphereChunkData.Cell::new);
        for (var entry : updates.entrySet()) {
            ChunkKey key = entry.getKey();
            ChunkState state = chunks.get(key);
            state.amountRevision++;
            try {
                ForgeAtmosphereStorage.applyChanges(state.chunk, entry.getValue());
            } catch (IllegalStateException exception) {
                state.readable = false;
                state.cells.keySet().forEach(grid::remove);
                LOGGER.warn("Preserving unreadable atmospheric data for chunk {} in {}: {}",
                    state.chunk.getPos(), key.dimension().location(), exception.getMessage());
            }
        }
    }

    private void flushSmokeDirtyChunks(ChunkKey only, int limit) {
        var updates = collectChangedCells(takeDirty(smokeGrid, only, limit),
            key -> new ChunkKey(key.dimension(), SmokeGridLayout.chunkCoordinate(key.x()),
                SmokeGridLayout.chunkCoordinate(key.z())),
            key -> {
                var state = chunks.get(key);
                return state == null || !state.smokeReadable ? null : state.smokeCells;
            },
            key -> {
                var cell = smokeGrid.get(key);
                return cell == null ? 0 : cell.amount();
            }, SmokeChunkData.Cell::new);
        for (var entry : updates.entrySet()) {
            ChunkKey key = entry.getKey();
            ChunkState state = chunks.get(key);
            state.smokeAmountRevision++;
            try {
                ForgeSmokeStorage.applyChanges(state.chunk, entry.getValue());
            } catch (IllegalStateException exception) {
                state.smokeReadable = false;
                state.smokeCells.keySet().forEach(smokeGrid::remove);
                LOGGER.warn("Preserving unreadable smoke data for chunk {} in {}: {}",
                    state.chunk.getPos(), key.dimension().location(), exception.getMessage());
            }
        }
    }

    /** Publish changed cells together so serializers see a coherent multi-material batch. */
    private void flushMaterialDirtyChunks(ChunkKey only, int limit) {
        Map<ChunkKey, Map<AtmosphereMaterial, List<MaterialChunkData.Cell>>> perChunkUpdates = new LinkedHashMap<>();
        var materials = AtmosphereMaterial.values();
        boolean bounded = only == null && limit != Integer.MAX_VALUE;
        int count = materials.length;
        int start = bounded && count != 0 ? Math.floorMod(materialDirtyCursor, count) : 0;
        for (int index = 0; index < count && limit > 0; index++) {
            AtmosphereMaterial material = materials[(start + index) % count];
            AtmosphereGrid<ResourceKey<Level>> materialGrid = materialGrids.get(material);
            var dirty = takeDirty(materialGrid, only, bounded ? Math.min(limit, DIRTY_KEYS_PER_GRID_PER_TICK) : limit);
            if (bounded) {
                limit -= dirty.size();
                materialDirtyCursor = (start + index + 1) % count;
            }
            Map<ChunkKey, List<MaterialChunkData.Cell>> updates = collectChangedCells(
                dirty,
                key -> new ChunkKey(key.dimension(), material.chunkCoordinate(key.x()),
                    material.chunkCoordinate(key.z())),
                key -> {
                    var state = chunks.get(key);
                    return state == null || !state.materialReadable.contains(material)
                        ? null : state.materialCells.get(material);
                },
                key -> {
                    var cell = materialGrid.get(key);
                    return cell == null ? 0 : cell.amount();
                }, MaterialChunkData.Cell::new);
            // MINECRAFT-436: bump this material's per-chunk amount revision (on ChunkState
            // itself, bounded by currently-loaded chunks -- see ChunkState.amountRevision's doc)
            // for every chunk this batch actually touched.
            for (ChunkKey touchedKey : updates.keySet()) {
                chunks.get(touchedKey).bumpMaterialAmountRevision(material);
            }
            for (var entry : updates.entrySet()) {
                perChunkUpdates.computeIfAbsent(entry.getKey(), unused -> new java.util.LinkedHashMap<>())
                    .put(material, entry.getValue());
            }
        }
        for (var entry : perChunkUpdates.entrySet()) {
            ChunkKey key = entry.getKey();
            ChunkState state = chunks.get(key);
            Map<AtmosphereMaterial, IllegalStateException> failures =
                ForgeMaterialStorage.applyChanges(state.chunk, entry.getValue());
            for (var failure : failures.entrySet()) {
                AtmosphereMaterial material = failure.getKey();
                state.materialReadable.remove(material);
                state.materialCells.get(material).keySet().forEach(materialGrids.get(material)::remove);
                LOGGER.warn("Preserving unreadable {} data for chunk {} in {}: {}", material.id(),
                    state.chunk.getPos(), key.dimension().location(), failure.getValue().getMessage());
            }
        }
    }

    @FunctionalInterface
    interface CellFactory<C> {
        C create(int x, int y, int z, int amount);
    }

    /** Group net changes by chunk. An absent or unreadable chunk returns no persisted map. */
    static <D, C extends ChunkCellIndex.Cell> Map<ChunkKey, List<C>> collectChangedCells(
            Iterable<AtmosphereGrid.CellKey<D>> dirtyKeys,
            Function<AtmosphereGrid.CellKey<D>, ChunkKey> owner,
            Function<ChunkKey, Map<AtmosphereGrid.CellKey<D>, C>> persistedFor,
            ToIntFunction<AtmosphereGrid.CellKey<D>> currentAmount, CellFactory<C> factory) {
        Map<ChunkKey, List<C>> changes = new LinkedHashMap<>();
        for (var key : dirtyKeys) {
            var chunk = owner.apply(key);
            var persisted = persistedFor.apply(chunk);
            if (persisted == null) continue;
            int amount = currentAmount.applyAsInt(key);
            var previous = persisted.get(key);
            if (amount == (previous == null ? 0 : previous.amount())) continue;
            C next = factory.create(key.x(), key.y(), key.z(), amount);
            if (amount == 0) persisted.remove(key);
            else persisted.put(key, next);
            changes.computeIfAbsent(chunk, ignored -> new ArrayList<>()).add(next);
        }
        return changes;
    }

    private static ChunkKey chunkKey(ServerLevel level, LevelChunk chunk) {
        return new ChunkKey(level.dimension(), chunk.getPos().x, chunk.getPos().z);
    }

    /**
     * MINECRAFT-435: scans {@code chunk} for Nether/End portal blocks, bounded to at most {@link
     * DynamicAtmosphereServerConfig.RuntimeTuning#maxScanSectionsPerCall} matching sections this
     * call -- see {@link #portalScanProgress}. Returns the completed scan once every section has
     * been visited since the last reset (memoized for the rest of this tick so a chunk visited by
     * both the OBSIDIAN_POWDER and NETHER_GAS hooks in the same tick is only actually re-scanned
     * once it needs to be), or empty if bounded work remains and the caller must report "not
     * done" so its producer schedule revisits this chunk.
     */
    private Optional<PortalChunkScanner.Scan> scanPortalsBounded(ServerLevel level, LevelChunk chunk) {
        ChunkKey key = chunkKey(level, chunk);
        PortalChunkScanner.Scan cached = portalScanCache.get(key);
        if (cached != null) return Optional.of(cached);
        var result = PortalChunkScanner.scan(chunk, portalScanProgress.get(key), tuning().runtime().maxScanSectionsPerCall());
        if (!result.exhausted()) {
            portalScanProgress.put(key, result.progress());
            return Optional.empty();
        }
        portalScanProgress.remove(key);
        portalScanCache.put(key, result.completedScan());
        return Optional.of(result.completedScan());
    }

    /**
     * MINECRAFT-436 review (sixth round): drops {@code key}'s entry from every channel's shared
     * cross-tick cell-list cache. Used on both a normal chunk unload and {@code ensureImported}
     * replacing a different {@code LevelChunk} incarnation at the same key -- purely as memory
     * hygiene (freeing a now-unreachable cached cell list promptly) rather than for correctness:
     * since the chunk that follows (a reload or a replacement) always gets a fresh {@code
     * ChunkState} with a new, process-wide-unique {@code incarnation} token (see that field's
     * doc), a stale cache entry here can never match it, so a rebuild is guaranteed regardless of
     * whether this method runs at all.
     *
     * <p>Earlier revisions of this fix tried to preserve correctness by bumping or clearing a
     * separate, persistent per-coordinate revision map (first only on replacement, then on unload
     * too) -- but a persistent map keyed by every coordinate ever unloaded, never shrinking, grew
     * without bound over a server's lifetime, which a later review correctly rejected. Moving the
     * revision (and the new incarnation token) onto {@code ChunkState} itself instead -- live,
     * currently-tracked state that is already removed on unload -- gets genuine global uniqueness
     * with no persistent per-coordinate bookkeeping of any kind: memory is bounded by
     * currently-loaded chunks, the same as {@code chunks} itself.
     */
    private void dropSharedChunkCellCache(ChunkKey key) {
        thermal.removeChunk(key.dimension(),key.x(),key.z());
        chunkCellCache.remove(key);
        smokeChunkCellCache.remove(key);
        for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
            materialChunkCellCaches.get(material).remove(key);
        }
    }

    record ChunkKey(ResourceKey<Level> dimension, int x, int z) {
    }

    static final class DumpReport {
        int vapor;
        int smoke;
        int unreadable;
        final Map<AtmosphereMaterial, Integer> materials = new java.util.LinkedHashMap<>();
    }

    private static final class ChunkState {
        private final LevelChunk chunk;
        private final Map<AtmosphereGrid.CellKey<ResourceKey<Level>>, AtmosphereChunkData.Cell> cells = new LinkedHashMap<>();
        private final Map<AtmosphereGrid.CellKey<ResourceKey<Level>>, SmokeChunkData.Cell> smokeCells = new LinkedHashMap<>();
        private final Map<AtmosphereMaterial,
            Map<AtmosphereGrid.CellKey<ResourceKey<Level>>, MaterialChunkData.Cell>> materialCells =
                new java.util.LinkedHashMap<>();
        private final Set<AtmosphereMaterial> materialReadable = new HashSet<>(List.of(AtmosphereMaterial.values()));
        private boolean readable = true;
        private boolean smokeReadable = true;
        private boolean thermalReadable = true;
        /**
         * MINECRAFT-436 review (sixth round): a process-wide-unique token assigned once when this
         * {@code ChunkState} is created (see {@code ensureImported}'s {@code nextIncarnation}),
         * stored ONLY here -- on live, currently-tracked chunk state that is itself removed on
         * unload -- rather than in a separate map keyed by coordinate that would otherwise have to
         * either leak forever (to stay correct across an unload/reload) or be bounded (and risk
         * exactly the staleness bug incarnation tokens exist to prevent). Two different {@code
         * ChunkState} instances -- whether from an in-place replacement or an unload followed by a
         * later reload -- always get different incarnations, with no persistent per-coordinate
         * bookkeeping at all: memory is bounded by currently-loaded chunks, the same as {@code
         * chunks} itself.
         */
        private final long incarnation;
        /**
         * Bumped by {@code flushDirtyChunks} exactly when a cell in this chunk is found genuinely
         * amount-dirty (never merely touched) -- the within-incarnation half of this chunk's
         * cross-tick cell-cache freshness key (paired with {@link #incarnation} and {@code
         * ForgeTerrainFacts#generation}). Safe to start at 0 and reset implicitly to 0 for every
         * new incarnation (a fresh field on a fresh object), since {@link #incarnation} alone
         * already distinguishes this chunk's data from any earlier incarnation's.
         */
        private long amountRevision;
        private long smokeAmountRevision;
        private final Map<AtmosphereMaterial, Long> materialAmountRevisions = new java.util.LinkedHashMap<>();

        private ChunkState(LevelChunk chunk, long incarnation) {
            this.chunk = chunk;
            this.incarnation = incarnation;
            for (AtmosphereMaterial material : AtmosphereMaterial.values()) {
                materialCells.put(material, new LinkedHashMap<>());
            }
        }

        private long materialAmountRevision(AtmosphereMaterial material) {
            return materialAmountRevisions.getOrDefault(material, 0L);
        }

        private void bumpMaterialAmountRevision(AtmosphereMaterial material) {
            materialAmountRevisions.merge(material, 1L, Long::sum);
        }
    }

    private AtmosphereGrid.CellKey<ResourceKey<Level>> cellKey(ServerLevel level, BlockPos pos) {
        return new AtmosphereGrid.CellKey<>(
            level.dimension(),
            AtmosphereGrid.cellCoordinate(pos.getX()),
            AtmosphereGrid.cellCoordinate(pos.getY()),
            AtmosphereGrid.cellCoordinate(pos.getZ())
        );
    }

    private AtmosphereGrid.CellKey<ResourceKey<Level>> smokeCellKey(ServerLevel level, BlockPos pos) {
        return new AtmosphereGrid.CellKey<>(level.dimension(),
            SmokeGridLayout.cellCoordinate(pos.getX()),
            SmokeGridLayout.cellCoordinate(pos.getY()),
            SmokeGridLayout.cellCoordinate(pos.getZ()));
    }

    private AtmosphereGrid.CellKey<ResourceKey<Level>> materialCellKey(
        ServerLevel level,
        AtmosphereMaterial material,
        BlockPos pos
    ) {
        return new AtmosphereGrid.CellKey<>(level.dimension(),
            material.cellCoordinate(pos.getX()), material.cellCoordinate(pos.getY()),
            material.cellCoordinate(pos.getZ()));
    }

    private BlockPos materialCellOrigin(
        AtmosphereMaterial material,
        AtmosphereGrid.CellKey<ResourceKey<Level>> key
    ) {
        return new BlockPos(key.x() * material.cellSize(), key.y() * material.cellSize(),
            key.z() * material.cellSize());
    }

    private enum SourceKind {
        HIGH_TERRAIN,
        RAIN_CLOUD,
        DARK_GROUND,
        SNOW_ICE,
        RAIN_GROUND
    }

    private record SourceKey(SourceKind kind, ResourceKey<Level> dimension, BlockPos pos) {
    }
}
