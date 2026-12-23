package io.github.brooswitminecraft.dynamicatmosphere.qafixture;

import io.github.brooswitminecraft.dynamicatmosphere.PlayerWind;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Test tools for the player wind push: a steady crosswind that only the player push sees, a probe
 * of the local sample, and a timed displacement measurement. The mod's own scale, mode exemptions,
 * packets and client push still apply to whatever current is sampled.
 */
public final class QaPlayerWind {
    /** The two private steps of the mod's player wind sender that the tools read. */
    public interface Sender {
        double[] qaSample(ServerPlayer player, ServerLevel level);
        double[] qaTarget(ServerPlayer player, ServerLevel level, PlayerWind.Mode mode);
        Object qaLastSent(ServerPlayer player);
    }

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

    private static final Map<ServerPlayer, Measure> MEASURES = new WeakHashMap<>();
    private static Crosswind crosswind;
    private static Sender sender;

    static void reset() {
        MEASURES.clear();
        crosswind = null;
        sender = null;
    }

    static String setCrosswind(ServerPlayer player, double x, double z, double radius) {
        crosswind = new Crosswind(player.level().dimension().location().toString(),
            player.getX(), player.getZ(), radius, x, z);
        return String.format(Locale.ROOT,
            "QA crosswind on: (%.3f, %.3f) within %.0f blocks of %.1f, %.1f in %s. Player push only; not saved.",
            crosswind.x(), crosswind.z(), radius, crosswind.centerX(), crosswind.centerZ(), crosswind.dimension());
    }

    static String clearCrosswind() {
        boolean had = crosswind != null;
        crosswind = null;
        return had ? "QA crosswind off." : "No QA crosswind was on.";
    }

    /**
     * The horizontal test current at this player, or {@code null} to sample the simulated one.
     * Unlike a simulated current it is not blended across cell edges, so it starts and stops in
     * one step at the edge of the radius.
     */
    public static double[] sampleOverride(ServerPlayer player, ServerLevel level) {
        var wind = crosswind;
        return wind == null || !wind.covers(level, player.blockPosition()) ? null : new double[] {wind.x(), wind.z()};
    }

    /** Called at the start of the mod's own wind step for every player, every tick. */
    public static void observe(Sender current, ServerPlayer player, ServerLevel level) {
        sender = current;
        var measure = MEASURES.get(player);
        if (measure != null) finishOrCount(current, player, level, measure);
    }

    private static PlayerWind.Mode mode(ServerPlayer player) {
        return PlayerWind.mode(player.isSpectator(), player.isPassenger(),
            player.getAbilities().flying, player.onGround());
    }

    static String probe(ServerPlayer player, ServerLevel level) {
        if (sender == null) return "The mod has not run a player wind step yet; try again.";
        var pos = player.blockPosition();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        int index = Hidden.CELL_INDEX.<Integer>read(pos.getX(), pos.getY(), pos.getZ());
        Vec3 raw = chunk == null ? Vec3.ZERO : Hidden.CURRENT.read(chunk, index);
        double[] sampled = sender.qaSample(player, level);
        var mode = mode(player);
        double[] target = sender.qaTarget(player, level, mode);
        double magnitude = Math.hypot(target[0], target[1]);
        double push = Hidden.WIND_RESPONSE.<Double>read(magnitude);
        var sent = sender.qaLastSent(player);
        return String.format(Locale.ROOT,
            "Wind probe: simulated current in your cell (%.3f, %.3f, %.3f); QA crosswind %s; "
                + "sampled horizontal (%.3f, %.3f); mode %s; target after config (%.3f, %.3f) |w|=%.3f "
                + "-> push %.0f%%; last sent %s",
            raw.x, raw.y, raw.z,
            crosswind == null ? "off" : String.format(Locale.ROOT, "on (%.3f, %.3f) r=%.0f",
                crosswind.x(), crosswind.z(), crosswind.radius()),
            sampled[0], sampled[1], mode.name().toLowerCase(Locale.ROOT), target[0], target[1], magnitude,
            100 * push, sent == null ? "none" : sent);
    }

    static String startMeasure(ServerPlayer player, ServerLevel level, int ticks) {
        MEASURES.put(player, new Measure(player.getX(), player.getZ(), level.getGameTime() + ticks, ticks));
        return "Measuring your horizontal movement for " + ticks + " ticks.";
    }

    private static void finishOrCount(Sender current, ServerPlayer player, ServerLevel level, Measure measure) {
        var mode = mode(player);
        measure.modes.computeIfAbsent(mode, ignored -> new int[1])[0]++;
        double[] target = current.qaTarget(player, level, mode);
        measure.windX += target[0];
        measure.windZ += target[1];
        if (level.getGameTime() < measure.endTick) return;
        MEASURES.remove(player);
        double dx = player.getX() - measure.startX, dz = player.getZ() - measure.startZ;
        int counted = measure.modes.values().stream().mapToInt(c -> c[0]).sum();
        double wx = measure.windX / counted, wz = measure.windZ / counted;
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

    private QaPlayerWind() { }
}
