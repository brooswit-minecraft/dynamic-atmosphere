package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.MomentumTracers;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import java.util.Arrays;

/** One replaceable, bounded neighborhood from the existing vector stream. */
final class WispWindSamples {
    private final Vec3[] vectors = new Vec3[27];
    private BlockPos center;
    private long received = Long.MIN_VALUE;
    private long lifetime = 18;

    void replace(MomentumTracers sample, long tick) {
        if (received != Long.MIN_VALUE && tick > received)
            lifetime = Math.clamp((tick - received) * 3, 18, 60);
        center = sample.center();
        received = tick;
        Arrays.fill(vectors, null);
        for (var flow : sample.flows()) vectors[flow.slot()] = new Vec3(flow.x(), flow.y(), flow.z());
    }

    Vec3 at(int x, int y, int z, long tick) {
        if (center == null || tick < received || tick - received > lifetime) return Vec3.ZERO;
        int dx = x - center.getX(), dy = y - center.getY(), dz = z - center.getZ();
        if (Math.abs(dx) > 1 || Math.abs(dy) > 1 || Math.abs(dz) > 1) return Vec3.ZERO;
        Vec3 vector = vectors[(dz + 1)*9 + (dy + 1)*3 + dx + 1];
        return vector == null ? Vec3.ZERO : vector;
    }

    void clear() {
        center = null;
        received = Long.MIN_VALUE;
        lifetime = 18;
        Arrays.fill(vectors, null);
    }
}
