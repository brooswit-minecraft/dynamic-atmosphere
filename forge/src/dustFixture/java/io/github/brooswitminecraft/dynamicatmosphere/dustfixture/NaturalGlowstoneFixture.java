package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredMaterials;
import io.github.brooswitminecraft.layeredslopes.LayeredSideBlock;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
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
    private static boolean mixed;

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
        if (!mixed && waiting == 0 && gas >= UNITS) mix(nether);
        return "chunks=" + LOADED.size() + ", waiting=" + waiting + ", generated=" + generated + ", gas=" + gas
            + ", now=" + (layers * UNITS + gas) + ", free=" + all(FREE) + ", beyond=" + beyond;
    }

    /** As much free gas beside all paid gas so far, since not every world grows shroomlights to give some off. */
    private static void mix(ServerLevel nether) {
        for (var cell : ((AtmosphereGrid<?>) WeatheringFixture.call("packGrid", GAS)).cells())
            mixed |= (boolean) WeatheringFixture.call("emitPack", nether,
                new BlockPos(cell.key().x() * 4, cell.key().y() * 4, cell.key().z() * 4), FREE, cell.amount());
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
        if (state.is(LayeredMaterials.sideOf(glowstone.block()).orElseThrow())) return state.getValue(LayeredSideBlock.LAYERS);
        return state.is(Blocks.GLOWSTONE) ? glowstone.layers() : state.is(glowstone.block()) ? state.getValue(LayeredBlock.LAYERS) : 0;
    }

    private NaturalGlowstoneFixture() { }
}
