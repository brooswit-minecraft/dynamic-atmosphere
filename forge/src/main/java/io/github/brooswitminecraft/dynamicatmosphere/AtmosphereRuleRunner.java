package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import static io.github.brooswitminecraft.dynamicatmosphere.AtmospherePack.Family.*;

final class AtmosphereRuleRunner {
    private final ForgeAtmospherePrototype runtime;
    /** Rules that move color. They wait in a list of their own, so they never take a turn from the rules in {@link #scheduled}. */
    private static final Set<AtmospherePack.Family> COLOR_FAMILIES = Set.of(ATMOSPHERE_TO_ESSENCE, ESSENCE_TO_FLOWER, ATMOSPHERE_TO_WOOL);
    static final int CHECKS_PER_TICK = 128, COLOR_CHECKS_PER_TICK = 64;
    private final List<Scheduled> scheduled = new ArrayList<>();
    private final List<Scheduled> colorRules = new ArrayList<>();
    private final Map<net.minecraft.world.entity.EntityType<?>,List<AtmospherePack.Rule>> livingRules = new HashMap<>();
    private final Map<Integer, List<AtmospherePack.Rule>> sheepRules = new HashMap<>(); // by interval
    private final Map<net.minecraft.world.entity.EntityType<?>,List<AtmospherePack.Rule>> deathRules = new HashMap<>();
    private final Map<String, Map<Block, List<AtmospherePack.Rule>>> blockEvents = new HashMap<>();
    private final Map<ResourceKey<GameEvent>, List<AtmospherePack.Rule>> gameEvents = new HashMap<>();
    private final Map<String, List<AtmospherePack.Rule>> events = new HashMap<>();
    private final Map<AtmospherePack.Rule, LinkedHashMap<Object,Long>> cooldowns = new HashMap<>();
    private final Map<Block, List<AtmospherePack.WorldgenRule>> blockSources = new HashMap<>();
    private final LinkedHashMap<ForgeAtmospherePrototype.ChunkKey, LevelChunk> seedQueue =
        new LinkedHashMap<>();
    private static final net.minecraft.core.Direction[] FACES = net.minecraft.core.Direction.values();
    // Each cold capacity lookup can visit every block of a 4^3 cell. A plant can probe
    // its own cell and six neighbors; repeated reads of a selected cell are cached.
    static final int GENERATION_DEBT_COST = (1+6)*64+16;
    static int generationDebtAttempts(int remaining) { return Math.max(0,remaining)/GENERATION_DEBT_COST; }
    private final Map<net.minecraft.resources.ResourceLocation, WorldgenCloud> cloudLayers = new HashMap<>();
    private List<WorldgenCloud> clouds = List.of();
    private int first, firstColorRule;
    private long tick;
    private boolean quiet;

    AtmosphereRuleRunner(ForgeAtmospherePrototype runtime) { this.runtime = runtime; }

