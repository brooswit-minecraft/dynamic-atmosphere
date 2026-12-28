package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How one combined air direction divides the material leaving a cell between its six faces. */
class AirDirectionSpreadTest {
    private static final int FULL = 512;
    private static final Vec3 UP = new Vec3(0, 1, 0);

    /** Amounts after one spread from the middle of an otherwise empty or given neighborhood. */
    private record Outcome(int middle, int east, int west, int up, int down, int south, int north) {
        int total() { return middle + east + west + up + down + south + north; }
    }

    @Test
    void stillAirDividesEvenly() {
        var still = spread(Vec3.ZERO, Map.of(), Map.of());
        assertEquals(new Outcome(74, 73, 73, 73, 73, 73, 73), still);
        assertEquals(still, spread(null, Map.of(), Map.of()));
    }

    @Test
    void aStrongerDirectionFavorsForwardAndLeavesSidesAndBackLess() {
        Outcome previous = spread(Vec3.ZERO, Map.of(), Map.of());
        for (double strength : new double[] {0.1, 0.25, 0.5, 0.75, 1}) {
            var next = spread(UP.scale(strength), Map.of(), Map.of());
            assertTrue(next.up > previous.up, strength + " " + next);
            assertTrue(next.east < previous.east, strength + " " + next);
            assertTrue(next.down < previous.down, strength + " " + next);
            assertTrue(next.up > next.east && next.east > next.down, strength + " " + next);
            assertEquals(next.east, next.west);
            assertEquals(next.east, next.north);
            assertEquals(next.east, next.south);
            assertEquals(FULL, next.total());
            previous = next;
        }
        assertEquals(0, previous.down, "nothing goes against a full-strength direction");
        assertTrue(previous.up >= 4 * (4 * previous.east) * 0.9, "sides together get about a fifth: " + previous);
        assertTrue(previous.east > 0, "sides stay open");
    }

    @Test
    void aCrosswindTiltsTheDirectionInsteadOfClosingSides() {
        var wet = spread(LiquidLift.over(new Vec3(0.6, 0, 0), 64), Map.of(), Map.of());
        assertTrue(wet.up > wet.east && wet.east > wet.north, wet.toString());
        assertTrue(wet.north > wet.west && wet.west > 0, "downwind first, upwind last: " + wet);
        assertEquals(wet.north, wet.south);
        var even = spread(LiquidLift.over(new Vec3(1, 0, 0), 64), Map.of(), Map.of());
        assertEquals(even.up, even.east);
        assertEquals(FULL, even.total());
    }

    @Test
    void anOpposingWindWeakensCancelsOrOverturnsLift() {
        var free = spread(LiquidLift.over(Vec3.ZERO, 64), Map.of(), Map.of());
        var weakened = spread(LiquidLift.over(new Vec3(0, -0.5, 0), 64), Map.of(), Map.of());
        assertTrue(weakened.up < free.up && weakened.up > weakened.down, weakened.toString());
        assertEquals(spread(Vec3.ZERO, Map.of(), Map.of()), spread(LiquidLift.over(new Vec3(0, -1, 0), 64), Map.of(), Map.of()));
        var overturned = spread(LiquidLift.over(new Vec3(0, -1, 0), 32), Map.of(), Map.of());
        assertTrue(overturned.down > overturned.up, overturned.toString());
    }

    @Test
    void aDenseCellAheadSendsTheFlowToOpenSides() {
        var empty = spread(UP, Map.of(), Map.of());
        int upBefore = empty.up;
        for (int held : new int[] {40, 80, 120, 300, FULL}) {
            var dense = spread(UP, Map.of(Face.UP, held), Map.of());
            assertTrue(dense.up - held < upBefore || upBefore == 0, held + " " + dense);
            assertTrue(dense.east >= empty.east, held + " " + dense);
            assertTrue(dense.up <= FULL);
            assertEquals(0, dense.down);
            assertEquals(FULL + held, dense.total());
            upBefore = dense.up - held;
        }
        var full = spread(UP, Map.of(Face.UP, FULL), Map.of());
        assertEquals(FULL, full.up);
        assertTrue(full.east > 3 * empty.east, full + " vs " + empty);
        assertEquals(full.east, full.north);
    }

    @Test
    void aDenseCellAheadInACrosswindSendsTheFlowDownwindFirst() {
        var full = spread(new Vec3(0.6, 0.8, 0), Map.of(Face.UP, FULL), Map.of());
        assertEquals(FULL, full.up);
        assertTrue(full.east > full.north && full.north > full.west, full.toString());
        assertTrue(full.north > 0);
        assertEquals(2 * FULL, full.total());
    }

    @Test
    void aSmallCellAheadFillsToItsRoomAndTheRestIsSharedAgain() {
        var small = spread(UP, Map.of(), Map.of(Face.UP, 48));
        assertEquals(48, small.up);
        // 48 of 2,608 units of room are above, so each side's fair share is 100.
        for (int side : new int[] {small.east, small.west, small.north, small.south}) assertEquals(90, side, 10);
        assertEquals(0, small.down);
        assertEquals(FULL, small.total());
    }

    @Test
    void solidAndUnloadedFacesTakeNothingAtFullStrength() {
        for (int closed : new int[] {0, -1}) {
            var shut = spread(UP, Map.of(), Map.of(Face.UP, closed));
            assertEquals(0, shut.up);
            assertTrue(shut.east > 0);
            assertEquals(FULL, shut.total());
        }
        var only = spread(UP, Map.of(), Map.of(Face.UP, 0, Face.EAST, 0, Face.WEST, 0, Face.NORTH, 0, Face.SOUTH, 0));
        assertEquals(FULL, only.middle, "with only the face behind open, nothing moves");
    }

