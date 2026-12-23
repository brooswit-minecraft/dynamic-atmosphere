package io.github.brooswitminecraft.dynamicatmosphere.qafixture;

import io.github.brooswitminecraft.dynamicatmosphere.EntityWind;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Test tools for the non-player wind push, behind {@code /qafixture wind entities}.
 *
 * <p>A steady in-memory crosswind that only the non-player push sees, so arrows, items and mobs
 * can be compared with the wind off and on without waiting for a real current. It is never saved
 * and never touches the simulated currents, spreading, particles or the player push (the player
 * crosswind in {@link QaPlayerWind} is separate). A timed measurement records how far each
 * nearby non-player entity moved and on how many ticks it was pushed, and notes when a projectile
 * stopped (lodged) and how far it moved after that.
 */
public final class QaEntityWind {
    static final int MAX_TRACKED = 64;
    static final int MAX_LISTED = 12;

    private static final class Track {
        final String type;
        final double startX, startY, startZ;
        int pushedTicks;
        EntityWind.Kind kind = EntityWind.Kind.NONE;
        Vec3 lodgedAt;
        long lodgedTick = -1;

        Track(Entity entity, double x, double y, double z) {
            this.type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            this.startX = x; this.startY = y; this.startZ = z;
        }
    }

    private static final class Measure {
        final CommandSourceStack source;
        final ServerLevel level;
        final Vec3 center;
        final double radius;
        final long startTick, endTick;
        final Map<Entity, Track> tracks = new IdentityHashMap<>();
        int skipped;

        Measure(CommandSourceStack source, ServerLevel level, Vec3 center, double radius, long startTick, int ticks) {
            this.source = source; this.level = level; this.center = center; this.radius = radius;
            this.startTick = startTick; this.endTick = startTick + ticks;
        }
    }

    private static Crosswind crosswind;
    private static Measure measure;
    private static boolean lastPushed;

    static void reset() {
        crosswind = null;
        measure = null;
    }

    static String setCrosswind(ServerLevel level, Vec3 center, double x, double z, double radius) {
        crosswind = new Crosswind(level.dimension().location().toString(), center.x, center.z, radius, x, z);
        return String.format(Locale.ROOT,
            "QA entity crosswind on: (%.3f, %.3f) within %.0f blocks of %.1f, %.1f in %s. "
                + "Non-player push only (players use /qafixture wind crosswind); not saved.",
            crosswind.x(), crosswind.z(), radius, crosswind.centerX(), crosswind.centerZ(), crosswind.dimension());
    }

    static String clearCrosswind() {
        boolean had = crosswind != null;
        crosswind = null;
        return had ? "QA entity crosswind off." : "No QA entity crosswind was on.";
    }

    /** The test current for this entity's cell, or {@code null} where the QA crosswind does not reach. */
    public static Vec3 currentOverride(Entity entity, ServerLevel level) {
        var wind = crosswind;
        return wind == null || !wind.covers(level, entity.blockPosition()) ? null : new Vec3(wind.x(), 0, wind.z());
    }

    static String startMeasure(CommandSourceStack source, ServerLevel level, int ticks, double radius) {
        var center = source.getPosition();
        var next = new Measure(source, level, center, radius, level.getGameTime(), ticks);
        for (var entity : level.getEntities((Entity) null, new net.minecraft.world.phys.AABB(
                center.x - radius, center.y - radius, center.z - radius,
                center.x + radius, center.y + radius, center.z + radius),
                e -> !(e instanceof Player) && within(e.position(), center, radius))) {
            if (next.tracks.size() >= MAX_TRACKED) { next.skipped++; continue; }
            next.tracks.put(entity, new Track(entity, entity.getX(), entity.getY(), entity.getZ()));
        }
        measure = next;
        return String.format(Locale.ROOT,
            "Measuring %d non-player entities within %.0f blocks for %d ticks; entities that appear in range "
                + "during it (such as arrows you fire) are added. QA entity crosswind is %s.",
            next.tracks.size(), radius, ticks, crosswind == null ? "off" : "on");
    }

    private static boolean within(Vec3 position, Vec3 center, double radius) {
        return position.distanceToSqr(center) <= radius * radius;
    }