    /** A rule has a fixed interval, so insertion order is also service order. */
    private static final class Scheduled {
        final AtmospherePack.Rule rule;
        final LinkedHashMap<Object, Long> waiting = new LinkedHashMap<>();
        Scheduled(AtmospherePack.Rule rule) { this.rule = rule; }
        int interval() {
            if (rule.interval() != 0) return rule.interval();
            var defaults = DynamicAtmosphereServerConfig.snapshot().runtime();
            return rule.trigger().startsWith("sampled") ? defaults.producerIntervalTicks() : defaults.gameplayIntervalTicks();
        }
        boolean visitsChunks() { return rule.trigger().startsWith("sampled") || rule.trigger().equals("recorded"); }
        void track(Object key,long tick) { waiting.putIfAbsent(key,tick); }
    }
    void configure(AtmospherePack.Snapshot pack, long now) {
        scheduled.clear();
        colorRules.clear();
        blockSources.clear();
        clouds = pack.clouds();
        cloudLayers.clear();
        for (var cloud : clouds) cloudLayers.put(cloud.id(),cloud);
        events.clear();
        gameEvents.clear();
        blockEvents.clear();
        livingRules.clear();
        deathRules.clear();
        sheepRules.clear();
        cooldowns.clear();
        tick = now;
        for (var rule : pack.worldgen()) for (var id : rule.blocks())
            blockSources.computeIfAbsent(BuiltInRegistries.BLOCK.get(id), unused -> new ArrayList<>()).add(rule);
        for (var rule : pack.rules()) {
            if (rule.family() == ATMOSPHERE_TO_WOOL)
                sheepRules.computeIfAbsent(rule.interval(), unused -> new ArrayList<>()).add(rule);
            if (rule.trigger().startsWith("sampled") || Set.of("cell","recorded").contains(rule.trigger()))
                (COLOR_FAMILIES.contains(rule.family()) ? colorRules : scheduled).add(new Scheduled(rule));
            else if (rule.family() == BLOCK_TO_ATMOSPHERE) {
                blockEvents.computeIfAbsent(rule.trigger(), unused -> new HashMap<>())
                    .computeIfAbsent(BuiltInRegistries.BLOCK.get(rule.target()), unused -> new ArrayList<>()).add(rule);
            } else if (rule.family() == LIVING_ENTITY_TO_ATMOSPHERE) {
                livingRules.computeIfAbsent(BuiltInRegistries.ENTITY_TYPE.get(rule.target()), unused -> new ArrayList<>()).add(rule);
            } else if (rule.family() == ENTITY_DEATH_TO_ATMOSPHERE) {
                deathRules.computeIfAbsent(BuiltInRegistries.ENTITY_TYPE.get(rule.target()), unused -> new ArrayList<>()).add(rule);
            } else if (rule.family() == WORLD_EVENT_TO_ATMOSPHERE && rule.worldEventSource().event() != null) {
                gameEvents.computeIfAbsent(rule.worldEventSource().event(), unused -> new ArrayList<>()).add(rule);
            } else events.computeIfAbsent(rule.trigger(), unused -> new ArrayList<>()).add(rule);
        }
    }

    List<net.minecraft.resources.ResourceLocation> scheduledRules() { return scheduled.stream().map(s -> s.rule.id()).toList(); }
    List<net.minecraft.resources.ResourceLocation> scheduledColorRules() { return colorRules.stream().map(s -> s.rule.id()).toList(); }

