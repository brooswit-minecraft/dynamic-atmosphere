package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/** Rules with the same cadence share a palette-gated section scan and a block-entity visit. */
final class RecurringSourcePass {
    final int interval;
    final AtmosphereProducerSchedule<ForgeAtmospherePrototype.ChunkKey> schedule = new AtmosphereProducerSchedule<>();
    final Map<ForgeAtmospherePrototype.ChunkKey,Integer> cursors = new HashMap<>();
    final List<RecurringBlockSource> burning = new ArrayList<>(), kinetic = new ArrayList<>();
    private final Map<BlockState,List<RecurringBlockSource>> matches = new IdentityHashMap<>();

    RecurringSourcePass(int interval) { this.interval = interval; }

    private List<RecurringBlockSource> matches(BlockState state) {
        return matches.computeIfAbsent(state, s -> burning.stream().filter(r -> r.matches(s)).toList());
    }

    void visit(ForgeAtmospherePrototype runtime, ServerLevel level, LevelChunk chunk,
               ForgeAtmospherePrototype.ChunkKey key, int sectionBudget) {
        int from = cursors.getOrDefault(key, 0);
        if (from == 0 && !kinetic.isEmpty()) CreateWoodDust.sample(runtime, level, chunk, kinetic);
        if (burning.isEmpty()) return;
        var sections = LevelChunkSectionSource.of(chunk, state -> !matches(state).isEmpty());
        var result = BoundedChunkScanner.scan(sections, from, sectionBudget, state -> !matches(state).isEmpty(),
            (section, index, state) -> {
                BlockPos pos = LevelChunkSectionSource.positionOf(chunk, section, index);
                for (var rule : matches(state)) emit(runtime, level, pos, state, rule, rule.amount());
            });
        if (result.exhausted()) cursors.remove(key);
        else {
            cursors.put(key, result.nextSection());
            schedule.requeue(key);
        }
    }

    static void emit(ForgeAtmospherePrototype runtime, ServerLevel level, BlockPos pos, BlockState state,
                     RecurringBlockSource rule, double amount) {
        if (amount <= 0 || (rule.chance() < 1 && level.random.nextDouble() >= rule.chance())) return;
        double exact = Math.min(AtmosphereGrid.MAX_STORED_AMOUNT, amount * rule.multiplier(state));
        int whole = (int) exact;
        if (exact > whole && level.random.nextDouble() < exact - whole) whole++;
        BlockPos target = rule.above() ? pos.above() : pos;
        if (whole > 0 && level.isInWorldBounds(target)) runtime.emitPack(level,target,rule.material(),whole);
    }

    void clear() {
        schedule.clear();
        cursors.clear();
        matches.clear();
    }
}
