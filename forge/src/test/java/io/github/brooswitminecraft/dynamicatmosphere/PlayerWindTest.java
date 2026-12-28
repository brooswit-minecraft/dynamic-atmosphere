package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlayerWindTest {
    // Simplified vanilla client horizontal physics, per tick: push, input, move, friction.
    private static final double GROUND_FRICTION = 0.546; // 0.6 block slipperiness * 0.91
    private static final double AIR_FRICTION = 0.91;
    private static final double WALK_INPUT = 0.1;

    private record Run(double distance, double finalSpeed, double maxPush, double maxPushChange) {}

    /** Runs one movement mode for a number of ticks in a steady full-strength east wind. */
    private static Run run(PlayerWind.Mode mode, double inputX, double friction, int ticks) {
        var follower = new PlayerWind.Follower();
        double vx = 0, x = 0, maxPush = 0, maxChange = 0, previous = 0;
        for (int tick = 0; tick < ticks; tick++) {
            if (tick % PlayerWind.SAMPLE_INTERVAL_TICKS == 0) follower.receive(1, 0);
            double push = follower.step(vx, 0, PlayerWind.pushes(mode), false)[0];
            maxPush = Math.max(maxPush, Math.abs(push));
            maxChange = Math.max(maxChange, Math.abs(push - previous));
            previous = push;
            vx += push + inputX;
            x += vx;
            vx *= friction;
        }
        return new Run(x, vx, maxPush, maxChange);
    }

    @Test void creativeFlightSpectatorAndRidersAreNeverPushed() {
        assertEquals(PlayerWind.Mode.CREATIVE_FLIGHT, PlayerWind.mode(false, false, true, false));
        assertEquals(PlayerWind.Mode.EXEMPT, PlayerWind.mode(true, false, false, true));
        assertEquals(PlayerWind.Mode.EXEMPT, PlayerWind.mode(false, true, false, true));
        for (var mode : new PlayerWind.Mode[] {PlayerWind.Mode.CREATIVE_FLIGHT, PlayerWind.Mode.EXEMPT}) {
            var result = run(mode, 0, AIR_FRICTION, 200);
            assertEquals(0, result.distance(), 1e-12, mode.name());
        }
    }

    @Test void groundAndAirDriftNoticeablyButStayBounded() {
        var ground = run(PlayerWind.Mode.GROUNDED, 0, GROUND_FRICTION, 200);
        var air = run(PlayerWind.Mode.AIRBORNE, 0, AIR_FRICTION, 200);
        // Standing in a full current: a clear drift of at least half a block per second...
        assertTrue(ground.distance() / 10 > 0.5, "ground drift " + ground.distance() / 10 + " b/s");
        // ...but bounded, and never faster than the cap while airborne.
        assertTrue(ground.distance() / 10 < 1.5, "ground drift " + ground.distance() / 10 + " b/s");
        assertTrue(air.finalSpeed() <= PlayerWind.MAX_SPEED + 1e-9, "air drift " + air.finalSpeed());
        assertTrue(air.distance() > ground.distance());
        assertTrue(ground.maxPush() <= PlayerWind.MAX_ACCELERATION + 1e-12);
        assertTrue(air.maxPush() <= PlayerWind.MAX_ACCELERATION + 1e-12);
    }

    @Test void walkingStaysResponsiveAndThePushRampsInWithoutSteps() {
        var with = run(PlayerWind.Mode.GROUNDED, WALK_INPUT, GROUND_FRICTION, 100);
        var against = run(PlayerWind.Mode.GROUNDED, -WALK_INPUT, GROUND_FRICTION, 100);
        var still = run(PlayerWind.Mode.EXEMPT, WALK_INPUT, GROUND_FRICTION, 100);
        // Walking straight into a full current keeps at least 75% of normal walking distance,
        // and walking with it gains at most 25%.
        assertTrue(-against.distance() > 0.75 * still.distance(), against.distance() + " vs " + still.distance());
        assertTrue(with.distance() < 1.25 * still.distance(), with.distance() + " vs " + still.distance());
        var air = run(PlayerWind.Mode.AIRBORNE, 0, AIR_FRICTION, 100);
        // Fading in plus smoothing never changes the push by more than 15% of its maximum per tick.
        assertTrue(air.maxPushChange() <= 0.15 * PlayerWind.MAX_ACCELERATION,
            "largest tick-to-tick change " + air.maxPushChange());
    }

    @Test void weakCurrentsStillPushButLessThanStrongOnes() {
        assertEquals(0.5, PlayerWind.response(0.25), 1e-12);
        assertEquals(1, PlayerWind.response(4), 1e-12);
        assertEquals(0, PlayerWind.response(0), 0);
        assertArrayEquals(new double[] {0, 0.5}, PlayerWind.pushFor(0, 0.25), 1e-12);
        double weak = PlayerWind.acceleration(PlayerWind.pushFor(0.25, 0)[0], 0, 0, 0, 1)[0];
        double strong = PlayerWind.acceleration(1, 0, 0, 0, 1)[0];
        assertTrue(weak > 0 && weak < strong);
        assertEquals(0.5 * PlayerWind.MAX_ACCELERATION, weak, 1e-12);
        assertArrayEquals(new double[] {0, 0}, PlayerWind.acceleration(1, 0, 0, 0, 0), 0);
        // Already moving with the current at its cap: nothing more is added.
        assertArrayEquals(new double[] {0, 0}, PlayerWind.acceleration(1, 0, PlayerWind.MAX_SPEED, 0, 1), 0);
        // Sideways motion is never touched.
        assertEquals(0, PlayerWind.acceleration(1, 0, 0, 0.3, 1)[1], 0);
    }

    @Test void aStepInTheSampledCurrentIsSpreadOverSeveralTicks() {
        var follower = new PlayerWind.Follower();
        for (int i = 0; i < 60; i++) { follower.receive(1, 0); follower.step(0, 0, true, false); }
        follower.receive(-1, 0); // a sharp reversal, as at a cell boundary
        double first = follower.windX();
        follower.step(0, 0, true, false);
        assertTrue(follower.windX() > 0.4, "smoothed wind must not jump; got " + follower.windX());
        for (int i = 0; i < 30; i++) follower.step(0, 0, true, false);
        assertTrue(follower.windX() < -0.95, "and still converges; got " + follower.windX() + " from " + first);
    }

    @Test void currentFadesWhenTheServerGoesQuietOrThePlayerStartsFlying() {
        var follower = new PlayerWind.Follower();
        follower.receive(1, 0);
        for (int i = 0; i < 20; i++) follower.step(0, 0, true, false);
        assertEquals(1, follower.engaged(), 1e-12);
        follower.step(0, 0, false, false);
        assertEquals(1 - 1.0 / PlayerWind.ENGAGE_TICKS, follower.engaged(), 1e-12);
        for (int i = 0; i < PlayerWind.STALE_TICKS + 40; i++) follower.step(0, 0, true, false);
        assertEquals(0, follower.windX(), 1e-3);
    }

    /** An established east wind, felt in full. */
    private static PlayerWind.Follower blown() {
        var follower = new PlayerWind.Follower();
        for (int i = 0; i < 40; i++) {
            if (i % PlayerWind.SAMPLE_INTERVAL_TICKS == 0) follower.receive(1, 0);
            follower.step(0, 0, true, false);
        }
        assertTrue(follower.step(0, 0, true, false)[0] > 0.9 * PlayerWind.MAX_ACCELERATION);
        return follower;
    }

    @Test void goingUnderAFluidStopsThePushOnThatVeryTick() {
        // Without any new sample, with the zero sample just in, and with an older windy one still arriving.
        for (double[] sample : new double[][] {null, {0, 0}, {1, 0}}) {
            var follower = blown();
            for (int tick = 0; tick < 50; tick++) {
                if (sample != null) follower.receive(sample[0], sample[1]);
                assertArrayEquals(new double[] {0, 0}, follower.step(0, 0, true, true), 0, "tick " + tick);
            }
            assertEquals(0, follower.windX(), 0);
            assertEquals(0, follower.engaged(), 0);
        }
    }

    @Test void theWindFadesInAgainAfterResurfacing() {
        // A dip too short for the server to notice: no new sample comes, and the old one still counts.
        var follower = blown();
        for (int i = 0; i < 2; i++) follower.step(0, 0, true, true);
        double previous = 0;
        for (int tick = 0; tick < 40; tick++) {
            double push = follower.step(0, 0, true, false)[0];
            assertTrue(push >= previous && push - previous <= 0.15 * PlayerWind.MAX_ACCELERATION, "tick " + tick + ": " + push);
            previous = push;
        }
        assertTrue(previous > 0.9 * PlayerWind.MAX_ACCELERATION);

        // A long dive: the server has said zero, so the air is still until it reports wind again.
        follower = blown();
        follower.receive(0, 0);
        for (int i = 0; i < 20; i++) follower.step(0, 0, true, true);
        for (int i = 0; i < 20; i++) assertArrayEquals(new double[] {0, 0}, follower.step(0, 0, true, false), 0);
        follower.receive(1, 0);
        for (int i = 0; i < 40; i++) previous = follower.step(0, 0, true, false)[0];
        assertTrue(previous > 0.9 * PlayerWind.MAX_ACCELERATION);
    }

    @Test void sampledCurrentIsContinuousAcrossCellBoundaries() {
        PlayerWind.CellLookup lookup = (x, y, z) -> x < 2 ? new double[] {1, 0, 0} : new double[] {0, 0, 1};
        double[] last = null;
        for (double x = 0; x <= 16; x += 0.05) {
            double[] here = PlayerWind.sampleHorizontal(lookup, x, 65, 3);
            if (last != null) {
                double dx = here[0] - last[0], dz = here[1] - last[1];
                assertTrue(Math.sqrt(dx * dx + dz * dz) < 0.02, "jump at x=" + x);
            }
            assertTrue(here[0] * here[0] + here[1] * here[1] <= 1 + 1e-9);
            last = here;
        }
        assertArrayEquals(new double[] {0, 0},
            PlayerWind.sampleHorizontal((x, y, z) -> null, -7.5, -60, 12.25), 0);
    }

    @Test void steadyWindSendsOnlyKeepalivesAndChangesSendPromptly() {
        double[] last = null;
        long lastTick = 0;
        int sent = 0;
        for (long tick = 0; tick < 400; tick += PlayerWind.SAMPLE_INTERVAL_TICKS) {
            if (PlayerWind.shouldSend(last, lastTick, 0.5, 0, tick)) { last = new double[] {0.5, 0}; lastTick = tick; sent++; }
        }
        assertEquals(400 / PlayerWind.KEEPALIVE_TICKS, sent);
        assertTrue(PlayerWind.shouldSend(last, lastTick, 0.6, 0, lastTick + 4));
        assertTrue(PlayerWind.shouldSend(last, lastTick, 0, 0, lastTick + 4));
        assertFalse(PlayerWind.shouldSend(new double[] {0, 0}, 0, 0, 0, 400));
        assertFalse(PlayerWind.shouldSend(null, 0, 0, 0, 0));
        assertTrue(PlayerWind.due(8, 0) && !PlayerWind.due(9, 0) && PlayerWind.due(9, 3));
    }
}