    /** Called with the result of the mod's own push for this entity, when it ran at all this tick. */
    public static void pushed(boolean pushed) {
        lastPushed = pushed;
    }

    /** Called after each non-player entity's wind step, whether or not it was pushed. */
    public static void observe(Entity entity, ServerLevel level) {
        boolean pushed = lastPushed;
        lastPushed = false;
        var active = measure;
        if (active == null || active.level != level) return;
        var track = active.tracks.get(entity);
        if (track == null) {
            if (!within(entity.position(), active.center, active.radius)) return;
            if (active.tracks.size() >= MAX_TRACKED) { active.skipped++; return; }
            // First seen after its own first tick: start from where that tick began.
            track = new Track(entity, entity.xo, entity.yo, entity.zo);
            active.tracks.put(entity, track);
        }
        if (pushed) track.pushedTicks++;
        EntityWind.Kind kind = Hidden.WIND_KIND.read(entity);
        if (kind != EntityWind.Kind.NONE) {
            track.kind = kind;
        } else if (track.kind == EntityWind.Kind.PROJECTILE && track.lodgedAt == null) {
            track.lodgedAt = entity.position();
            track.lodgedTick = level.getGameTime() - active.startTick;
        }
    }

    /** Finishes a measurement once its time is up. Call once per server tick. */
    static void tick() {
        var active = measure;
        if (active == null || active.level.getGameTime() < active.endTick) return;
        measure = null;
        report(active);
    }

    private static void report(Measure active) {
        var wind = crosswind;
        double wl = wind == null ? 0 : Math.hypot(wind.x(), wind.z());
        double ux = wl > 1.0e-6 ? wind.x() / wl : 0, uz = wl > 1.0e-6 ? wind.z() / wl : 0;
        Map<EntityWind.Kind, double[]> byKind = new EnumMap<>(EntityWind.Kind.class);
        List<String> lines = new ArrayList<>();
        for (var entry : active.tracks.entrySet()) {
            var entity = entry.getKey();
            var track = entry.getValue();
            double dx = entity.getX() - track.startX, dy = entity.getY() - track.startY, dz = entity.getZ() - track.startZ;
            double along = dx * ux + dz * uz;
            var sum = byKind.computeIfAbsent(track.kind, ignored -> new double[3]);
            sum[0]++; sum[1] += along; sum[2] += track.pushedTicks;
            if (lines.size() >= MAX_LISTED) continue;
            String lodged = track.lodgedAt == null ? "" : String.format(Locale.ROOT,
                "; stopped at tick %d, moved %.3f since", track.lodgedTick, entity.position().distanceTo(track.lodgedAt));
            lines.add(String.format(Locale.ROOT, "  %s #%d [%s]%s: moved (%.2f, %.2f, %.2f)%s, pushed %d ticks%s",
                track.type, entity.getId(), track.kind.name().toLowerCase(Locale.ROOT), entity.isRemoved() ? " (removed)" : "",
                dx, dy, dz, wind == null ? "" : String.format(Locale.ROOT, ", %.2f along the QA crosswind", along),
                track.pushedTicks, lodged));
        }
        var summary = new StringBuilder();
        for (var entry : byKind.entrySet()) {
            var sum = entry.getValue();
            summary.append(' ').append(entry.getKey().name().toLowerCase(Locale.ROOT)).append('=').append((int) sum[0]);
            if (wind != null) summary.append(String.format(Locale.ROOT, " (mean %.2f along)", sum[1] / sum[0]));
        }
        send(active.source, String.format(Locale.ROOT,
            "Entity wind measure over %d ticks, QA entity crosswind %s: %d entities by kind:%s%s",
            active.endTick - active.startTick,
            wind == null ? "off" : String.format(Locale.ROOT, "(%.3f, %.3f)", wind.x(), wind.z()),
            active.tracks.size(), summary, active.skipped > 0 ? "; " + active.skipped + " more not tracked" : ""));
        for (var line : lines) send(active.source, line);
        if (active.tracks.size() > lines.size())
            send(active.source, "  ... " + (active.tracks.size() - lines.size()) + " more not listed");
    }

    private static void send(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
    }

    private QaEntityWind() { }
}
