package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.MomentumTracers;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.Connection;
import net.minecraft.client.ParticleStatus;

final class MomentumParticles {
    private MomentumParticles() {}

    static void receive(MomentumTracers sample, Connection connection) {
        var game = Minecraft.getInstance();
        var level = game.level;
        var listener = game.getConnection();
        if (!DynamicAtmosphereClientConfig.momentumParticles() || listener == null
                || listener.getConnection() != connection || !connection.isConnected() || level == null
                || game.player == null || !level.dimension().location().equals(sample.dimension())) return;
        var setting = game.options.particles().get();
        if (setting == ParticleStatus.MINIMAL) return;
        var here = MomentumTracers.cell(game.player.blockPosition());
        var random = level.random;
        for (var flow : sample.flows()) {
            var cell = sample.center().offset(flow.dx(), flow.dy(), flow.dz());
            if (Math.abs(cell.getX() - here.getX()) > 1 || Math.abs(cell.getY() - here.getY()) > 1
                    || Math.abs(cell.getZ() - here.getZ()) > 1) continue;
            if (setting == ParticleStatus.DECREASED && random.nextBoolean()) continue;
            double x = 4.0 * cell.getX() + random.nextDouble() * 4;
            double y = 4.0 * cell.getY() + random.nextDouble() * 4;
            double z = 4.0 * cell.getZ() + random.nextDouble() * 4;
            var block = BlockPos.containing(x, y, z);
            if (!level.hasChunkAt(block) || level.getBlockState(block).isCollisionShapeFullBlock(level, block)) continue;
            double magnitude = Math.sqrt(flow.x()*flow.x() + flow.y()*flow.y() + flow.z()*flow.z());
            if (magnitude == 0) continue;
            // A square-root scale makes weak currents readable while stronger ones still travel farther.
            double scale = 0.24 / Math.sqrt(magnitude);
            var particle = game.particleEngine.createParticle(ParticleTypes.END_ROD, x, y, z, 0, 0, 0);
            if (particle != null) {
                particle.setParticleSpeed(flow.x()*scale, flow.y()*scale, flow.z()*scale);
                particle.setLifetime(14);
                particle.scale(0.55f);
            }
        }
    }
}
