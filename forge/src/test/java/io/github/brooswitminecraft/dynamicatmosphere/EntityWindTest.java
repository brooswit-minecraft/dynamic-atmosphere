package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Same wind versus no wind, measured on a per-tick model of vanilla 1.21.1 motion: the entity's
 * own tick moves it and applies its drag and gravity, then the server push runs after that tick,
 * as the entity tick event does. Drag constants are vanilla's: items on an ordinary block keep
 * 0.6 * 0.98 of their horizontal speed per tick, idle mobs on the ground 0.6 * 0.91, boats on
 * water about 0.9, and arrows in air 0.99 with 0.05 gravity.
 */
class EntityWindTest {
    private static final double ITEM_GROUND_DRAG = 0.6 * 0.98;
    private static final double MOB_GROUND_DRAG = 0.6 * 0.91;
    private static final double BOAT_WATER_DRAG = 0.9;
    private static final double ARROW_DRAG = 0.99;
    private static final double ARROW_GRAVITY = 0.05;

    /** Ground-bound drift along x: {displacement, final speed}. */
    static double[] drift(EntityWind.Profile profile, double drag, double current, int ticks) {
        double x = 0, v = 0;
        for (int tick = 0; tick < ticks; tick++) {
            x += v;
            v *= drag;
            double[] added = EntityWind.push(profile, current, 0, 0, v, 0, 0);
            if (added != null) v += added[0];
        }
        return new double[] {x, v};
    }

    /** An arrow fired along +z at {@code speed} through a crosswind along +x: {x, z} after {@code ticks}. */
    static double[] arrow(double speed, double crosswind, int ticks) {
        double x = 0, y = 0, z = 0, vx = 0, vy = 0, vz = speed;
        for (int tick = 0; tick < ticks; tick++) {
            x += vx; y += vy; z += vz;
            vx *= ARROW_DRAG; vy *= ARROW_DRAG; vz *= ARROW_DRAG;
            vy -= ARROW_GRAVITY;
            double[] added = EntityWind.push(EntityWind.PROJECTILE, crosswind, 0, 0, vx, vy, vz);
            if (added != null) { vx += added[0]; vy += added[1]; vz += added[2]; }
        }
        return new double[] {x, z};
    }

    private static final double ZOMBIE_VOLUME = 0.6 * 0.6 * 1.95;
    private static final double COW_VOLUME = 0.9 * 0.9 * 1.4;
    private static final double IRON_GOLEM_VOLUME = 1.4 * 1.4 * 2.7;

    @Test void droppedItemDriftsMeasurablyAndOnlyInWind() {
        var still = drift(EntityWind.LOOSE, ITEM_GROUND_DRAG, 0, 100);
        var windy = drift(EntityWind.LOOSE, ITEM_GROUND_DRAG, 0.5, 100);
        assertEquals(0, still[0]);
        // A half-strength current moves an item on the ground about 2.1 blocks in five seconds.
        assertTrue(windy[0] > 1.5, "item drift " + windy[0]);
        assertTrue(windy[0] < 3.0, "item drift " + windy[0]);
    }

    @Test void groundedMobDriftsLessThanItemAndHeavyMobLessStill() {
        double item = drift(EntityWind.LOOSE, ITEM_GROUND_DRAG, 0.5, 100)[0];
        double zombie = drift(EntityWind.profile(EntityWind.Kind.MOB, ZOMBIE_VOLUME, true), MOB_GROUND_DRAG, 0.5, 100)[0];
        double cow = drift(EntityWind.profile(EntityWind.Kind.MOB, COW_VOLUME, true), MOB_GROUND_DRAG, 0.5, 100)[0];
        double golem = drift(EntityWind.profile(EntityWind.Kind.MOB, IRON_GOLEM_VOLUME, true), MOB_GROUND_DRAG, 0.5, 100)[0];
        assertEquals(0, drift(EntityWind.profile(EntityWind.Kind.MOB, ZOMBIE_VOLUME, true), MOB_GROUND_DRAG, 0, 100)[0]);
        assertTrue(zombie > 0.15, "zombie drift " + zombie);
        assertTrue(item > 3 * zombie, "item " + item + " vs zombie " + zombie);
        assertTrue(zombie > cow && cow > golem && golem > 0, zombie + " > " + cow + " > " + golem);
    }

    @Test void airborneMobGetsMoreThanGrounded() {
        var grounded = EntityWind.profile(EntityWind.Kind.MOB, ZOMBIE_VOLUME, true);
        var airborne = EntityWind.profile(EntityWind.Kind.MOB, ZOMBIE_VOLUME, false);
        assertEquals(2 * grounded.acceleration(), airborne.acceleration(), 1e-12);
        assertEquals(grounded.maxAlong(), airborne.maxAlong(), 1e-12);
    }

