package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Server half of {@link PlayerWind}: samples each player's local current on a staggered
 * cadence and sends it only when it changes. It never writes player velocity and never
 * sets {@code hurtMarked}, so wind causes no server motion corrections.
 */
final class PlayerWindSender {
    private record Sent(double x, double z, long tick) {}

    private final Map<ServerPlayer, Sent> lastSent = new WeakHashMap<>();
    private final EnumMap<PlayerWind.Mode, long[]> samples = new EnumMap<>(PlayerWind.Mode.class);
    private long updatesSent;

    void tick(ServerPlayer player, ServerLevel level) {
        long now = level.getGameTime();
        var mode = mode(player);
        if (!PlayerWind.due(now, player.getId())) return;
        samples.computeIfAbsent(mode, ignored -> new long[1])[0]++;
        double[] wind = target(player, level, mode);
        double x = wind[0], z = wind[1];
        var previous = lastSent.get(player);
        if (!PlayerWind.shouldSend(previous == null ? null : new double[] {previous.x, previous.z},
                previous == null ? 0 : previous.tick, x, z, now)) return;
        lastSent.put(player, new Sent(x, z, now));
        updatesSent++;
        PacketDistributor.sendToPlayer(player, new PlayerWindPayload((float) x, (float) z));
    }

    private static PlayerWind.Mode mode(ServerPlayer player) {
        return PlayerWind.mode(player.isSpectator(), player.isPassenger(),
            player.getAbilities().flying, player.onGround());
    }

    /** The current this player should feel now, after the config scale, mode and submersion exemptions. */
    private double[] target(ServerPlayer player, ServerLevel level, PlayerWind.Mode mode) {
        double scale = DynamicAtmosphereServerConfig.playerPush()
            ? DynamicAtmosphereServerConfig.playerPushStrength() : 0;
        if (!(scale > 0) || !PlayerWind.pushes(mode) || EntityWindTargets.submerged(player)) return new double[] {0, 0};
        double[] wind = sample(player, level);
        return new double[] {wind[0] * scale, wind[1] * scale};
    }

    private double[] sample(ServerPlayer player, ServerLevel level) {
        var box = player.getBoundingBox();
        PlayerWind.CellLookup world = (cellX, cellY, cellZ) -> {
            int x = cellX * 4, y = cellY * 4, z = cellZ * 4;
            if (level.isOutsideBuildHeight(y)) return null;
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null) return null;
            var v = EffectiveCurrent.at(chunk, cellX, cellY, cellZ);
            return new double[] {v.x, v.y, v.z};
        };
        return PlayerWind.sampleHorizontal(world,
            (box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2, (box.minZ + box.maxZ) / 2);
    }

    /** One status fragment: updates sent, and how often each movement mode was sampled. */
    String status() {
        var text = new StringBuilder("playerWindUpdates=").append(updatesSent).append(" (samples:");
        for (var mode : PlayerWind.Mode.values()) {
            var count = samples.get(mode);
            text.append(' ').append(mode.name().toLowerCase(Locale.ROOT)).append('=')
                .append(count == null ? 0 : count[0]);
        }
        text.append(')');
        return text.toString();
    }
}
