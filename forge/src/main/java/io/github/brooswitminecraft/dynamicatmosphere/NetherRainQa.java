package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * QA only (never production): watches one lava rain landing after {@code /dynamicatmosphere nether
 * rain}, so the drop's life can be read instead of waited for. Every server tick it reads the
 * landing block and the total lava in a small box around it, records each change with its tick
 * offset, and reports the list when the watch ends. It only reads the world; it never writes.
 */
final class NetherRainQa {
    static final int DEFAULT_TICKS = 200;
    static final int MAX_LINES = 16;
    static final int MAX_WATCHES = 4;

    private static final class Watch {
        final CommandSourceStack source;
        final ServerLevel level;
        final BlockPos pos;
        final long start;
        final int ticks;
        final List<String> lines = new ArrayList<>();
        String lastBlock;
        int lastLava;
        int changes;

        Watch(CommandSourceStack source, ServerLevel level, BlockPos pos, long start, int ticks) {
            this.source = source;
            this.level = level;
            this.pos = pos;
            this.start = start;
            this.ticks = ticks;
        }
    }

    private final List<Watch> watches = new ArrayList<>();

    /** Starts a watch on {@code pos} and returns the first reading (tick +0). */
    String watch(CommandSourceStack source, ServerLevel level, BlockPos pos, int ticks) {
        if (watches.size() >= MAX_WATCHES) watches.remove(0);
        var watch = new Watch(source, level, pos, level.getGameTime(), ticks);
        watch.lastBlock = describe(level.getBlockState(pos));
        watch.lastLava = lavaAround(level, pos);
        String first = "t+0 " + watch.lastBlock + ", lava within 5 blocks=" + watch.lastLava;
        watch.lines.add(first);
        watches.add(watch);
        return first;
    }

    void tick(Logger logger) {
        for (Iterator<Watch> it = watches.iterator(); it.hasNext(); ) {
            Watch watch = it.next();
            long age = watch.level.getGameTime() - watch.start;
            if (age <= 0) continue;
            if (!watch.level.hasChunkAt(watch.pos)) {
                finish(watch, "chunk unloaded at t+" + age, logger);
                it.remove();
                continue;
            }
            String block = describe(watch.level.getBlockState(watch.pos));
            int lava = lavaAround(watch.level, watch.pos);
            if (!block.equals(watch.lastBlock) || lava != watch.lastLava) {
                watch.changes++;
                if (watch.lines.size() < MAX_LINES)
                    watch.lines.add("t+" + age + " " + block + ", lava within 5 blocks=" + lava);
                watch.lastBlock = block;
                watch.lastLava = lava;
            }
            if (age >= watch.ticks) {
                finish(watch, "watch ended at t+" + age + " after " + watch.changes + " change(s)", logger);
                it.remove();
            }
        }
    }

    String status() {
        return "netherRainWatches=" + watches.size();
    }

    void clear() {
        watches.clear();
    }

    private static void finish(Watch watch, String end, Logger logger) {
        String message = "Nether rain drop at " + watch.pos.toShortString() + " in "
            + watch.level.dimension().location() + ": " + String.join("; ", watch.lines)
            + (watch.changes >= MAX_LINES ? "; (more changes not listed)" : "") + "; " + end;
        logger.info("[QA] {}", message);
        watch.source.sendSuccess(() -> Component.literal(message), false);
    }

    /** A short reading of one block: air, flowing lava with its amount, lava source, or the block id. */
    static String describe(BlockState state) {
        if (state.isAir()) return "air";
        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty()) {
            String name = fluid.getType().isSame(Fluids.LAVA) ? "lava" : BuiltInRegistries.FLUID.getKey(fluid.getType()).toString();
            return (fluid.isSource() ? name + " source" : "flowing " + name + " amount " + fluid.getAmount())
                + " (" + BuiltInRegistries.BLOCK.getKey(state.getBlock()) + ")";
        }
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    /** Total lava fluid amount (8 per source) within the deposit spacing: 11x11 wide, one block above and below, any origin. */
    static int lavaAround(ServerLevel level, BlockPos pos) {
        int total = 0;
        int r = NetherLavaRain.SPACING_RADIUS;
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        for (int dx = -r; dx <= r; dx++)
            for (int dy = -1; dy <= 1; dy++)
                for (int dz = -r; dz <= r; dz++) {
                    probe.set(pos.getX() + dx, pos.getY() + dy, pos.getZ() + dz);
                    if (!level.hasChunkAt(probe)) continue;
                    FluidState fluid = level.getFluidState(probe);
                    if (fluid.getType().isSame(Fluids.LAVA)) total += fluid.getAmount();
                }
        return total;
    }
}
