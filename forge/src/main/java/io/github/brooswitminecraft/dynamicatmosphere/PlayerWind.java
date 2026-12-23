package io.github.brooswitminecraft.dynamicatmosphere;

/**
 * Wind push on players, with the player's own client as the single movement authority.
 *
 * <p>Minecraft lets each client move its own player. The server only ever sees the
 * resulting positions, so a velocity the server writes onto a {@code ServerPlayer} and
 * forces to the client (via {@code hurtMarked}) replaces whatever the client was doing
 * that tick: input, flight and gravity. Done every tick, that read as lag and
 * rubber-banding. Instead the server only samples the local current and sends it to the
 * player now and then; the client smooths that sample and adds a small bounded
 * acceleration once per physics step, before its own movement runs. No server-side
 * player velocity write and no forced motion packet is ever made for wind.
 *
 * <p>This class is pure arithmetic so the behaviour is testable without a game.
 */
public final class PlayerWind {
    /** Server samples each player's local current at most this often (staggered by entity id). */
    static final int SAMPLE_INTERVAL_TICKS = 4;
    /** A steady non-zero current is re-sent this often so the client knows it is still live. */
    static final int KEEPALIVE_TICKS = 40;
    /** The client lets the current fade out if it hears nothing for this long. */
    static final int STALE_TICKS = 100;
    /** Smallest change in the sampled current that is worth a packet. */
    static final double SEND_EPSILON = 0.01;
    /** Per-tick fraction by which the client's smoothed current follows the latest sample. */
    static final double SMOOTHING = 0.25;
    /** Ticks for the push to fade in or out when a player starts or stops being pushable. */
    static final int ENGAGE_TICKS = 10;
    /**
     * Largest velocity added per physics step at full push, in blocks/tick. A fifth of vanilla's
     * ground walking input (0.1), so walking stays responsive even straight into a full current.
     */
    static final double MAX_ACCELERATION = 0.02;
    /** Speed along the current above which no more push is added, at full push: 3 blocks/s. */
    static final double MAX_SPEED = 0.15;
    /** Fraction of the way to {@link #MAX_SPEED} over which the push tapers off. */
    static final double TAPER = 0.5;

    private PlayerWind() {}

    public enum Mode { GROUNDED, AIRBORNE, CREATIVE_FLIGHT, EXEMPT }

    public static Mode mode(boolean spectator, boolean passenger, boolean flying, boolean onGround) {
        if (spectator || passenger) return Mode.EXEMPT;
        if (flying) return Mode.CREATIVE_FLIGHT;
        return onGround ? Mode.GROUNDED : Mode.AIRBORNE;
    }

    public static boolean pushes(Mode mode) {
        return mode == Mode.GROUNDED || mode == Mode.AIRBORNE;
    }

    /** Momentum of one four-block cell; {@code null} or a zero array means still air. */
    interface CellLookup {
        double[] at(int cellX, int cellY, int cellZ);
    }

    /**
     * Horizontal current at a point, blended trilinearly between the eight nearest cell
     * centres so it changes continuously across cell boundaries instead of in steps.
     *
     * @return {x, z}, with magnitude at most 1
     */
    static double[] sampleHorizontal(CellLookup lookup, double x, double y, double z) {
        double fx = x / 4.0 - 0.5, fy = y / 4.0 - 0.5, fz = z / 4.0 - 0.5;
        int cx = (int) Math.floor(fx), cy = (int) Math.floor(fy), cz = (int) Math.floor(fz);
        double tx = fx - cx, ty = fy - cy, tz = fz - cz;
        double sx = 0, sz = 0;
        for (int dz = 0; dz <= 1; dz++) for (int dy = 0; dy <= 1; dy++) for (int dx = 0; dx <= 1; dx++) {
            double weight = (dx == 0 ? 1 - tx : tx) * (dy == 0 ? 1 - ty : ty) * (dz == 0 ? 1 - tz : tz);
            if (weight == 0) continue;
            double[] cell = lookup.at(cx + dx, cy + dy, cz + dz);
            if (cell == null || cell.length < 3) continue;
            if (!Double.isFinite(cell[0]) || !Double.isFinite(cell[2])) continue;
            sx += weight * cell[0];
            sz += weight * cell[2];
        }
        return clampUnit(sx, sz);
    }

    static double[] clampUnit(double x, double z) {
        double length = Math.sqrt(x * x + z * z);
        if (!(length > 1)) return new double[] {x, z};
        return new double[] {x / length, z / length};
    }

    static boolean due(long gameTime, int entityId) {
        return Math.floorMod(gameTime + entityId, SAMPLE_INTERVAL_TICKS) == 0;
    }

