package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.Level;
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
    private final List<Scheduled> scheduled = new ArrayList<>();
    private final Map<String, List<AtmospherePack.Rule>> events = new HashMap<>();
    private final Map<AtmospherePack.Rule, LinkedHashMap<Object,Long>> cooldowns = new HashMap<>();
    private final Map<Block, List<AtmospherePack.Rule>> blockSources = new HashMap<>();
    private final LinkedHashMap<ForgeAtmospherePrototype.ChunkKey, LevelChunk> seedQueue =
        new LinkedHashMap<>();
    private static final int CHECKS_PER_PHASE = 8;
    enum BlockUse { PRESERVE, CONSUME }
    private static final int[] GENERATION_PHASES = {0, 6000, 12000, 18000};
    private int first;
    private long tick;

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
        void track(Object key,long tick) { waiting.putIfAbsent(key,tick); }
    }
    void configure(AtmospherePack.Snapshot pack, long now) {
        scheduled.clear();
        blockSources.clear();
        events.clear();
        cooldowns.clear();
        tick = now;
        for (var rule : pack.rules()) {
            if (rule.family() == BLOCK_TO_ATMOSPHERE)
                blockSources.computeIfAbsent(BuiltInRegistries.BLOCK.get(rule.target()), unused -> new ArrayList<>()).add(rule);
            if (rule.trigger().startsWith("sampled") || rule.trigger().equals("cell")) scheduled.add(new Scheduled(rule));
            else events.computeIfAbsent(rule.trigger(), unused -> new ArrayList<>()).add(rule);
        }
    }

    void cell(String material, AtmosphereGrid.CellKey<ResourceKey<Level>> key,boolean added) {
        for (var s : scheduled) if (s.rule.trigger().equals("cell") && s.rule.material().equals(material)) {
            if (added) s.track(key,tick); else s.waiting.remove(key);
        }
    }
    void chunk(ForgeAtmospherePrototype.ChunkKey key,boolean added) {
        for (var s : scheduled) if (s.rule.trigger().startsWith("sampled")) {
            if (added) s.track(key,tick); else s.waiting.remove(key);
        }
    }
    void tick(MinecraftServer server,long now) {
        tick = now;
        for (var map : cooldowns.values()) while (!map.isEmpty() && map.firstEntry().getValue() <= now) map.pollFirstEntry();
        if (scheduled.isEmpty()) return;
        int budget = AtmosphereGrid.MAX_SOURCES_PER_SPREAD;
        int start = Math.floorMod(first++,scheduled.size());
        for (int i=0; i<scheduled.size() && budget>0; i++) {
            var s = scheduled.get((i+start)%scheduled.size());
            while (budget>0 && !s.waiting.isEmpty() && now-s.waiting.firstEntry().getValue() >= s.interval()) {
                Object key = s.waiting.pollFirstEntry().getKey();
                s.track(key,now);
                budget--;
                if (key instanceof ForgeAtmospherePrototype.ChunkKey chunk) sample(server,chunk,s.rule);
                else {
                    @SuppressWarnings("unchecked") var cell = (AtmosphereGrid.CellKey<ResourceKey<Level>>) key;
                    var level = server.getLevel(cell.dimension());
                    if (level != null) runtime.applyCellRule(level, cell, s.rule);
                }
            }
        }
    }
    void trackGeneration(ForgeAtmospherePrototype.ChunkKey key, LevelChunk chunk,
                         boolean newlyGenerated) {
        if (newlyGenerated && ForgeAtmosphereStorage.seedCursor(chunk) == null)
            ForgeAtmosphereStorage.seedCursor(chunk, 0);
        if (ForgeAtmosphereStorage.seedCursor(chunk) != null) seedQueue.put(key, chunk);
    }

    void untrackGeneration(ForgeAtmospherePrototype.ChunkKey key, LevelChunk chunk) {
        seedQueue.remove(key, chunk);
    }

    void clearGeneration(boolean cancel) {
        if (cancel) seedQueue.values().forEach(chunk -> ForgeAtmosphereStorage.seedCursor(chunk, -1));
        seedQueue.clear();
    }

    void seedGeneratedChunks(MinecraftServer server) {
        if (seedQueue.isEmpty()) return;
        int remaining = 16384;
        var terrainSources = new IdentityHashMap<BlockState, List<ForgeAtmospherePrototype.SeedSource>>();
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
            Integer cursor = ForgeAtmosphereStorage.seedCursor(chunk);
            if (cursor == null) continue;
            int position = cursor;
            int end = chunk.getSectionsCount() * 4096;
            int budget = Math.min(remaining, 4096);
            int spent = 0;
            var pos = new BlockPos.MutableBlockPos();
            // Append the chunk-scale trials after the existing block cursor range. Old
            // partial scans resume at exactly the same block when upgrading.
            int finish = end + GENERATION_PHASES.length * CHECKS_PER_PHASE;
            while (position < finish && spent < budget) {
                if (position >= end) {
                    int phase = GENERATION_PHASES[(position - end) / CHECKS_PER_PHASE];
                    runtime.seedChunkConditions(level, chunk, key, phase);
                    position++;
                    spent += 4;
                    continue;
                }
                int sectionIndex = chunk.getSectionsCount() - 1 - position / 4096;
                var section = chunk.getSection(sectionIndex);
                int offset = position % 4096;
                if (offset == 0 && !section.maybeHas(state -> blockSources.containsKey(state.getBlock())
                        || !terrainSources.computeIfAbsent(state, ForgeAtmospherePrototype::seedSources).isEmpty())) {
                    position += 4096;
                    spent++;
                    continue;
                }
                int x = offset & 15, z = (offset >>> 4) & 15, y = 15 - (offset >>> 8);
                position++;
                spent++;
                var state = section.getBlockState(x, y, z);
                var block = state.getBlock();
                var terrain = terrainSources.computeIfAbsent(state, ForgeAtmospherePrototype::seedSources);
                var rules = blockSources.get(block);
                if (rules == null && terrain.isEmpty()) continue;
                pos.set(key.x() * 16 + x, chunk.getMinBuildHeight() + sectionIndex * 16 + y, key.z() * 16 + z);
                if (rules != null) spent += seedBlock(level, chunk, pos, block, rules);
                for (var source : terrain) {
                    // These terrain sources do not depend on the phase clock.
                    int trials = GENERATION_PHASES.length * CHECKS_PER_PHASE;
                    runtime.seedTerrain(level, pos, state, source, trials);
                    spent += trials;
                }
            }
            remaining -= spent;
            if (position < finish) {
                ForgeAtmosphereStorage.seedCursor(chunk, position);
                seedQueue.put(key, chunk);
            } else ForgeAtmosphereStorage.seedCursor(chunk, -1);
        }
    }

    private int seedBlock(ServerLevel level, LevelChunk chunk, BlockPos pos, Block block, List<AtmospherePack.Rule> rules) {
        // Run one simulated day ending at the current simulation tick. Keep historical
        // cooldowns local; only a cooldown still active after the final phase enters live state.
        long[] readyAt = null;
        GlobalPosKey source = null;
        int spent = 0;
        for (int phase : GENERATION_PHASES) {
            long simulatedTick = tick - 18000L + phase;
            for (int i = 0; i < rules.size(); i++) {
                if (!chunk.getBlockState(pos).is(block)) break;
                var rule = rules.get(i);
                spent += CHECKS_PER_PHASE;
                if (rule.cooldown() > 0) {
                    if (source == null) source = GlobalPosKey.of(level, pos);
                    var live = cooldowns.get(rule);
                    if (live != null && live.getOrDefault(source, Long.MIN_VALUE) > tick) continue;
                    if (readyAt != null && readyAt[i] > simulatedTick) continue;
                }
                for (int attempt = 0; attempt < CHECKS_PER_PHASE; attempt++) {
                    if (!tryEmit(level, pos, rule, phase, BlockUse.PRESERVE) || rule.cooldown() == 0) continue;
                    if (readyAt == null) {
                        readyAt = new long[rules.size()];
                        Arrays.fill(readyAt, Long.MIN_VALUE);
                    }
                    readyAt[i] = simulatedTick + rule.cooldown();
                    break; // Remaining checks at this same phase are on cooldown.
                }
            }
        }
        if (readyAt != null) {
            for (int i = 0; i < rules.size(); i++) if (readyAt[i] > tick)
                cooldowns.computeIfAbsent(rules.get(i), unused -> new LinkedHashMap<>()).put(source, readyAt[i]);
        }
        return spent;
    }

    private void sample(MinecraftServer server, ForgeAtmospherePrototype.ChunkKey key, AtmospherePack.Rule rule) {
        var level = server.getLevel(key.dimension());
        if (level == null) return;
        var chunk = level.getChunkSource().getChunkNow(key.x(),key.z());
        if (chunk == null) return;
        int x = level.random.nextInt(16), z = level.random.nextInt(16);
        int y = rule.trigger().equals("sampled_volume") ? level.getMinBuildHeight()+level.random.nextInt(level.getHeight())
            : chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x,z);
        var pos = new BlockPos(key.x()*16+x,y,key.z()*16+z);
        if (level.isInWorldBounds(pos) && chunk.getBlockState(pos).is(BuiltInRegistries.BLOCK.get(rule.target())))
            emit(level,pos,rule,GlobalPosKey.of(level,pos));
    }
    private record GlobalPosKey(ResourceKey<Level> dimension,BlockPos pos) {
        static GlobalPosKey of(ServerLevel level,BlockPos pos) { return new GlobalPosKey(level.dimension(),pos.immutable()); }
    }
    private void emit(ServerLevel level, BlockPos pos, AtmospherePack.Rule rule,Object source) {
        var map = cooldowns.get(rule);
        if (map != null && map.getOrDefault(source,0L)>tick) return;
        if (tryEmit(level, pos, rule, level.getDayTime(), BlockUse.CONSUME) && rule.cooldown() > 0)
            cooldowns.computeIfAbsent(rule,unused -> new LinkedHashMap<>()).put(source,tick+rule.cooldown());
    }

    private boolean tryEmit(ServerLevel level, BlockPos pos, AtmospherePack.Rule rule, long dayTime, BlockUse blockUse) {
        if (rule.chance() < 1 && level.random.nextDouble() >= rule.chance()) return false;
        return rule.exchange() == null ? runtime.emitPack(level,pos,rule.material(),rule.amount())
            : runtime.evaporate(level,pos,rule,dayTime,blockUse);
    }
    void explosion(ServerLevel level,BlockPos pos) {
        for (var rule : events.getOrDefault("explosion",List.of())) emit(level,pos,rule,GlobalPosKey.of(level,pos));
    }
    void mutation(ServerLevel level,BlockPos pos,BlockState oldState,BlockState newState) {
        if (oldState.getBlock()==newState.getBlock()) return;
        blockEvent(level,pos,"removed",oldState);
        blockEvent(level,pos,"placed",newState);
    }
    private void blockEvent(ServerLevel level,BlockPos pos,String event,BlockState state) {
        for (var rule : events.getOrDefault(event,List.of()))
            if (state.is(BuiltInRegistries.BLOCK.get(rule.target()))) emit(level,pos,rule,GlobalPosKey.of(level,pos));
    }
    void onDeath(LivingDeathEvent event) {
        if (!event.isCanceled() && event.getEntity().level() instanceof ServerLevel level)
            entity(level,event.getEntity(),"death");
    }
    void onLivingTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity e) || !(e.level() instanceof ServerLevel level)) return;
        entity(level,e,"tick");
        if (e.getX()!=e.xo || e.getZ()!=e.zo) entity(level,e,"moving");
        if (e.isSprinting()) entity(level,e,"sprinting");
    }
    private void entity(ServerLevel level,LivingEntity e,String trigger) {
        for (var rule : events.getOrDefault(trigger,List.of())) {
            if (e.getType()!=BuiltInRegistries.ENTITY_TYPE.get(rule.target())) continue;
            int interval = rule.interval()==0 ? DynamicAtmosphereServerConfig.snapshot().runtime().producerIntervalTicks() : rule.interval();
            if (!trigger.equals("death") && Math.floorMod((long)e.tickCount+e.getId(),interval)!=0) continue;
            emit(level,e.blockPosition(),rule,e.getUUID());
        }
    }

    static boolean perform(ServerLevel level, BlockPos origin, AtmospherePack.Rule rule) {
        if (rule.exchange()!=null) return rule.exchange().deposit(level,origin,rule.target());
        if (rule.family()==ATMOSPHERE_TO_EFFECT_ENTITY) {
            var effect = BuiltInRegistries.MOB_EFFECT.wrapAsHolder(BuiltInRegistries.MOB_EFFECT.get(rule.target()));
            var box = new AABB(origin).expandTowards(3,3,3);
            boolean applied = false;
            for (var e : level.getEntitiesOfClass(LivingEntity.class,box, entity -> box.contains(entity.getEyePosition())))
                applied |= e.addEffect(new MobEffectInstance(effect,rule.duration(),rule.amplifier()));
            return applied;
        }
        int start = level.random.nextInt(64);
        for (int i=0;i<64;i++) {
            int index=(start+i)%64;
            var pos=origin.offset(index%4,index/16,index/4%4);
            if (!level.isInWorldBounds(pos)) continue;
            if (rule.family()==ATMOSPHERE_TO_BLOCK) {
                var state=level.getBlockState(pos);
                var block=BuiltInRegistries.BLOCK.get(rule.target());
                if (state.is(BuiltInRegistries.BLOCK.get(rule.match())) && !state.is(block)
                    && level.hasChunksAt(pos.offset(-1,-1,-1),pos.offset(1,1,1)))
                    return level.setBlockAndUpdate(pos,block.defaultBlockState());
            } else if (level.getBlockState(pos).isAir()) {
                return BuiltInRegistries.ENTITY_TYPE.get(rule.target()).spawn(level,pos,MobSpawnType.EVENT)!=null;
            }
        }
        return false;
    }
}
