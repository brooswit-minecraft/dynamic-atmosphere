package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;

/** Measurement only: adds up every unit of water, vapor and falling drops in the sealed test chambers. */
final class BenchLedger {
    /** Chambers per side; chamber (i, j) fills chunk (2i, 2j). 0 turns this off. */
    private static final int SIDE = Integer.getInteger("dabench.chambers", 0);
    private static final int EVERY = 200, FROM = 60, TO = 320, CLOUD = 224;

    /** Vapor cells and their total, for every world. */
    static String vapor(AtmosphereGrid<ResourceKey<Level>> grid) {
        long mass = 0, thin = 0, high = 0;
        for (var cell : grid.cells()) {
            mass += cell.amount();
            if (cell.amount() <= 5) thin++;
            if (cell.key().y() * 4 >= CLOUD) high += cell.amount();
        }
        return ",\"vapor_cells\":" + grid.size() + ",\"vapor_units\":" + mass + ",\"thin_cells\":" + thin + ",\"high_units\":" + high;
    }

    static void tick(MinecraftServer server, AtmosphereGrid<ResourceKey<Level>> grid, long tick) {
        if (SIDE == 0 || tick % EVERY != 0) return;
        var level = server.overworld();
        int n = SIDE * SIDE;
        long[] water = new long[n], vapor = new long[n], cloud = new long[n], drops = new long[n], cells = new long[n];
        long strayWater = 0, strayVapor = 0, strayDrops = 0;
        var pos = new BlockPos.MutableBlockPos();
        for (int c = 0; c < n; c++) {
            var chunk = level.getChunkSource().getChunkNow(c / SIDE * 2, c % SIDE * 2);
            if (chunk == null) return;
            for (int y = FROM; y < TO; y++) for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                var fluid = chunk.getFluidState(pos.set(chunk.getPos().getBlockX(x), y, chunk.getPos().getBlockZ(z)));
                if (fluid.is(FluidTags.WATER)) water[c] += fluid.getAmount();
            }
        }
        for (var cell : grid.cells()) {
            int c = chamber(cell.key().x() >> 2, cell.key().z() >> 2);
            if (c < 0) { strayVapor += cell.amount(); continue; }
            vapor[c] += cell.amount();
            cells[c]++;
            if (cell.key().y() * 4 >= CLOUD) cloud[c] += cell.amount();
        }
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof FallingCondensation drop) || drop.isRemoved()) continue;
            int c = chamber(drop.getBlockX() >> 4, drop.getBlockZ() >> 4);
            long units = drop.load().units() > 0 ? drop.load().units() : drop.load().paid();
            if (c < 0) strayDrops += units; else drops[c] += units;
        }
        long total = strayVapor + strayDrops;
        for (int c = 0; c < n; c++) total += water[c] + vapor[c] + drops[c];
        System.out.println("DALEDGER {\"tick\":" + tick + ",\"day_time\":" + level.getDayTime() + ",\"total\":" + total
            + ",\"stray\":" + (strayVapor + strayDrops) + ",\"water\":" + Arrays.toString(water) + ",\"vapor\":" + Arrays.toString(vapor)
            + ",\"cloud\":" + Arrays.toString(cloud) + ",\"drops\":" + Arrays.toString(drops) + ",\"cells\":" + Arrays.toString(cells) + "}");
    }

    private static int chamber(int chunkX, int chunkZ) {
        return (chunkX & 1) == 0 && (chunkZ & 1) == 0 && chunkX >= 0 && chunkZ >= 0 && chunkX / 2 < SIDE && chunkZ / 2 < SIDE
            ? chunkX / 2 * SIDE + chunkZ / 2 : -1;
    }

    private BenchLedger() { }
}