    @Test void arrowBendsSlightlyInCrosswindWithoutLosingRange() {
        var still = arrow(3.0, 0, 20);
        var windy = arrow(3.0, 0.5, 20);
        assertEquals(0, still[0]);
        // Over a 20-tick, roughly 50-block flight a half-strength crosswind bends it about 0.27 blocks.
        assertTrue(windy[0] > 0.2 && windy[0] < 0.4, "arrow drift " + windy[0]);
        assertEquals(still[1], windy[1], 1e-9, "a crosswind does not change range");
        var strong = arrow(3.0, 1.0, 20);
        assertTrue(strong[0] > windy[0] && strong[0] < 1.2, "full-strength drift " + strong[0]);
    }

    @Test void boatDriftsGently() {
        double boat = drift(EntityWind.HEAVY, BOAT_WATER_DRAG, 0.5, 100)[0];
        double item = drift(EntityWind.LOOSE, ITEM_GROUND_DRAG, 0.5, 100)[0];
        assertTrue(boat > 0.5, "boat drift " + boat);
        assertEquals(0, drift(EntityWind.HEAVY, BOAT_WATER_DRAG, 0, 100)[0]);
        // Water lets a boat coast, so it can travel as far as a dropped item, but it gains speed slower.
        var boatPush = EntityWind.push(EntityWind.HEAVY, 0.5, 0, 0, 0, 0, 0);
        var itemPush = EntityWind.push(EntityWind.LOOSE, 0.5, 0, 0, 0, 0, 0);
        assertTrue(boatPush[0] < itemPush[0] / 4);
        assertTrue(item > 0);
    }

    @Test void speedAlongCurrentNeverExceedsItsLimit() {
        for (var profile : new EntityWind.Profile[] {EntityWind.LOOSE, EntityWind.PROJECTILE, EntityWind.HEAVY,
                EntityWind.profile(EntityWind.Kind.MOB, ZOMBIE_VOLUME, false)}) {
            double v = drift(profile, 1.0, 0.8, 2000)[1];
            assertTrue(v <= profile.maxAlong() * 0.8 + 1e-12, profile + " reached " + v);
        }
        assertNull(EntityWind.push(EntityWind.LOOSE, 1, 0, 0, 0.5, 0, 0), "already faster than the current");
    }

    @Test void crosswindLeavesMotionAcrossItAlone() {
        double[] added = EntityWind.push(EntityWind.LOOSE, 0.5, 0, 0, 0, -0.3, 2.0);
        assertEquals(0, added[1]);
        assertEquals(0, added[2]);
        assertTrue(added[0] > 0);
    }

    @Test void exemptEntitiesAndStillAirGetNothing() {
        assertNull(EntityWind.push(EntityWind.profile(EntityWind.Kind.NONE, 1, true), 1, 0, 0, 0, 0, 0));
        assertNull(EntityWind.push(EntityWind.LOOSE, 0, 0, 0, 0, 0, 0));
        assertNull(EntityWind.push(EntityWind.LOOSE, Double.NaN, 0, 0, 0, 0, 0));
    }

    @Test void serverNeverPushesPlayers() {
        // Players are classified NONE on the server; their push runs on their own client.
        for (var kind : EntityWind.Kind.values()) assertNotEquals("PLAYER", kind.name());
        assertFalse(EntityWind.profile(EntityWind.Kind.NONE, ZOMBIE_VOLUME, true).pushes());
    }

    @Test void clientResyncIsStaggeredAndOccasional() {
        int due = 0;
        for (long tick = 0; tick < 40; tick++) if (EntityWind.resyncDue(tick, 7)) due++;
        assertEquals(10, due);
        assertNotEquals(EntityWind.resyncDue(0, 0), EntityWind.resyncDue(0, 1));
        assertTrue(EntityWind.LOOSE.resyncsClient() && EntityWind.PROJECTILE.resyncsClient());
        assertFalse(EntityWind.HEAVY.resyncsClient());
        assertFalse(EntityWind.profile(EntityWind.Kind.MOB, 1, true).resyncsClient());
    }

    @Test
    void onlyEyesBelowTheFluidSurfaceCountAsSubmerged() {
        double surface = 8.0 / 9;
        assertTrue(EntityWind.submerged(62.5, 62, surface));
        assertTrue(EntityWind.submerged(-3.5, -4, 1), "a block with fluid above it is full");
        assertFalse(EntityWind.submerged(62.9, 62, surface), "a floating item's eyes are above the surface");
        assertFalse(EntityWind.submerged(62 + surface, 62, surface));
    }
}
