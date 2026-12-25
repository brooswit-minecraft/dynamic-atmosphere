package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static io.github.brooswitminecraft.dynamicatmosphere.NetherLavaRain.Column.AIR;
import static io.github.brooswitminecraft.dynamicatmosphere.NetherLavaRain.Column.BLOCKED;
import static io.github.brooswitminecraft.dynamicatmosphere.NetherLavaRain.Column.FLOOR;
import static io.github.brooswitminecraft.dynamicatmosphere.NetherLavaRain.NO_LANDING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetherLavaRainTest {
    /** A column with a sturdy floor block at {@code floorY} and air above it. */
    private static NetherLavaRain.ColumnProbe floorAt(int floorY) {
        return y -> y == floorY ? FLOOR : y > floorY ? AIR : BLOCKED;
    }

    @Test
    void ultraWarmDimensionsRainWhateverTheBiome() {
        assertEquals(61, NetherLavaRain.rainLanding(true, 70, 0, 32, floorAt(60), y -> false));
    }

    @Test
    void overworldRainNeedsANetherBiomeFromStartToLanding() {
        assertEquals(61, NetherLavaRain.rainLanding(false, 70, 0, 32, floorAt(60), y -> true));
        assertEquals(NO_LANDING, NetherLavaRain.rainLanding(false, 70, 0, 32, floorAt(60), y -> false));
        // A preserved non-Nether pocket (say, Deep Dark) below the overlay: the fall would end in it.
        assertEquals(NO_LANDING, NetherLavaRain.rainLanding(false, 70, 0, 32, floorAt(60), y -> y >= 64));
        // A non-Nether band crossed partway down also stops it.
        assertEquals(NO_LANDING, NetherLavaRain.rainLanding(false, 70, 0, 32, floorAt(60), y -> y != 65));
        // Only the start itself outside: nothing rains.
        assertEquals(NO_LANDING, NetherLavaRain.rainLanding(false, 70, 0, 32, floorAt(60), y -> y != 70));
    }

    /**
     * A 4-wide fog cell straddling the Nether Depths border at x = 2: columns 0 and 1 are Overworld,
     * 2 and 3 are overlay Nether. Every column has the same open drop, so only biome decides. The
     * Overworld side never rains and so never gets a lava deposit; the Nether side does.
     */
    @Test
    void mixedBorderCellNeverRainsOrDepositsOnTheOverworldSide() {
        int borderX = 2;
        var budget = new NetherLavaRain.Budget<String>();
        long tick = 10 * NetherLavaRain.TICKS_PER_MINUTE;
        budget.tryTake("overworld", 0, 1200);
        int[] deposits = new int[4];
        for (int round = 0; round < 50; round++) {
            for (int x = 0; x < 4; x++) {
                boolean netherColumn = x >= borderX;
                int landing = NetherLavaRain.rainLanding(false, 70, -64, 32, floorAt(60), y -> netherColumn);
                if (landing != NO_LANDING && budget.tryTake("overworld", tick += 1, 1200)) deposits[x]++;
            }
        }
        assertEquals(0, deposits[0]);
        assertEquals(0, deposits[1]);
        assertTrue(deposits[2] > 0 && deposits[3] > 0, "the Nether side of the same cell still rains");
    }

    @Test
    void cellIsReadyOnlyAboveMinimumFullnessAndWithFogToSpend() {
        assertFalse(NetherLavaRain.ready(100, 512, .35, 4));
        assertTrue(NetherLavaRain.ready(180, 512, .35, 4));
        assertFalse(NetherLavaRain.ready(3, 8, .1, 4));
        assertFalse(NetherLavaRain.ready(500, 0, .35, 4));
    }

    @Test
    void landsOnTheAirBlockAboveTheFirstSturdyFloor() {
        assertEquals(61, NetherLavaRain.landing(70, 0, 32, floorAt(60)));
    }

    @Test
    void wallsFluidsAndLedgesStopTheShower() {
        NetherLavaRain.ColumnProbe ledge = y -> y == 65 ? BLOCKED : y > 65 ? AIR : FLOOR;
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 32, ledge));
        NetherLavaRain.ColumnProbe solidStart = y -> y >= 70 ? FLOOR : AIR;
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 32, solidStart));
    }

    @Test
    void floorMustBeAtLeastTheMinimumDropBelow() {
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 32, floorAt(69)));
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 32, floorAt(68)));
        assertEquals(68, NetherLavaRain.landing(70, 0, 32, floorAt(67)));
    }

    @Test
    void longDropsAndTheWorldBottomFindNoFloor() {
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 8, floorAt(60)));
        assertEquals(NO_LANDING, NetherLavaRain.landing(10, 5, 32, y -> AIR));
        assertEquals(NO_LANDING, NetherLavaRain.landing(70, 0, 0, floorAt(60)));
    }

    @Test
    void depositBudgetRefillsPerMinuteWithoutAStartBurst() {
        var budget = new NetherLavaRain.Budget<String>();
        assertFalse(budget.tryTake("nether", 0, 12), "no burst on the first call");
        assertTrue(budget.tryTake("nether", 100, 12), "one token per 100 ticks at 12 per minute");
        assertFalse(budget.tryTake("nether", 150, 12));
        int taken = 0;
        for (long tick = 200; tick < 200 + 10 * NetherLavaRain.TICKS_PER_MINUTE; tick += 10)
            if (budget.tryTake("nether", tick, 12)) taken++;
        assertTrue(taken <= 10 * 12 + 1, "never more than the per-minute rate over ten minutes: " + taken);
        assertTrue(taken >= 10 * 12 - 1, "but the rate is reachable: " + taken);
        assertFalse(budget.tryTake("overworld", 5_000_000, 0), "zero disables deposits");
    }

    @Test
    void aDepositThatCouldNotFormGivesItsTurnBack() {
        var budget = new NetherLavaRain.Budget<String>();
        budget.giveBack("nether");
        assertFalse(budget.tryTake("nether", 0, 12), "nothing to give back yet");
        assertTrue(budget.tryTake("nether", 100, 12));
        assertFalse(budget.tryTake("nether", 100, 12));
        budget.giveBack("nether");
        assertTrue(budget.tryTake("nether", 100, 12));
        assertFalse(budget.tryTake("nether", 100, 12));
    }

    @Test
    void idleBudgetCapsAtOneMinuteOfTokens() {
        var budget = new NetherLavaRain.Budget<String>();
        budget.tryTake("nether", 0, 12);
        int burst = 0;
        while (budget.tryTake("nether", 1_000_000, 12)) burst++;
        assertEquals(12, burst);
    }

    private static ResourceLocation id(String id) {
        return ResourceLocation.parse(id);
    }

    /** A section whose block palette holds exactly these ids. */
    private static java.util.function.Predicate<java.util.function.Predicate<ResourceLocation>> palette(String... ids) {
        Set<ResourceLocation> blocks = java.util.Arrays.stream(ids).map(NetherLavaRainTest::id)
            .collect(java.util.stream.Collectors.toSet());
        return test -> blocks.stream().anyMatch(test);
    }

    @Test
    void netherrackSourceIsFullOrLayeredNetherrackOnly() {
        assertTrue(NetherLavaRain.isNetherrackSource(id("minecraft:netherrack")));
        assertTrue(NetherLavaRain.isNetherrackSource(id("dynamicterrain:layered_netherrack")));
        for (String other : new String[] {"minecraft:basalt", "minecraft:polished_basalt", "minecraft:smooth_basalt",
                "dynamicterrain:layered_basalt", "dynamicterrain:layered_smooth_basalt", "minecraft:blackstone",
                "dynamicterrain:layered_blackstone", "dynamicterrain:layered_soul_soil", "minecraft:netherrack_slab",
                "othermod:layered_netherrack"})
            assertFalse(NetherLavaRain.isNetherrackSource(id(other)), other);
    }

    @Test
    void sectionPrefilterAcceptsLayeredOnlyAndFullOnlyNetherSections() {
        assertTrue(NetherLavaRain.sectionMayEmit(false, palette("minecraft:air", "dynamicterrain:layered_netherrack"), () -> true),
            "a Nether section holding only layered netherrack is still sampled");
        assertTrue(NetherLavaRain.sectionMayEmit(false, palette("minecraft:air", "minecraft:netherrack"), () -> true));
        assertTrue(NetherLavaRain.sectionMayEmit(true, palette("dynamicterrain:layered_netherrack"), () -> false),
            "ultraWarm dimensions need no Nether biome");
        assertFalse(NetherLavaRain.sectionMayEmit(false, palette("dynamicterrain:layered_netherrack"), () -> false),
            "layered netherrack outside Nether biomes stays quiet");
        assertFalse(NetherLavaRain.sectionMayEmit(true,
            palette("minecraft:air", "minecraft:basalt", "dynamicterrain:layered_basalt"), () -> true),
            "basalt, full or layered, is never a source");
    }

    @Test
    void depositIsFiniteAndNeedsAirAnEnclosedFloorAndNoLavaNearby() {
        assertTrue(NetherLavaRain.DROP_AMOUNT > 0 && NetherLavaRain.DROP_AMOUNT < 8, "flowing, never a source");
        assertTrue(NetherLavaRain.SPACING_RADIUS > NetherLavaRain.DROP_RADIUS);
        assertTrue(NetherLavaRain.mayDeposit(true, true, 0));
        assertFalse(NetherLavaRain.mayDeposit(false, true, 0), "never writes over anything but air");
        assertFalse(NetherLavaRain.mayDeposit(true, false, 0), "an open edge, hole or wet floor means no deposit");
        assertFalse(NetherLavaRain.mayDeposit(true, true, 1), "any lava nearby means no deposit");
    }

    @Test
    void unrelatedLavaArrivingAfterADropIsGoneIsLeftAloneAndBlocksAnotherDeposit() {
        // Review case: the first deposit is consumed by water or moved by another mod, then
        // unrelated flowing lava arrives in its area. Nothing removes lava, so the only decision
        // left is whether to deposit again, and lava of any origin nearby says no.
        assertTrue(NetherLavaRain.mayDeposit(true, true, 0), "first deposit on a clear enclosed floor");
        assertFalse(NetherLavaRain.mayDeposit(true, true, 1), "the puddle it left blocks a second one");
        assertTrue(NetherLavaRain.mayDeposit(true, true, 0), "once it is gone the floor may take one again");
        assertFalse(NetherLavaRain.mayDeposit(true, true, 2), "unrelated lava that arrived is not added to");
        assertFalse(NetherLavaRain.mayDeposit(true, true, 3 * 3 * 11), "nor is a lava lake");
    }
}