    void cell(String material, AtmosphereGrid.CellKey<ResourceKey<Level>> key,boolean added) {
        for (var rules : List.of(scheduled,colorRules)) for (var s : rules)
            if (s.rule.trigger().equals("cell") && s.rule.material().equals(material)) {
                if (added) s.track(key,tick); else s.waiting.remove(key);
            }
    }
    void chunk(ForgeAtmospherePrototype.ChunkKey key,boolean added) {
        for (var rules : List.of(scheduled,colorRules)) for (var s : rules)
            if (s.visitsChunks()) {
                if (added) s.track(key,tick); else s.waiting.remove(key);
            }
    }
    void tick(MinecraftServer server,long now) {
        tick = now;
        for (var map : cooldowns.values()) while (!map.isEmpty() && map.firstEntry().getValue() <= now) map.pollFirstEntry();
        if (!scheduled.isEmpty()) {
            int budget = CHECKS_PER_TICK; // Scheduled datapack checks share a separate budget from material spread.
            int start = Math.floorMod(first++,scheduled.size());
            for (int i=0; i<scheduled.size() && budget>0; i++) {
                var s = scheduled.get((i+start)%scheduled.size());
                while (budget>0 && serve(server,s,now)) budget--;
            }
        }
        firstColorRule = serveInTurn(colorRules.size(), firstColorRule, COLOR_CHECKS_PER_TICK,
            index -> serve(server,colorRules.get(index),now));
    }
    /** Runs the longest waiting check of a rule, or returns false when none is due. */
    private boolean serve(MinecraftServer server, Scheduled s, long now) {
        if (s.waiting.isEmpty() || now-s.waiting.firstEntry().getValue() < s.interval()) return false;
        Object key = s.waiting.pollFirstEntry().getKey();
        s.track(key,now);
        if (key instanceof ForgeAtmospherePrototype.ChunkKey chunk) sample(server,chunk,s.rule);
        else {
            @SuppressWarnings("unchecked") var cell = (AtmosphereGrid.CellKey<ResourceKey<Level>>) key;
            var level = server.getLevel(cell.dimension());
            if (level != null) runtime.applyCellRule(level, cell, s.rule);
        }
        return true;
    }
    /**
     * Serves due checks rule by rule until the budget is spent, and returns where the next pass goes on.
     * Only a rule that was served counts as a turn: rules with nothing due would otherwise hand theirs to
     * whichever rule comes after them, and every idle rule in a pack would slow the busy ones down.
     */
    static int serveInTurn(int rules, int first, int budget, java.util.function.IntPredicate serveNext) {
        int next = first;
        for (int i=0; i<rules && budget>0; i++) {
            int rule = Math.floorMod(first+i,rules);
            while (budget>0 && serveNext.test(rule)) {
                budget--;
                next = rule+1;
            }
        }
        return next;
    }
    void trackGeneration(ForgeAtmospherePrototype.ChunkKey key, LevelChunk chunk,
                         boolean newlyGenerated) {
        if (newlyGenerated) ForgeAtmosphereStorage.beginGeneratedChunk(chunk);
        var generation = ForgeAtmosphereStorage.generation(chunk);
        if (generation != null && generation.active() || ForgeAtmosphereStorage.seedCursor(chunk) != null)
            seedQueue.put(key, chunk);
    }

    void untrackGeneration(ForgeAtmospherePrototype.ChunkKey key, LevelChunk chunk) {
        seedQueue.remove(key, chunk);
    }

    void clearGeneration(boolean cancel) {
        if (cancel) seedQueue.values().forEach(chunk -> {
            if (ForgeAtmosphereStorage.seedCursor(chunk) != null) ForgeAtmosphereStorage.finishLegacyGeneration(chunk);
            // Explicit administrative reset cancels remaining work too, never regrants it.
            var generation = ForgeAtmosphereStorage.generation(chunk);
            if (generation != null) { generation.cancel(chunk.getSectionsCount()*4096); chunk.setUnsaved(true); }
        });
        seedQueue.clear();
    }