    @Test
    void randomDirectionsAndFillingsNeverLoseOrOverfill() {
        var random = new Random(172);
        for (int round = 0; round < 20_000; round++) {
            var current = new Vec3(random.nextDouble() * 2 - 1, random.nextDouble() * 2 - 1, random.nextDouble() * 2 - 1);
            if (current.lengthSqr() > 1) current = current.scale(1 / Math.sqrt(current.lengthSqr()));
            var held = new HashMap<Face, Integer>();
            var room = new HashMap<Face, Integer>();
            int before = FULL;
            for (var face : Face.values()) {
                int capacity = random.nextInt(FULL + 1);
                int amount = capacity == 0 ? 0 : random.nextInt(capacity + 1);
                room.put(face, capacity);
                held.put(face, amount);
                before += amount;
            }
            var grid = grid(current, held, room);
            grid.spreadOnly();
            int after = grid.amount(MIDDLE);
            for (var face : Face.values()) {
                int amount = grid.amount(face.key());
                assertTrue(amount <= room.get(face), () -> "overfilled " + face);
                assertTrue(amount >= held.get(face), () -> "drained " + face);
                after += amount;
            }
            assertEquals(before, after);
        }
    }

    @Test
    void aWindyRoomKeepsEveryUnitForManyTurns() {
        var random = new Random(173);
        var winds = new HashMap<AtmosphereGrid.CellKey<String>, Vec3>();
        var grid = new AtmosphereGrid<String>(tick -> tick + 1);
        int total = 0;
        for (int x = 0; x < 6; x++) for (int y = 0; y < 6; y++) for (int z = 0; z < 6; z++) {
            var key = new AtmosphereGrid.CellKey<>("world", x, y, z);
            winds.put(key, LiquidLift.over(new Vec3(random.nextDouble() - 0.5, random.nextDouble() - 0.5,
                random.nextDouble() - 0.5), y == 0 ? 64 : 0));
            if (random.nextInt(4) == 0) {
                grid.set(key, 400, 0, FULL);
                total += 400;
            }
        }
        observe(grid, winds::get);
        for (long tick = 0; tick < 300; tick++) {
            grid.spread(tick, key -> winds.containsKey(key) ? FULL : 0);
            int now = 0;
            for (var cell : grid.cells()) {
                assertTrue(cell.amount() > 0 && cell.amount() <= FULL);
                now += cell.amount();
            }
            assertEquals(total, now);
        }
    }

    private enum Face {
        EAST(1, 0, 0), WEST(-1, 0, 0), UP(0, 1, 0), DOWN(0, -1, 0), SOUTH(0, 0, 1), NORTH(0, 0, -1);
        final int x, y, z;
        Face(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
        AtmosphereGrid.CellKey<String> key() { return new AtmosphereGrid.CellKey<>("world", x, y, z); }
    }

    private static final AtmosphereGrid.CellKey<String> MIDDLE = new AtmosphereGrid.CellKey<>("world", 0, 0, 0);

    private record Neighborhood(AtmosphereGrid<String> grid, Map<AtmosphereGrid.CellKey<String>, Integer> room) {
        /** Only the middle spreads, so what each face gained is what it was sent. */
        void spreadOnly() { grid.spread(1, key -> room.getOrDefault(key, 0)); }

        int amount(AtmosphereGrid.CellKey<String> key) {
            var cell = grid.get(key);
            return cell == null ? 0 : cell.amount();
        }
    }

    private static Outcome spread(Vec3 current, Map<Face, Integer> held, Map<Face, Integer> room) {
        var near = grid(current, held, room);
        near.spreadOnly();
        return new Outcome(near.amount(MIDDLE), near.amount(Face.EAST.key()), near.amount(Face.WEST.key()),
            near.amount(Face.UP.key()), near.amount(Face.DOWN.key()), near.amount(Face.SOUTH.key()), near.amount(Face.NORTH.key()));
    }

    /** A full middle cell that spreads on tick 1; its neighbors wait until much later. */
    private static Neighborhood grid(Vec3 current, Map<Face, Integer> held, Map<Face, Integer> room) {
        var grid = new AtmosphereGrid<String>(tick -> tick + 1);
        var capacity = new HashMap<AtmosphereGrid.CellKey<String>, Integer>();
        capacity.put(MIDDLE, FULL);
        for (var face : Face.values()) {
            capacity.put(face.key(), room.getOrDefault(face, FULL));
            int amount = held.getOrDefault(face, 0);
            if (amount > 0) grid.set(face.key(), amount, 1_000, FULL);
        }
        grid.set(MIDDLE, FULL, 0, FULL);
        if (current != null) observe(grid, key -> key.equals(MIDDLE) ? current : Vec3.ZERO);
        return new Neighborhood(grid, capacity);
    }

    private static void observe(AtmosphereGrid<String> grid,
                                java.util.function.Function<AtmosphereGrid.CellKey<String>, Vec3> current) {
        grid.observeFlow(new AtmosphereGrid.Flow<>() {
            public Vec3 current(AtmosphereGrid.CellKey<String> source) { return current.apply(source); }
            public void moved(AtmosphereGrid.CellKey<String> from, AtmosphereGrid.CellKey<String> to, int amount) { }
        });
    }
}
