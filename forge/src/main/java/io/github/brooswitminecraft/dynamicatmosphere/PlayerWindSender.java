package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.network.chat.Component;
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
 *
 * <p>Also holds the QA-only crosswind and the probe/measure tools behind
 * {@code /dynamicatmosphere wind}.
 */
final class PlayerWindSender {
    static final double DEFAULT_CROSSWIND_RADIUS = 48;

    private record Sent(double x, double z, long tick) {}

    private static final class Measure {
        final double startX, startZ;
        final long endTick;
        final int ticks;
        final EnumMap<PlayerWind.Mode, int[]> modes = new EnumMap<>(PlayerWind.Mode.class);
        double windX, windZ;

        Measure(double startX, double startZ, long endTick, int ticks) {
            this.startX = startX; this.startZ = startZ; this.endTick = endTick; this.ticks = ticks;
        }
    }

    private final Map<ServerPlayer, Sent> lastSent = new WeakHashMap<>();
    private final Map<ServerPlayer, Measure> measures = new WeakHashMap<>();
    private final EnumMap<PlayerWind.Mode, long[]> samples = new EnumMap<>(PlayerWind.Mode.class);
    private long updatesSent;
    private PlayerWind.Crosswind crosswind;

    void tick(ServerPlayer player, ServerLevel level) {
        long now = level.getGameTime();
        var mode = mode(player);
        var measure = measures.get(player);
        if (measure != null) finishOrCount(player, level, measure, mode, now);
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

    /** The current this player should feel now, after the config scale and mode exemptions. */
    private double[] target(ServerPlayer player, ServerLevel level, PlayerWind.Mode mode) {
        double scale = DynamicAtmosphereServerConfig.playerPush()
            ? DynamicAtmosphereServerConfig.playerPushStrength() : 0;
        if (!(scale > 0) || !PlayerWind.pushes(mode)) return new double[] {0, 0};
        double[] wind = sample(player, level);
        return new double[] {wind[0] * scale, wind[1] * scale};
    }

    private double[] sample(ServerPlayer player, ServerLevel level) {
        var box = player.getBoundingBox();
        String dimension = level.dimension().location().toString();
        PlayerWind.CellLookup world = (cellX, cellY, cellZ) -> {
            int x = cellX * 4, y = cellY * 4, z = cellZ * 4;
            if (level.isOutsideBuildHeight(y)) return null;
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null) return null;
            var v = AtmosphereMomentum.current(chunk, AtmosphereMomentum.index(x, y, z));
            return new double[] {v.x, v.y, v.z};
        };
        return PlayerWind.sampleHorizontal(PlayerWind.withCrosswind(world, crosswind, dimension),
            (box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2, (box.minZ + box.maxZ) / 2);
    }

    // ---- QA tools -------------------------------------------------------------------------

    String setCrosswind(ServerPlayer player, double x, double z, double radius) {
        crosswind = new PlayerWind.Crosswind(player.level().dimension().location().toString(),
            player.getX(), player.getZ(), radius, x, z);
        return String.format(Locale.ROOT,
            "QA crosswind on: (%.3f, %.3f) within %.0f blocks of %.1f, %.1f in %s. Player push only; not saved.",
            crosswind.x(), crosswind.z(), radius, crosswind.centerX(), crosswind.centerZ(), crosswind.dimension());
    }

    String clearCrosswind() {
        boolean had = crosswind != null;
        crosswind = null;
        return had ? "QA crosswind off." : "No QA crosswind was on.";
    }

    String probe(ServerPlayer player, ServerLevel level) {
        var pos = player.blockPosition();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        var raw = chunk == null ? net.minecraft.world.phys.Vec3.ZERO
            : AtmosphereMomentum.current(chunk, AtmosphereMomentum.index(pos.getX(), pos.getY(), pos.getZ()));
        double[] sampled = sample(player, level);
        var mode = mode(player);
        double[] target = target(player, level, mode);
        double magnitude = Math.hypot(target[0], target[1]);
        double push = PlayerWind.response(magnitude);
        var sent = lastSent.get(player);
        return String.format(Locale.ROOT,
            "Wind probe: simulated current in your cell (%.3f, %.3f, %.3f); QA crosswind %s; "
                + "sampled horizontal (%.3f, %.3f); mode %s; target after config (%.3f, %.3f) |w|=%.3f "
                + "-> push %.0f%% (up to %.4f b/t added per tick, cap %.2f b/s along); last sent %s; "
                + "playerPush=%s strength=%.2f",
            raw.x, raw.y, raw.z,
            crosswind == null ? "off" : String.format(Locale.ROOT, "on (%.3f, %.3f) r=%.0f",
                crosswind.x(), crosswind.z(), crosswind.radius()),
            sampled[0], sampled[1], mode.name().toLowerCase(Locale.ROOT), target[0], target[1], magnitude,
            100 * push, PlayerWind.MAX_ACCELERATION * push, 20 * PlayerWind.MAX_SPEED * push,
            sent == null ? "none" : String.format(Locale.ROOT, "(%.3f, %.3f)", sent.x, sent.z),
            DynamicAtmosphereServerConfig.playerPush(), DynamicAtmosphereServerConfig.playerPushStrength());
    }

    String startMeasure(ServerPlayer player, ServerLevel level, int ticks) {
        measures.put(player, new Measure(player.getX(), player.getZ(), level.getGameTime() + ticks, ticks));
        return "Measuring your horizontal movement for " + ticks + " ticks.";
    }

    private void finishOrCount(ServerPlayer player, ServerLevel level, Measure measure, PlayerWind.Mode mode, long now) {
        measure.modes.computeIfAbsent(mode, ignored -> new int[1])[0]++;
        double[] target = target(player, level, mode);
        measure.windX += target[0];
        measure.windZ += target[1];
        if (now < measure.endTick) return;
        measures.remove(player);
        double dx = player.getX() - measure.startX, dz = player.getZ() - measure.startZ;
        int counted = measure.modes.values().stream().mapToInt(c -> c[0]).sum();
        double wx = counted == 0 ? 0 : measure.windX / counted, wz = counted == 0 ? 0 : measure.windZ / counted;
        double wl = Math.hypot(wx, wz);
        double along = wl > 1.0e-6 ? (dx * wx + dz * wz) / wl : 0;
        double across = wl > 1.0e-6 ? (dz * wx - dx * wz) / wl : 0;
        var modes = new StringBuilder();
        for (var entry : measure.modes.entrySet())
            modes.append(' ').append(entry.getKey().name().toLowerCase(Locale.ROOT)).append('=').append(entry.getValue()[0]);
        player.sendSystemMessage(Component.literal(String.format(Locale.ROOT,
            "Wind measure over %d ticks: moved (%.2f, %.2f), %.2f blocks; %.2f along the mean current, %.2f across; "
                + "mean current (%.3f, %.3f); ticks by mode:%s",
            measure.ticks, dx, dz, Math.hypot(dx, dz), along, across, wx, wz, modes)));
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
        if (crosswind != null) text.append(", qaCrosswind=on");
        return text.toString();
    }
}