    void seedGeneratedChunks(MinecraftServer server) {
        if (seedQueue.isEmpty()) return;
        int remaining = 16384;
        int chunks = Math.min(16, seedQueue.size());
        while (chunks-- > 0 && remaining > 0) {
            var entry = seedQueue.pollFirstEntry();
            var key = entry.getKey();
            var chunk = entry.getValue();
            var level = server.getLevel(key.dimension());
            if (level == null) continue;
            if (!runtime.readyForGeneration(key, chunk) || level.getChunkSource().getChunkNow(key.x(), key.z()) != chunk) {
                seedQueue.put(key, chunk);
                continue;
            }
            var generation = ForgeAtmosphereStorage.generation(chunk);
            Integer legacy = ForgeAtmosphereStorage.seedCursor(chunk);
            if (generation == null && legacy == null || generation != null && generation.complete()) continue;
            if (generation != null && !generation.mayRetry(tick)) { seedQueue.put(key, chunk); continue; }
            int position = generation == null ? legacy : generation.cursor();
            int initialPosition = position;
            int end = chunk.getSectionsCount() * 4096;
            int budget = Math.min(remaining, 4096);
            int spent = 0;
            boolean cloudPending = generation == null ? position == 0 : !generation.cloudsDone();
            if (cloudPending) {
                int cost = clouds.stream().mapToInt(WorldgenCloud::seedCost).sum();
                // Leave at least one scan operation for a legacy cursor, which has no cloud flag.
                if (cost >= budget) { seedQueue.put(key, chunk); continue; }
                for (var cloud : clouds) cloud.seed(level, chunk, runtime);
                if (generation != null) { generation.finishClouds(); chunk.setUnsaved(true); }
                spent += cost;
            }
            boolean attemptedDebt=false, creditedDebt=false;
            // Charge the worst-case cold terrain scans, not just one operation per callback.
            if (generation != null) {
                int attempts = generationDebtAttempts(budget-spent);
                var credited = new java.util.HashSet<BlockPos>();
                int checked= generation.drain(attempts, (debtKey, amount) ->
                    creditGeneratedVapor(level, chunk, debtKey, amount, credited));
                attemptedDebt=checked>0;
                creditedDebt=!credited.isEmpty();
                spent += checked * GENERATION_DEBT_COST;
                if (!credited.isEmpty()) {
                    // Snapshot only these credited cells, never all unrelated dirty work in the chunk.
                    runtime.flushGenerationVapor(level, credited);
                    chunk.setUnsaved(true);
                }
            }
            var pos = new BlockPos.MutableBlockPos();
            while (position < end && spent < budget && (generation != null || !blockSources.isEmpty())) {
                int sectionIndex = chunk.getSectionsCount() - 1 - position / 4096;
                var section = chunk.getSection(sectionIndex);
                int offset = position % 4096;
                if (offset == 0 && !section.maybeHas(state -> blockSources.containsKey(state.getBlock())
                    || generation != null && WorldgenVaporSeed.isSource(state))
                    && (generation == null || !generation.hasOriginalsIn(position,position+4096))) {
                    position += 4096;
                    if (generation != null) generation.skip(position);
                    spent++;
                    continue;
                }
                int x = offset & 15, z = (offset >>> 4) & 15, y = 15 - (offset >>> 8);
                var state = section.getBlockState(x, y, z);
                var rules = blockSources.get(state.getBlock());
                int cost = 1 + (rules == null ? 0 : rules.size());
                if (spent + cost > budget) break;
                spent += cost;
                pos.set(key.x() * 16 + x, chunk.getMinBuildHeight() + sectionIndex * 16 + y, key.z() * 16 + z);
                if (generation != null) {
                    generation.advance(position, WorldgenVaporSeed.contribution(state), WorldgenVaporSeed.debtKey(chunk,pos,1));
                }
                position++;
                if (rules != null) for (var rule : rules) seedBlock(level, chunk, pos, rule);
            }
            remaining -= spent;
            if (generation != null) {
                if (!generation.finished() && position == end) {
                    generation.finishBlocks();
                    runtime.seedChunkConditions(level, chunk, key, false);
                }
                if (generation.active()) {
                    // Back off when destinations are blocked, not while useful debt is flowing.
                    if (attemptedDebt && !creditedDebt) generation.backoff(tick);
                    seedQueue.put(key,chunk);
                }
                if (position != initialPosition || cloudPending) chunk.setUnsaved(true);
            } else if (position < end && !blockSources.isEmpty()) {
                ForgeAtmosphereStorage.seedCursor(chunk, position);
                seedQueue.put(key, chunk);
            } else {
                // A cursor made before v2 has no original-block evidence and is never backfilled.
                runtime.seedChunkConditions(level, chunk, key, true);
                ForgeAtmosphereStorage.finishLegacyGeneration(chunk);
            }
        }
    }

