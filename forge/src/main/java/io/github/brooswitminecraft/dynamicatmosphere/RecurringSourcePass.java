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
    final boolean essence;
    final AtmosphereProducerSchedule<ForgeAtmospherePrototype.ChunkKey> schedule = new AtmosphereProducerSchedule<>();
    final Map<ForgeAtmospherePrototype.ChunkKey,Integer> cursors = new HashMap<>();
    final List<RecurringBlockSource> burning = new ArrayList<>(), kinetic = new ArrayList<>();
    private final Map<BlockState,List<RecurringBlockSource>> matches = new IdentityHashMap<>();
    private BlockState lastState;
    private List<RecurringBlockSource> lastMatches = List.of();

    RecurringSourcePass(int interval) { this(interval, false); }
    RecurringSourcePass(int interval, boolean essence) {
        this.interval = interval;
        this.essence = essence;
    }

    /** A section walk asks this for every block, and neighbouring blocks are mostly the same state. */
    List<RecurringBlockSource> matches(BlockState state) {
        if (state == lastState) return lastMatches;
        var found = matches.get(state);
        if (found == null) {
            found = burning.stream().filter(r -> r.matches(state)).toList();
            matches.put(state, found);
        }
        lastState = state;
        lastMatches = found;
        return found;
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
    boolean mayEmit(LevelChunkSection section) {
        return section.maybeHas(state -> {
            for (var rule : matches(state)) if (rule.biome() == null || mayHave(section, rule.biome())) return true;
            return false;
        });
    }

    private static boolean mayHave(LevelChunkSection section, TagKey<Biome> biome) {
        return section.getBiomes().maybeHas(holder -> holder.is(biome));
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
        if (rule.takesLayer()) {
            var cell = runtime.packCell(level,target,rule.material());
            if (rule.fits(whole, cell.amount(), cell.capacity())) runtime.emitLayer(level,pos,state,target,rule.material(),whole);
            return;
        }
        if (rule.maxFullness() < 1) {
            var cell = runtime.packCell(level,target,rule.material());
            whole = rule.capped(whole, cell.amount(), cell.capacity());
            if (whole <= 0) return;
        }
        var change = rule.change();
        if (change != null && state.is(change.only()) && level.random.nextDouble() < change.chance())
            change.emit(runtime,level,pos,state,rule.material(),target,whole);
        else runtime.emitPack(level,target,rule.material(),whole);
    }

    void clear() {
        schedule.clear();
        cursors.clear();
        matches.clear();
        lastState = null;
        lastMatches = List.of();
    }
}