    /**
     * Whether a new sample should be sent, given the last sent one ({@code null} if none).
     * Sends on a real change, on a steady non-zero current every {@link #KEEPALIVE_TICKS},
     * and once when the current drops to zero; silent otherwise.
     */
    static boolean shouldSend(double[] lastSent, long lastSentTick, double x, double z, long now) {
        boolean zero = x * x + z * z < 1.0e-8;
        if (lastSent == null) return !zero;
        double dx = x - lastSent[0], dz = z - lastSent[1];
        if (dx * dx + dz * dz >= SEND_EPSILON * SEND_EPSILON) return true;
        boolean lastZero = lastSent[0] * lastSent[0] + lastSent[1] * lastSent[1] < 1.0e-8;
        if (zero) return !lastZero;
        return now - lastSentTick >= KEEPALIVE_TICKS;
    }

    /**
     * How strongly a current of this magnitude pushes, 0 to 1. A square-root response keeps
     * weak currents perceptible (a quarter-strength current pushes at half strength) while
     * the caps still bound a full one.
     */
    static double response(double magnitude) {
        if (!(magnitude > 1.0e-6)) return 0;
        return Math.sqrt(Math.min(1, magnitude));
    }

    /** The push vector for a current: same direction, magnitude {@link #response}(|current|). */
    static double[] pushFor(double windX, double windZ) {
        double magnitude = Math.sqrt(windX * windX + windZ * windZ);
        double push = response(magnitude);
        if (push == 0) return new double[] {0, 0};
        return new double[] {windX / magnitude * push, windZ / magnitude * push};
    }

    /**
     * Velocity to add this physics step for a smoothed push vector (magnitude 0 to 1), given
     * the player's own velocity and how far the push has faded in ({@code engaged}, 0 to 1).
     * Only the component along the push is touched, so sideways input is left alone; the push
     * tapers smoothly to nothing as the player reaches {@code MAX_SPEED * strength} along it, and never
     * exceeds {@code MAX_ACCELERATION * strength}, where strength = |push| * engaged.
     *
     * @return {dvx, dvz}
     */
    static double[] acceleration(double pushX, double pushZ, double velocityX, double velocityZ, double engaged) {
        double magnitude = Math.sqrt(pushX * pushX + pushZ * pushZ);
        double strength = Math.min(1, magnitude) * Math.max(0, Math.min(1, engaged));
        if (!(strength > 1.0e-9)) return new double[] {0, 0};
        double ux = pushX / magnitude, uz = pushZ / magnitude;
        double along = velocityX * ux + velocityZ * uz;
        double cap = MAX_SPEED * strength;
        double room = cap - along;
        if (!(room > 0)) return new double[] {0, 0};
        // Taper linearly over the last half of the way to the cap, so the push eases off
        // instead of cutting out when the player reaches it.
        double add = MAX_ACCELERATION * strength * Math.min(1, room / (TAPER * cap));
        return new double[] {ux * add, uz * add};
    }

    /**
     * A QA-only steady crosswind: a fixed horizontal current over a horizontal radius in one
     * dimension, seen only by the player push. It is held in memory, never saved, and does not
     * touch the simulated currents, spreading or particles.
     */
    record Crosswind(String dimension, double centerX, double centerZ, double radius, double x, double z) {
        Crosswind {
            double[] clamped = clampUnit(x, z);
            x = clamped[0];
            z = clamped[1];
        }

        boolean covers(String dimension, int cellX, int cellZ) {
            if (!this.dimension.equals(dimension)) return false;
            double dx = cellX * 4.0 + 2 - centerX, dz = cellZ * 4.0 + 2 - centerZ;
            return dx * dx + dz * dz <= radius * radius;
        }
    }

    /** Wraps a lookup so cells inside the crosswind report its current instead of their own. */
    static CellLookup withCrosswind(CellLookup base, Crosswind crosswind, String dimension) {
        if (crosswind == null) return base;
        double[] current = {crosswind.x(), 0, crosswind.z()};
        return (x, y, z) -> crosswind.covers(dimension, x, z) ? current : base.at(x, y, z);
    }

    /** Client-side state for the local player: smooths samples and fades the push in and out. */
    public static final class Follower {
        private double targetX, targetZ, windX, windZ, engaged;
        private int ticksSinceSample = STALE_TICKS + 1;

        public void receive(double x, double z) {
            double[] push = pushFor(Double.isFinite(x) ? x : 0, Double.isFinite(z) ? z : 0);
            targetX = push[0];
            targetZ = push[1];
            ticksSinceSample = 0;
        }

        public void reset() {
            targetX = targetZ = windX = windZ = engaged = 0;
            ticksSinceSample = STALE_TICKS + 1;
        }

        public double windX() { return windX; }
        public double windZ() { return windZ; }
        public double engaged() { return engaged; }

        /** Advances one physics step and returns the velocity to add, {dvx, dvz}. */
        public double[] step(double velocityX, double velocityZ, boolean pushes) {
            if (ticksSinceSample < Integer.MAX_VALUE) ticksSinceSample++;
            if (ticksSinceSample > STALE_TICKS) targetX = targetZ = 0;
            windX += (targetX - windX) * SMOOTHING;
            windZ += (targetZ - windZ) * SMOOTHING;
            engaged = Math.max(0, Math.min(1, engaged + (pushes ? 1.0 : -1.0) / ENGAGE_TICKS));
            return acceleration(windX, windZ, velocityX, velocityZ, engaged);
        }
    }
}
