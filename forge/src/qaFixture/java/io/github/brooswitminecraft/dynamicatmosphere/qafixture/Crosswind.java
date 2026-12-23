package io.github.brooswitminecraft.dynamicatmosphere.qafixture;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * A steady test current over a horizontal radius in one dimension. It is held in memory, never
 * saved, and does not touch the simulated currents, spreading or particles.
 */
public record Crosswind(String dimension, double centerX, double centerZ, double radius, double x, double z) {
    public Crosswind {
        // Same bound as a simulated current: at most one unit long.
        double length = Math.hypot(x, z);
        if (length > 1) {
            x /= length;
            z /= length;
        }
    }

    /** Whether the centre of the four-block cell holding this block position is inside the radius. */
    public boolean covers(String dimension, int blockX, int blockZ) {
        if (!this.dimension.equals(dimension)) return false;
        double dx = (blockX >> 2) * 4.0 + 2 - centerX, dz = (blockZ >> 2) * 4.0 + 2 - centerZ;
        return dx * dx + dz * dz <= radius * radius;
    }

    boolean covers(ServerLevel level, BlockPos pos) {
        return covers(level.dimension().location().toString(), pos.getX(), pos.getZ());
    }
}
