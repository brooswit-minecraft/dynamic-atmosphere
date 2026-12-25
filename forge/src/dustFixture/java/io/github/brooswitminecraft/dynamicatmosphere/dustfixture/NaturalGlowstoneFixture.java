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
 * Atmosphere has seen the chunk, and from then on its layers and all the Glow Gas there is must add up
 * to that same count.
 */
final class NaturalGlowstoneFixture {
    private static final String GAS = "dynamicatmosphere:glow_gas";
    private static final int UNITS = 64;
    /**
     * The chunks the boot check keeps loaded, 100 to 111 each way, and the two rows around them the game loads
     * with them. A chunk beyond may come and go; Glow Gas that got out there would still be missing here.
     */
    private static final int FIRST = 100 - 2, LAST = 111 + 2;
    /** Layers of glowstone each of these chunks held when it loaded. */
    private static final Map<Long, Integer> LOADED = new HashMap<>();

    static void onLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel nether && nether.dimension() == Level.NETHER) {
            var at = event.getChunk().getPos();
            if (Math.min(at.x, at.z) < FIRST || Math.max(at.x, at.z) > LAST) {
                var trace = new StringBuilder("BEYOND " + at + " tick " + nether.getGameTime());
                for (var frame : Thread.currentThread().getStackTrace()) trace.append(" < ").append(frame.getClassName().replaceAll(".*[.]", "")).append('.').append(frame.getMethodName()).append(':').append(frame.getLineNumber());
                System.out.println(trace);
            }
        }
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.NETHER && event.getChunk() instanceof LevelChunk chunk
            && Math.min(chunk.getPos().x, chunk.getPos().z) >= FIRST && Math.max(chunk.getPos().x, chunk.getPos().z) <= LAST)
            LOADED.put(chunk.getPos().toLong(), layers(chunk));
    }

    static void onUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.NETHER) LOADED.remove(event.getChunk().getPos().toLong());
    }

    /** {@code generated} and {@code now} are in units of Glow Gas; {@code waiting} counts live chunks not yet seeded. */
    static String check(ServerLevel nether) {
        int generated = 0, layers = 0, waiting = 0, gas = 0;
        for (var entry : LOADED.entrySet()) {
            var chunk = nether.getChunkSource().getChunkNow(ChunkPos.getX(entry.getKey()), ChunkPos.getZ(entry.getKey()));
            if (chunk == null) throw new IllegalStateException("Chunk " + new ChunkPos(entry.getKey()) + " is gone");
            generated += entry.getValue() * UNITS;
            layers += layers(chunk);
            if (nether.isPositionEntityTicking(chunk.getPos().getWorldPosition())
                && FallingLiquidFixture.invoke("ForgeAtmosphereStorage", "seedCursor", chunk) != null) waiting++;
        }
        for (var cell : ((AtmosphereGrid<?>) WeatheringFixture.call("packGrid", GAS)).cells()) gas += cell.amount();
        return "chunks=" + LOADED.size() + ", waiting=" + waiting + ", generated=" + generated + ", gas=" + gas
            + ", now=" + (layers * UNITS + gas);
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

    private NaturalGlowstoneFixture() { }
}
