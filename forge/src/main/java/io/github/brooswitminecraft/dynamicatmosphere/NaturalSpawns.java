package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacements;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;

/** Roll once on a natural candidate. A successful join arms its additional spawn attempts. */
final class NaturalSpawns {
    private final ForgeAtmospherePrototype runtime;
    private final Map<Mob, Integer> counts = new WeakHashMap<>();
    private final ArrayDeque<Batch> pending = new ArrayDeque<>();
    private final Set<Mob> extraCandidates = new HashSet<>();
    private record Batch(Mob original, int remaining) {}

    NaturalSpawns(ForgeAtmospherePrototype runtime) { this.runtime = runtime; }

    void finalizeSpawn(FinalizeSpawnEvent event) {
        if (event.getSpawnType() != MobSpawnType.NATURAL && event.getSpawnType() != MobSpawnType.CHUNK_GENERATION) return;
        if (!(event.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread() || event.isSpawnCancelled()) return;
        Mob mob = event.getEntity();
        if (extraCandidates.contains(mob)) return;
        var rule = AtmospherePack.current.spawns().get(BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()));
        if (rule == null || (rule.dimension() != null && !rule.dimension().equals(level.dimension().location()))) return;
        BlockPos pos = mob.blockPosition();
        if (rule.exposedOnly() && VaporOverheadTerrain.hasQualifyingTerrainAbove(level, pos)) return;
        double rate = rule.rate(material -> runtime.fullness(level, pos, material));
        int count = NaturalSpawnRule.count(rate, level.random::nextDouble);
        if (count == 0) event.setSpawnCancelled(true);
        else if (count > 1) counts.put(mob, count - 1);
    }

    void joined(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()
            || event.loadedFromDisk() || !(event.getEntity() instanceof Mob mob)) return;
        Integer extras = counts.remove(mob);
        if (extras != null) pending.addLast(new Batch(mob, extras));
    }

    void tick(MinecraftServer server) {
        for (int budget = 32; budget > 0 && !pending.isEmpty(); budget--) {
            var batch = pending.removeFirst();
            Mob original = batch.original();
            if (!(original.level() instanceof ServerLevel level) || level.getServer() != server
                || level.getEntity(original.getUUID()) != original) continue;
            attemptExtra(level, original);
            if (batch.remaining() > 1) pending.addLast(new Batch(original, batch.remaining()-1));
        }
    }

    private void attemptExtra(ServerLevel level, Mob original) {
        EntityType<?> type = original.getType();
        for (int attempt = 0; attempt < 8; attempt++) {
            var pos = original.blockPosition().offset(level.random.nextInt(9)-4, 0, level.random.nextInt(9)-4);
            if (!level.hasChunksAt(pos.offset(-2,-2,-2), pos.offset(2,2,2))
                || !level.getWorldBorder().isWithinBounds(pos)
                || !SpawnPlacements.isSpawnPositionOk(type,level,pos)
                || !SpawnPlacements.checkSpawnRules(type,level,MobSpawnType.NATURAL,pos,level.random)) continue;
            if (!(type.create(level) instanceof Mob extra)) return;
            extra.moveTo(pos.getX()+0.5, pos.getY(), pos.getZ()+0.5, level.random.nextFloat()*360, 0);
            if (!level.noCollision(extra) || !EventHooks.checkSpawnPosition(extra,level,MobSpawnType.NATURAL)) continue;
            extraCandidates.add(extra);
            try {
                EventHooks.finalizeMobSpawn(extra,level,level.getCurrentDifficultyAt(pos),MobSpawnType.NATURAL,null);
                if (!extra.isSpawnCancelled()) level.tryAddFreshEntityWithPassengers(extra);
            } finally {
                extraCandidates.remove(extra);
            }
            return;
        }
    }

    void clear() {
        counts.clear();
        pending.clear();
        extraCandidates.clear();
    }
}
