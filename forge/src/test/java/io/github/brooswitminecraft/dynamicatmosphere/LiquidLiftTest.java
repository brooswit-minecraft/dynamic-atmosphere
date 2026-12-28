package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.function.ToIntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiquidLiftTest {
    private static final AtmosphereGrid.CellKey<String> WATER = new AtmosphereGrid.CellKey<>("world", 0, 0, 0);
    private static final AtmosphereGrid.CellKey<String> ABOVE = new AtmosphereGrid.CellKey<>("world", 0, 1, 0);
    private static final AtmosphereGrid.CellKey<String> BESIDE = new AtmosphereGrid.CellKey<>("world", 1, 0, 0);

    @Test
    void noLiquidOrAnUnknownCountReturnsTheSameCurrent() {
        var current = new Vec3(0.3, -0.2, 0.1);
        assertSame(current, LiquidLift.over(current, 0));
        assertSame(current, LiquidLift.over(current, -1));
        assertSame(Vec3.ZERO, LiquidLift.over(Vec3.ZERO, 0));
    }

    @Test
    void liftGrowsWithTheLiquidCount() {
        assertEquals(1.0 / 64, LiquidLift.over(Vec3.ZERO, 1).y, 1.0e-12);
        assertEquals(0.5, LiquidLift.over(Vec3.ZERO, 32).y, 1.0e-12);
        assertEquals(1, LiquidLift.over(Vec3.ZERO, 64).y, 1.0e-12);
        assertEquals(1, LiquidLift.over(Vec3.ZERO, 1000).y, 1.0e-12);
        var crossing = LiquidLift.over(new Vec3(0.4, 0, -0.3), 16);
        assertEquals(0.4, crossing.x, 1.0e-12);
        assertEquals(-0.3, crossing.z, 1.0e-12);
        assertEquals(0, LiquidLift.over(new Vec3(0, -1, 0), 64).lengthSqr(), 1.0e-12, "equal and opposite cancel");
    }

    @Test
    void currentNeverGrowsPastFullStrength() {
        for (int liquid : new int[] {1, 32, 64}) {
            for (var current : new Vec3[] {new Vec3(0, 1, 0), new Vec3(1, 0, 0), new Vec3(0, -1, 0),
                new Vec3(0.6, 0.8, 0), new Vec3(0, 0.6, -0.8)}) {
                assertTrue(LiquidLift.over(current, liquid).lengthSqr() <= 1 + 1.0e-12, current + " " + liquid);
            }
        }
    }

    @Test
    void moreLiquidSendsMoreOfTheSameOutflowUpward() {
        int[] up = new int[4];
        int[] left = new int[4];
        int[] counts = {0, 1, 32, 64};
        for (int i = 0; i < counts.length; i++) {
            var grid = lifted(Map.of(WATER, counts[i]));
            grid.set(WATER, 512, 0, 512);
            grid.spread(1, open(Map.of(WATER, 512, ABOVE, 512, BESIDE, 512)));
            up[i] = amount(grid, ABOVE);
            left[i] = amount(grid, WATER);
            assertEquals(512, total(grid));
        }
        assertEquals(170, up[0], "no liquid splits evenly");
        assertTrue(up[0] <= up[1] && up[1] < up[2] && up[2] < up[3], java.util.Arrays.toString(up));
        assertTrue(up[3] > 300, "a full cell sends nearly all of it up, was " + up[3]);
        // Lift changes where gas goes, not how much leaves (rounding down can keep one unit back).
        for (int amount : left) assertEquals(left[0], amount, 1);
    }

    @Test
    void liftNeverEntersAFullSolidOrUnloadedCell() {
        for (int above : new int[] {0, -1}) {
            var grid = lifted(Map.of(WATER, 64));
            grid.set(WATER, 512, 0, 512);
            grid.spread(1, open(Map.of(WATER, 512, ABOVE, above, BESIDE, 512)));
            assertNull(grid.get(ABOVE));
            assertTrue(amount(grid, BESIDE) > 0, "the open side still takes gas");
            assertEquals(512, total(grid));
        }
        // Six full wet neighbors all want into one small cell: it fills to its room and no further.
        var liquid = new HashMap<AtmosphereGrid.CellKey<String>, Integer>();
        for (int[] at : new int[][] {{0, 0, 0}, {0, 2, 0}, {1, 1, 0}, {-1, 1, 0}, {0, 1, 1}, {0, 1, -1}})
            liquid.put(new AtmosphereGrid.CellKey<>("world", at[0], at[1], at[2]), 64);
        var room = new HashMap<AtmosphereGrid.CellKey<String>, Integer>(Map.of(ABOVE, 48));
        var grid = lifted(liquid);
        for (var key : liquid.keySet()) {
            room.put(key, 512);
            grid.set(key, 512, 0, 512);
        }
        grid.spread(1, open(room));
        assertTrue(amount(grid, ABOVE) > 40 && amount(grid, ABOVE) <= 48, "was " + amount(grid, ABOVE));
        assertEquals(6 * 512, total(grid));
    }

    @Test
    void waterWithoutGasMovesNothing() {
        var grid = lifted(Map.of(WATER, 64));
        assertEquals(0, grid.spread(1, open(Map.of(WATER, 512, ABOVE, 512))).moved());
        assertEquals(0, total(grid));
    }

    @Test
    void dryRoomRunsExactlyAsBeforeAndAWetFloorKeepsEveryUnit() {
        var plain = room();
        var dry = room();
        var wet = room();
        flow(plain, null);
        flow(dry, Map.of());
        var floor = new HashMap<AtmosphereGrid.CellKey<String>, Integer>();
        for (int x = 0; x < 8; x++)
            for (int z = 0; z < 8; z++) floor.put(new AtmosphereGrid.CellKey<>("world", x, 0, z), 64);
        flow(wet, floor);
        ToIntFunction<AtmosphereGrid.CellKey<String>> walls = key ->
            key.x() >= 0 && key.x() < 8 && key.y() >= 0 && key.y() < 8 && key.z() >= 0 && key.z() < 8 ? 512 : 0;
        long raised = 0;
        for (long tick = 0; tick < 200; tick++) {
            for (var grid : java.util.List.of(plain, dry, wet)) grid.spread(tick, walls);
            assertEquals(cells(plain), cells(dry));
            assertEquals(6000, total(wet));
            // Later both rooms are close to level, where whole-unit rounding decides the rest.
            if (tick < 20) raised += height(wet) - height(plain);
        }
        assertTrue(raised > 0, "gas over a wet floor should rise sooner, was " + raised);
    }

    private static AtmosphereGrid<String> room() {
        var grid = new AtmosphereGrid<String>(tick -> tick + 1);
        for (int i = 0; i < 20; i++)
            grid.set(new AtmosphereGrid.CellKey<>("world", i % 8, 0, i / 8 * 3), 300, 0, 512);
        return grid;
    }

    private static AtmosphereGrid<String> lifted(Map<AtmosphereGrid.CellKey<String>, Integer> liquid) {
        var grid = new AtmosphereGrid<String>(tick -> tick + 1);
        flow(grid, liquid);
        return grid;
    }

    /** A constant sideways current, with lift over {@code liquid}; {@code null} leaves lift out entirely. */
    private static void flow(AtmosphereGrid<String> grid, Map<AtmosphereGrid.CellKey<String>, Integer> liquid) {
        var wind = liquid == null || liquid.isEmpty() || liquid.size() > 1 ? new Vec3(0.2, 0, -0.1) : Vec3.ZERO;
        grid.observeFlow(new AtmosphereGrid.Flow<>() {
            public Vec3 current(AtmosphereGrid.CellKey<String> source) {
                return liquid == null ? wind : LiquidLift.over(wind, liquid.getOrDefault(source, 0));
            }

            public void moved(AtmosphereGrid.CellKey<String> from, AtmosphereGrid.CellKey<String> to, int amount) { }
        });
    }

    private static ToIntFunction<AtmosphereGrid.CellKey<String>> open(Map<AtmosphereGrid.CellKey<String>, Integer> room) {
        return key -> room.getOrDefault(key, 0);
    }

    private static int amount(AtmosphereGrid<String> grid, AtmosphereGrid.CellKey<String> key) {
        var cell = grid.get(key);
        return cell == null ? 0 : cell.amount();
    }

    private static Map<AtmosphereGrid.CellKey<String>, Integer> cells(AtmosphereGrid<String> grid) {
        var cells = new HashMap<AtmosphereGrid.CellKey<String>, Integer>();
        for (var cell : grid.cells()) cells.put(cell.key(), cell.amount());
        return cells;
    }

    private static int total(AtmosphereGrid<String> grid) {
        return cells(grid).values().stream().mapToInt(Integer::intValue).sum();
    }

    private static long height(AtmosphereGrid<String> grid) {
        return cells(grid).entrySet().stream().mapToLong(e -> (long) e.getKey().y() * e.getValue()).sum();
    }
}
