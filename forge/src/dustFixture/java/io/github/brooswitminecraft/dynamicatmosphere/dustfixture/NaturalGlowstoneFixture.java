package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredMaterials;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.event.level.ChunkEvent;

/**
 * The glowstone the Nether itself generates. It is counted while a new chunk loads, before Dynamic
 * Atmosphere has seen the chunk, and from then on its layers and all the gas made of them must add up
 * to that same count, whatever free Glow Gas drifts among them.
 */
final class NaturalGlowstoneFixture {
    private static final String GAS = "dynamicatmosphere:glowstone_gas", FREE = "dynamicatmosphere:glow_gas";
    private static final int UNITS = 64;
    /**
     * The chunks the boot check keeps loaded, 100 to 111 each way, and the two rows around them the game loads
     * with them. Nothing may load a chunk beyond: its glowstone would pay for gas that no sum here covers.
     */
    private static final int FIRST = 100 - 2, LAST = 111 + 2;
    /** Layers of glowstone each of these chunks held when it loaded. */
    private static final Map<Long, Integer> LOADED = new HashMap<>();
    /** How often a chunk beyond them loaded, however briefly. */
    private static int beyond;

    static void onLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.NETHER || !(event.getChunk() instanceof LevelChunk chunk)) return;
        if (Math.min(chunk.getPos().x, chunk.getPos().z) >= FIRST && Math.max(chunk.getPos().x, chunk.getPos().z) <= LAST)
            LOADED.put(chunk.getPos().toLong(), layers(chunk));
        else beyond++;
    }

    static void onUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.NETHER) LOADED.remove(event.getChunk().getPos().toLong());
    }

    /** {@code generated} and {@code now} are in units of gas; {@code waiting} counts live chunks not yet seeded. */
    static String check(ServerLevel nether) {
        int generated = 0, layers = 0, waiting = 0;
        for (var entry : LOADED.entrySet()) {
            var chunk = nether.getChunkSource().getChunkNow(ChunkPos.getX(entry.getKey()), ChunkPos.getZ(entry.getKey()));
            if (chunk == null) throw new IllegalStateException("Chunk " + new ChunkPos(entry.getKey()) + " is gone");
            generated += entry.getValue() * UNITS;
            layers += layers(chunk);
            if (nether.isPositionEntityTicking(chunk.getPos().getWorldPosition())
                && FallingLiquidFixture.invoke("ForgeAtmosphereStorage", "seedCursor", chunk) != null) waiting++;
        }
        int gas = all(GAS);
        return "chunks=" + LOADED.size() + ", waiting=" + waiting + ", generated=" + generated + ", gas=" + gas
            + ", now=" + (layers * UNITS + gas) + ", free=" + all(FREE) + ", beyond=" + beyond;
    }

    private static int all(String material) {
        int gas = 0;
        for (var cell : ((AtmosphereGrid<?>) WeatheringFixture.call("packGrid", material)).cells()) gas += cell.amount();
        return gas;
    }

    private static int layers(LevelChunk chunk) {
        int layers = 0;
        for (var section : chunk.getSections()) {
            if (section.hasOnlyAir() || !section.maybeHas(state -> layers(state) > 0)) continue;
            for (int i = 0; i < 4096; i++) layers += layers(section.getBlockState(i & 15, i >> 8, i >> 4 & 15));
        }
        return layers;
    }

    private static int layers(BlockState state) {
        var glowstone = LayeredMaterials.formOf(Blocks.GLOWSTONE.defaultBlockState()).orElseThrow();
        return state.is(Blocks.GLOWSTONE) ? glowstone.layers() : state.is(glowstone.block()) ? state.getValue(LayeredBlock.LAYERS) : 0;
    }

    private static Map<net.minecraft.core.BlockPos, Integer> before = new HashMap<>();
    private static Map<Long, Integer> gasBefore = new HashMap<>();
    private static Map<Long, String> outsideBefore = new HashMap<>();
    private static long total = -1;
    private static int lines;

    @SuppressWarnings("unchecked")
    static void audit(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (LOADED.isEmpty() || lines > 400) return;
        var nether = event.getServer().getLevel(Level.NETHER);
        Map<Object, ?> known, waiting;
        try {
            var field = io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod.class.getDeclaredField("prototype");
            field.setAccessible(true);
            var runtime = field.get(null);
            var chunks = runtime.getClass().getDeclaredField("chunks");
            chunks.setAccessible(true);
            known = (Map<Object, ?>) chunks.get(runtime);
            var pending = runtime.getClass().getDeclaredField("pendingLoads");
            pending.setAccessible(true);
            waiting = (Map<Object, ?>) pending.get(runtime);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        var now = new HashMap<net.minecraft.core.BlockPos, Integer>();
        var outside = new HashMap<Long, String>();
        long units = 0;
        var gas = new HashMap<Long, Integer>();
        for (var cell : ((AtmosphereGrid<?>) WeatheringFixture.call("packGrid", GAS)).cells()) {
            units += cell.amount();
            gas.merge(ChunkPos.asLong(Math.floorDiv(cell.key().x(), 4), Math.floorDiv(cell.key().z(), 4)), cell.amount(), Integer::sum);
        }
        for (int x = FIRST - 4; x <= LAST + 4; x++) for (int z = FIRST - 4; z <= LAST + 4; z++) {
            var chunk = nether.getChunkSource().getChunkNow(x, z);
            if (chunk == null) continue;
            boolean in = LOADED.containsKey(chunk.getPos().toLong());
            int sum = 0;
            for (int i = 0; i < chunk.getSectionsCount(); i++) {
                var section = chunk.getSection(i);
                if (section.hasOnlyAir() || !section.maybeHas(state -> layers(state) > 0)) continue;
                for (int j = 0; j < 4096; j++) {
                    int layers = layers(section.getBlockState(j & 15, j >> 8, j >> 4 & 15));
                    if (layers == 0) continue;
                    sum += layers;
                    now.put(new net.minecraft.core.BlockPos(x * 16 + (j & 15), chunk.getMinBuildHeight() + i * 16 + (j >> 8), z * 16 + (j >> 4 & 15)), layers);
                }
            }
            if (in) units += sum * UNITS;
            else outside.put(chunk.getPos().toLong(), "layers=" + sum + " gas=" + gas.getOrDefault(chunk.getPos().toLong(), 0));
        }
        if (units != total || !outside.keySet().equals(outsideBefore.keySet())) {
            var text = new StringBuilder("Audit tick " + event.getServer().getTickCount() + ": total " + total + " -> " + units + " (" + (units - total)
                + "), chunks " + LOADED.size() + ", known " + known.size() + ", waiting " + waiting.size());
            for (var entry : outside.entrySet()) text.append("; outside ").append(new ChunkPos(entry.getKey())).append(' ').append(entry.getValue());
            int shown = 0;
            var places = new java.util.HashSet<>(before.keySet());
            places.addAll(now.keySet());
            for (var pos : places) {
                int from = before.getOrDefault(pos, 0), to = now.getOrDefault(pos, 0);
                if (from != to && before.size() > 0 && shown++ < 12) text.append("; layers at ").append(pos.toShortString()).append(' ').append(from).append("->").append(to);
            }
            if (shown > 12) text.append("; ").append(shown).append(" layer changes");
            shown = 0;
            var cells = new java.util.HashSet<>(gasBefore.keySet());
            cells.addAll(gas.keySet());
            for (long key : cells) {
                int from = gasBefore.getOrDefault(key, 0), to = gas.getOrDefault(key, 0);
                if (from != to && shown++ < 16) text.append("; gas in ").append(new ChunkPos(key)).append(' ').append(from).append("->").append(to);
            }
            if (shown > 16) text.append("; ").append(shown).append(" gas chunks");
            com.mojang.logging.LogUtils.getLogger().info(text.toString());
            lines++;
        }
        total = units;
        before = now;
        gasBefore = gas;
        outsideBefore = outside;
    }

    private NaturalGlowstoneFixture() { }
}
