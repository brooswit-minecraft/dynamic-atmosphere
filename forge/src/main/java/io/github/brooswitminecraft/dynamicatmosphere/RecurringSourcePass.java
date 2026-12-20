package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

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
        var sections = LevelChunkSectionSource.gated(chunk, this::mayEmit);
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

    /**
     * A section is walked only when it holds a block some rule could still emit from there. Rules
     * with a biome tag count only when the section's biome palette may contain that tag, so a
     * Nether-only rule for a common block such as gravel never walks Overworld sections.
     */
    private boolean mayEmit(LevelChunkSection section) {
        Set<TagKey<Biome>> present = null;
        for (var rule : burning) {
            if (rule.biome() == null) continue;
            if (present == null) present = new HashSet<>();
            var tag = rule.biome();
            if (!present.contains(tag) && section.getBiomes().maybeHas(holder -> holder.is(tag))) present.add(tag);
        }
        Set<TagKey<Biome>> biomes = present == null ? Set.of() : present;
        return section.maybeHas(state -> matches(state).stream()
            .anyMatch(rule -> rule.biome() == null || biomes.contains(rule.biome())));
    }

    static void emit(ForgeAtmospherePrototype runtime, ServerLevel level, BlockPos pos, BlockState state,
                     RecurringBlockSource rule, double amount) {
        if (amount <= 0 || (rule.chance() < 1 && level.random.nextDouble() >= rule.chance())) return;
        double exact = Math.min(AtmosphereGrid.MAX_STORED_AMOUNT, amount * rule.multiplier(state));
        int whole = (int) exact;
        if (exact > whole && level.random.nextDouble() < exact - whole) whole++;
        if (whole <= 0) return;
        BlockPos target = rule.above() ? pos.above() : pos;
        if (!level.isInWorldBounds(target)) return;
        // Ambient filters run after the chance roll so skipped blocks cost no biome or grid lookup.
        if (rule.exposedAbove() && !level.getBlockState(pos.above()).isAir()) return;
        if (rule.biome() != null && !level.getBiome(pos).is(rule.biome())) return;
        if (rule.maxFullness() < 1) {
            var cell = runtime.packCell(level,target,rule.material());
            whole = rule.capped(whole, cell.amount(), cell.capacity());
            if (whole <= 0) return;
        }
        runtime.emitPack(level,target,rule.material(),whole);
    }

    void clear() {
        schedule.clear();
        cursors.clear();
        matches.clear();
    }
}
