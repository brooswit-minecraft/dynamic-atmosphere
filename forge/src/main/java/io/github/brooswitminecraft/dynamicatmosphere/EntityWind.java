package io.github.brooswitminecraft.dynamicatmosphere;

/**
 * How strongly an air current pushes each kind of non-player entity, as pure arithmetic so it
 * can be tested without a game. {@link EntityWindTargets} decides which kind an entity is and
 * applies the push on the server, which stays the movement authority for every non-player.
 *
 * <p>The push keeps the shape the server has always used: each tick it adds velocity along the
 * local current, at most {@code acceleration * current}, and stops adding once the entity's
 * speed along the current reaches {@code maxAlong * current}. Motion across the current is
 * never touched, so a crosswind bends a path without slowing it. A current has magnitude at most
 * 1, so both limits shrink with weaker currents. What changes per kind is the two limits:
 * loose items drift hardest, in-flight projectiles get a small sustained crosswind, mobs get a
 * push that shrinks with their size and halves again on the ground, and heavy free movers such as
 * boats, carts off rails, primed TNT and falling blocks get a gentle one.
 */
public final class EntityWind {
    public enum Kind {
        /** No push: players (their own game applies theirs), anchored, decorative, riding, client-driven, or unknown. */
        NONE,
        /** Dropped items and experience orbs. */
        LOOSE,
        /** Arrows, thrown items, fireballs and other projectiles while they are flying. */
        PROJECTILE,
        /** Living non-player entities with their own movement. */
        MOB,
        /** Unridden or mob-ridden vanilla boats, minecarts off rails, primed TNT, falling blocks. */
        HEAVY
    }

    /**
     * @param acceleration largest velocity added per tick, in units of the current
     * @param maxAlong speed along the current above which nothing is added, in units of the current
     * @param resyncsClient whether the client simulates this entity's motion itself, so it needs an
     *        occasional velocity update to stay close to the server; entities the client only
     *        interpolates toward server positions (mobs, boats, carts) need none
     */
    public record Profile(double acceleration, double maxAlong, boolean resyncsClient) {
        public boolean pushes() { return acceleration > 0 && maxAlong > 0; }
    }

    static final Profile NONE = new Profile(0, 0, false);
    static final Profile LOOSE = new Profile(0.018, 0.35, true);
    static final Profile PROJECTILE = new Profile(0.003, 0.10, true);
    static final Profile HEAVY = new Profile(0.004, 0.15, false);
    static final double MOB_ACCELERATION = 0.008;
    static final double MOB_MAX_ALONG = 0.20;
    /** Bounding-box volume (width * width * height) at which a mob gets the full mob push. */
    static final double MOB_REFERENCE_VOLUME = 0.65;
    static final double MOB_MIN_SCALE = 0.1;
    static final double MOB_GROUNDED_SCALE = 0.5;
    /** Client-simulated entities get a velocity update at most this often while pushed. */
    static final int RESYNC_INTERVAL_TICKS = 4;

    private EntityWind() {}

    /** Push limits for one kind; {@code volume} and {@code onGround} matter only for mobs. */
    public static Profile profile(Kind kind, double volume, boolean onGround) {
        return switch (kind) {
            case NONE -> NONE;
            case LOOSE -> LOOSE;
            case PROJECTILE -> PROJECTILE;
            case HEAVY -> HEAVY;
            case MOB -> {
                double scale = volume > 0 ? Math.min(1, MOB_REFERENCE_VOLUME / volume) : 1;
                scale = Math.max(MOB_MIN_SCALE, scale);
                double acceleration = MOB_ACCELERATION * scale * (onGround ? MOB_GROUNDED_SCALE : 1);
                yield new Profile(acceleration, MOB_MAX_ALONG * scale, false);
            }
        };
    }

    /**
     * Velocity to add this tick for a current {@code (cx, cy, cz)} and the entity's velocity
     * {@code (vx, vy, vz)}, or {@code null} when nothing should be added.
     */
    public static double[] push(Profile profile, double cx, double cy, double cz,
                                double vx, double vy, double vz) {
        if (!profile.pushes()) return null;
        double lengthSqr = cx * cx + cy * cy + cz * cz;
        if (!(lengthSqr >= 1.0e-8) || !Double.isFinite(lengthSqr)) return null;
        double along = (vx * cx + vy * cy + vz * cz) / lengthSqr;
        if (!(along < profile.maxAlong())) return null;
        double scale = Math.min(profile.acceleration(), profile.maxAlong() - along);
        return new double[] {cx * scale, cy * scale, cz * scale};
    }

    /** Whether eyes at {@code eyeY} are under a fluid that fills {@code fluidHeight} (0 to 1) of block {@code blockY}. */
    public static boolean submerged(double eyeY, int blockY, double fluidHeight) {
        return eyeY < blockY + fluidHeight;
    }

    /** Staggered by entity id so entities in the same current do not all update on one tick. */
    public static boolean resyncDue(long gameTime, int entityId) {
        return Math.floorMod(gameTime + entityId, RESYNC_INTERVAL_TICKS) == 0;
    }
}
