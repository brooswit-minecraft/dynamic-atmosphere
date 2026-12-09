package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A sparse chunk-local field on the shared four-block grid. Time is measured in world ticks. */
final class AtmosphereMomentum {
    private record Cell(int index, long tick, Vec3 velocity) {
        static final Codec<Cell> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.fieldOf("index").forGetter(Cell::index),
            Codec.LONG.fieldOf("tick").forGetter(Cell::tick),
            Vec3.CODEC.fieldOf("velocity").forGetter(Cell::velocity)
        ).apply(instance, Cell::new));

        Vec3 at(long now) {
            long elapsed = Math.max(0, now - tick);
            if (elapsed == 0) return velocity;
            return velocity.scale(Math.pow(0.5, (double) elapsed / DynamicAtmosphereServerConfig.momentumHalfLife()));
        }
    }

    private final Map<Integer, Cell> cells = new HashMap<>();
    static final Codec<AtmosphereMomentum> CODEC = Cell.CODEC.listOf().xmap(records -> {
        var grid = new AtmosphereMomentum();
        for (var cell : records) {
            double magnitude = cell.velocity.lengthSqr();
            if (Double.isFinite(magnitude) && magnitude <= 1.0000001) grid.cells.put(cell.index, cell);
        }
        return grid;
    }, AtmosphereMomentum::snapshot);

    private synchronized List<Cell> snapshot() { return List.copyOf(cells.values()); }

    static int index(int blockX, int blockY, int blockZ) {
        return (blockY >> 2) * 16 + ((blockZ & 15) >> 2) * 4 + ((blockX & 15) >> 2);
    }

    static Vec3 current(LevelChunk chunk, int index) {
        var grid = chunk.getExistingDataOrNull(ForgeAtmosphereStorage.MOMENTUM.get());
        if (grid == null) return Vec3.ZERO;
        var cell = grid.cells.get(index);
        return cell == null ? Vec3.ZERO : cell.at(chunk.getLevel().getGameTime());
    }

    static void add(LevelChunk chunk, int index, Vec3 direction, int amount) {
        var grid = chunk.getData(ForgeAtmosphereStorage.MOMENTUM.get());
        grid.accumulate(index, chunk.getLevel().getGameTime(), direction, amount);
        chunk.setUnsaved(true);
    }

    private synchronized void accumulate(int index, long now, Vec3 direction, int amount) {
        var previous = cells.get(index);
        var current = previous == null ? Vec3.ZERO : previous.at(now);
        // At roughly half a cell of sustained flow the remaining gap to full strength halves.
        double fraction = -Math.expm1(-Math.log(2) * amount / 262.0);
        cells.put(index, new Cell(index, now, current.lerp(direction, fraction)));
    }
}