    private int creditGeneratedVapor(ServerLevel level, LevelChunk chunk, int debtKey, int amount, java.util.Set<BlockPos> credited) {
        BlockPos source = WorldgenVaporSeed.debtPosition(chunk,debtKey);
        var here = runtime.packCell(level,source,WorldgenVaporSeed.MATERIAL);
        if (here.capacity() > 0) {
            int n = runtime.returnPack(level,source,WorldgenVaporSeed.MATERIAL,amount);
            if (n > 0) credited.add(source);
            return n;
        }
        // Water is credited at the water cell and never shifted. A luminous plant on
        // a cell edge may have air only across that edge. Stay within this chunk so
        // the credit and its durable debt are saved together.
        if ((debtKey & 1) == 0) return 0;
        for (var face : FACES) {
            BlockPos at = source.relative(face, AtmosphereGridLayout.CELL_SIZE);
            if (!inSeedChunk(level,chunk,at)) continue;
            if (runtime.packCell(level,at,WorldgenVaporSeed.MATERIAL).capacity() <= 0) continue;
            int n = runtime.returnPack(level,at,WorldgenVaporSeed.MATERIAL,amount);
            if (n > 0) { credited.add(at); return n; }
        }
        return 0;
    }

    private void seedBlock(ServerLevel level, LevelChunk chunk, BlockPos pos, AtmospherePack.WorldgenRule rule) {
        if (pos.getY() < rule.minY() || pos.getY() > rule.maxY()) return;
        if (rule.dimension() != null && !rule.dimension().equals(level.dimension().location())) return;
        if (rule.placement() == AtmospherePack.SeedPlacement.SURFACE_AIR
            && pos.getY() != chunk.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX() & 15, pos.getZ() & 15)) return;
        if (rule.chance() < 1 && level.random.nextDouble() >= rule.chance()) return;
        if (rule.biomeTag() != null && !level.getBiome(pos).is(rule.biomeTag())) return;
        if (rule.nearbyFluid() != null) {
            var tag = rule.nearbyFluid() == AtmospherePack.NearbyFluid.LAVA
                ? net.minecraft.tags.FluidTags.LAVA : net.minecraft.tags.FluidTags.WATER;
            boolean found = false;
            for (var face : FACES) {
                var neighbor = pos.relative(face);
                if (inSeedChunk(level, chunk, neighbor) && chunk.getFluidState(neighbor).is(tag)) {
                    found = true;
                    break;
                }
            }
            if (!found) return;
        }
        BlockPos target = pos;
        switch (rule.placement()) {
            case SURFACE_AIR, ABOVE_AIR, BELOW_AIR -> {
                target = rule.placement() == AtmospherePack.SeedPlacement.BELOW_AIR ? pos.below() : pos.above();
                if (!level.isInWorldBounds(target) || !chunk.getBlockState(target).isAir()) return;
            }
            case ADJACENT_AIR, ADJACENT_WATER, CAVE_MOUTH, CAVE_INTERIOR -> {
                target = null;
                int count = 0;
                for (var face : FACES) {
                    var neighbor = pos.relative(face);
                    if (!inSeedChunk(level, chunk, neighbor)) continue;
                    if (rule.placement() == AtmospherePack.SeedPlacement.ADJACENT_WATER) {
                        if (!chunk.getFluidState(neighbor).is(net.minecraft.tags.FluidTags.WATER)) continue;
                    } else if (!chunk.getBlockState(neighbor).isAir()) continue;
                    if (rule.placement() == AtmospherePack.SeedPlacement.CAVE_MOUTH
                        && !atCaveMouth(level, chunk, neighbor)) continue;
                    if (level.random.nextInt(++count) == 0) target = neighbor;
                }
                if (target == null) return;
                if (rule.placement() == AtmospherePack.SeedPlacement.CAVE_INTERIOR) {
                    int dx = target.getX()-pos.getX(), dy = target.getY()-pos.getY(), dz = target.getZ()-pos.getZ();
                    int distance = level.random.nextInt(9);
                    for (int i=0; i<distance; i++) {
                        var next = target.offset(dx,dy,dz);
                        if (!inSeedChunk(level,chunk,next) || !chunk.getBlockState(next).isAir()) break;
                        target = next;
                    }
                    if (!underCaveRoof(chunk,target)) return;
                }
            }
            case AT_BLOCK -> { }
        }
        if (rule.maxFullness() < Double.MAX_VALUE
            && runtime.fullness(level, target, rule.material()) >= rule.maxFullness()) return;
        runtime.emitPack(level, target, rule.material(), rule.amount());
    }

    private static boolean underCaveRoof(LevelChunk chunk, BlockPos pos) {
        return pos.getY() <= chunk.getHeight(Heightmap.Types.OCEAN_FLOOR,pos.getX() & 15,pos.getZ() & 15)-8;
    }

    private static boolean inSeedChunk(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        return (pos.getX() >> 4) == chunk.getPos().x && (pos.getZ() >> 4) == chunk.getPos().z
            && level.isInWorldBounds(pos);
    }

    /** Sheltered air connected to sky-visible air by a short horizontal opening. */
    private static boolean atCaveMouth(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        if (!level.dimensionType().hasSkyLight() || level.canSeeSky(pos)) return false;
        for (var face : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            for (int step = 1; step <= 4; step++) {
                var probe = pos.relative(face, step);
                if (!inSeedChunk(level, chunk, probe) || !chunk.getBlockState(probe).isAir()) break;
                if (level.canSeeSky(probe)) return true;
            }
        }
        return false;
    }

    private void sample(MinecraftServer server, ForgeAtmospherePrototype.ChunkKey key, AtmospherePack.Rule rule) {
        var level = server.getLevel(key.dimension());
        if (level == null) return;
        var chunk = level.getChunkSource().getChunkNow(key.x(),key.z());
        if (chunk == null) return;
        if (rule.family() == ATMOSPHERE_TO_WOOL) { WoolColors.restore(runtime,level,chunk,rule); return; }
        int x = level.random.nextInt(16), z = level.random.nextInt(16);
        if (rule.trigger().equals("sampled_cave")) {
            if (!level.dimension().equals(Level.OVERWORLD)) return;
            int top = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR,x,z)-8;
            if (top < level.getMinBuildHeight()) return;
            int y = level.getMinBuildHeight()+level.random.nextInt(top-level.getMinBuildHeight()+1);
            var pos = new BlockPos(key.x()*16+x,y,key.z()*16+z);
            var state = chunk.getBlockState(pos);
            if (state.is(BuiltInRegistries.BLOCK.get(rule.target())) && rule.matchesState(state)
                && runtime.fullness(level,pos,rule.material()) < .25)
                emit(level,pos,rule,GlobalPosKey.of(level,pos));
            return;
        }
        int y = rule.trigger().equals("sampled_volume") ? level.getMinBuildHeight()+level.random.nextInt(level.getHeight())
            : chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x,z);
        var pos = new BlockPos(key.x()*16+x,y,key.z()*16+z);
        if (!level.isInWorldBounds(pos)) return;
        var state = chunk.getBlockState(pos);
        if (state.is(BuiltInRegistries.BLOCK.get(rule.target())) && rule.matchesState(state))
            emit(level,pos,rule,GlobalPosKey.of(level,pos));
    }
    private record GlobalPosKey(ResourceKey<Level> dimension,BlockPos pos) {
        static GlobalPosKey of(ServerLevel level,BlockPos pos) { return new GlobalPosKey(level.dimension(),pos.immutable()); }
    }
    private void emit(ServerLevel level, BlockPos pos, AtmospherePack.Rule rule,Object source) {
        var map = cooldowns.get(rule);
        if (map != null && map.getOrDefault(source,0L)>tick) return;
        if (tryEmit(level, pos, rule, level.getDayTime()) && rule.cooldown() > 0)
            cooldowns.computeIfAbsent(rule,unused -> new LinkedHashMap<>()).put(source,tick+rule.cooldown());
    }

    private boolean tryEmit(ServerLevel level, BlockPos pos, AtmospherePack.Rule rule, long dayTime) {
        if (rule.chance() < 1 && level.random.nextDouble() >= rule.chance()) return false;
        BlockPos destination = pos;
        if (rule.cloudLayer() != null) {
            var cloud = cloudLayers.get(rule.cloudLayer());
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4,pos.getZ() >> 4);
            if (cloud == null || chunk == null) return false;
            destination = cloud.destination(level,chunk,pos);
            if (destination == null) return false;
        }
        return rule.exchange() == null ? runtime.emitPack(level,destination,rule.material(),rule.amount())
            : runtime.evaporate(level,pos,destination,rule,dayTime);
    }
    void explosion(ServerLevel level,BlockPos pos) {
        emitWorldEvent(level, pos, events.getOrDefault("explosion", List.of()));
    }

    void onGameEvent(VanillaGameEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level)) return;
        var rules = gameEvents.get(event.getVanillaEvent().unwrapKey().orElse(null));
        if (rules != null) emitWorldEvent(level, BlockPos.containing(event.getEventPosition()), rules);
    }

    private void emitWorldEvent(ServerLevel level, BlockPos pos, List<AtmospherePack.Rule> rules) {
        for (var rule : rules) {
            if (rule.worldEventSource().matches(level, pos)) emit(level, pos, rule, GlobalPosKey.of(level, pos));
        }
    }
    void fluidFlow(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (state.is(net.minecraft.world.level.block.Blocks.WATER)) blockEvent(level,pos,"fluid_flow",state,null);
    }

    /** A change made by a rule is that rule's whole effect, so it must not set off block events of its own. */
    boolean quietly(java.util.function.BooleanSupplier change) {
        boolean before = quiet;
        quiet = true;
        try {
            return change.getAsBoolean();
        } finally {
            quiet = before;
        }
    }

    void mutation(ServerLevel level,BlockPos pos,BlockState oldState,BlockState newState) {
        if (quiet || oldState == newState) return;
        if (oldState.getBlock() == newState.getBlock()) {
            blockEvent(level, pos, "state_changed", newState, oldState);
            return;
        }
        blockEvent(level, pos, "removed", oldState, null);
        blockEvent(level, pos, "placed", newState, null);
    }

    private void blockEvent(ServerLevel level, BlockPos pos, String event, BlockState state, BlockState previous) {
        var byBlock = blockEvents.get(event);
        if (byBlock == null) return;
        var rules = byBlock.get(state.getBlock());
        if (rules == null) return;
        for (var rule : rules) {
            if (rule.matchesState(state) && (previous == null || !rule.matchesState(previous)))
                emit(level, pos, rule, GlobalPosKey.of(level, pos));
        }
    }

    void onDeath(LivingDeathEvent event) {
        var victim = event.getEntity();
        if (event.isCanceled() || !(victim.level() instanceof ServerLevel level)) return;
        for (var rule : deathRules.getOrDefault(victim.getType(), List.of())) {
            if (rule.deathSource().matches(event.getSource(), victim.isInWater()))
                emit(level, victim.blockPosition(), rule, victim.getUUID());
        }
    }
    void onLivingTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity e) || !(e.level() instanceof ServerLevel level)) return;
        if (!e.isAlive() || e.isSpectator()) return;
        if (e instanceof Sheep sheep) for (var entry : sheepRules.entrySet()) {
            int every = entry.getKey() == 0 ? DynamicAtmosphereServerConfig.snapshot().runtime().gameplayIntervalTicks() : entry.getKey();
            if (Math.floorMod((long)e.tickCount + e.getId(),every) == 0) WoolColors.sheepTurn(runtime,level,sheep,entry.getValue());
        }
        var rules = livingRules.get(e.getType());
        if (rules == null) return;
        for (var rule : rules) {
            int interval = rule.interval() == 0 ? DynamicAtmosphereServerConfig.snapshot().runtime().producerIntervalTicks() : rule.interval();
            if (Math.floorMod((long)e.tickCount + e.getId(),interval) != 0) continue;
            var source = rule.livingSource();
            if (!source.motion(rule.trigger(),e.getX()-e.xo,e.getY()-e.yo,e.getZ()-e.zo,e.isSprinting())
                || !source.matches(level,e)) continue;
            emit(level,source.position(e),rule,e.getUUID());
        }
    }

    /** {@code paid} is what the cell already spent on this attempt; false gives all of it back. */
    static boolean perform(ServerLevel level, BlockPos origin, AtmospherePack.Rule rule, int paid) {
        if (rule.exchange()!=null) return rule.exchange().deposit(level,origin,rule,paid);
        if (rule.flowers()!=null) return rule.flowers().attempt(level,origin,AtmospherePack.current.colors(),rule.material());
        if (rule.family()==ATMOSPHERE_TO_WOOL) return WoolColors.recolorOne(level,origin,rule);
        if (rule.family()==ATMOSPHERE_TO_EFFECT_ENTITY) {
            var effect = BuiltInRegistries.MOB_EFFECT.wrapAsHolder(BuiltInRegistries.MOB_EFFECT.get(rule.target()));
            var box = new AABB(origin).expandTowards(3,3,3);
            boolean applied = false;
            boolean each = rule.exposure().costPerEntity();
            var material = each ? AtmosphereMaterial.fromId(rule.material()) : null;
            // The caller has paid for one entity. Each further one is paid for before it gets the effect.
            boolean paidAhead = true;
            for (var e : level.getEntitiesOfClass(LivingEntity.class,box, entity -> rule.exposure().matches(entity, box))) {
                if (!paidAhead && !(paidAhead = DynamicAtmosphereMod.consumeMaterial(level, material, origin, paid))) break;
                if (!e.addEffect(new MobEffectInstance(effect,rule.duration(),rule.amplifier(),
                    rule.exposure().ambient(), rule.exposure().particles(), rule.exposure().icon()))) continue;
                applied = true;
                paidAhead = !each;
            }
            if (applied && each && paidAhead) DynamicAtmosphereMod.emitMaterial(level, material, origin, paid);
            return applied;
        }
        if (rule.item() != null) return rule.item().drop(level, origin);
        if (rule.spawn() != null) return rule.spawn().attempt(level, origin, BuiltInRegistries.ENTITY_TYPE.get(rule.target()));
        if (!LoadedWriteNeighborhood.sourceReady(level,origin)) return false;
        int start = level.random.nextInt(64);
        // All 64 positions share one vapor cell, so it is looked up at most once.
        var vapor = com.google.common.base.Suppliers.memoize(() -> DynamicAtmosphereMod.vaporFullness(level,origin));
        for (int i=0;i<64;i++) {
            int index=(start+i)%64;
            var pos=origin.offset(index%4,index/16,index/4%4);
            if (!level.isInWorldBounds(pos)) continue;
            if (rule.family()==ATMOSPHERE_TO_BLOCK) {
                var state=level.getBlockState(pos);
                var deposition = rule.deposition();
                var block = BuiltInRegistries.BLOCK.get(rule.target());
                boolean settles = deposition.maxLayers() > 0;
                if (!(deposition.matchesInput(state, rule.match()) || settles && LayerExchange.isLayer(state, (LayeredBlock) block))
                    || !level.hasChunksAt(pos.offset(-1,-1,-1),pos.offset(1,1,1))
                    || !LoadedWriteNeighborhood.ready(level,pos)
                    || !deposition.matchesSite(level,pos,vapor::get)) continue;
                if (settles) {
                    // A place that can't take a layer leaves the look at the rest of the cell; a refused one ends it.
                    var layer = (LayeredBlock) block;
                    if (LayerExchange.side(level, pos, state, layer, deposition.maxLayers()).isEmpty()) continue;
                    return LayerExchange.add(level, pos, state, layer, deposition.maxLayers());
                }
                var next = deposition.result(state, deposition.output(state, block));
                if (next != null && next != state && next.canSurvive(level,pos))
                    return level.setBlockAndUpdate(pos,next);
            }
        }
        return false;
    }
}
