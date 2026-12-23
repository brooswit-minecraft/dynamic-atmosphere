package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.List;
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
    void vanillaDriedDropNeedsNoCleanUp() {
        assertEquals(NetherLavaRain.Reclaim.DONE, NetherLavaRain.reclaim(3, 0, false, false));
    }

    @Test
    void flowingFluidsDropSpreadInItsBoxIsCleared() {
        // Flowing Fluids keeps the drop's amount and spreads it: 3 in one block, or 1+1+1 across three.
        assertEquals(NetherLavaRain.Reclaim.RECLAIM, NetherLavaRain.reclaim(3, 3, false, false));
        assertEquals(NetherLavaRain.Reclaim.RECLAIM, NetherLavaRain.reclaim(3, 1, false, false));
    }

    @Test
    void lavaThatCannotAllBeTheDropsOwnIsNeverCleared() {
        assertEquals(NetherLavaRain.Reclaim.ABANDON, NetherLavaRain.reclaim(3, 4, false, false), "more than was placed");
        assertEquals(NetherLavaRain.Reclaim.ABANDON, NetherLavaRain.reclaim(3, 3, true, false), "a source in the box");
        assertEquals(NetherLavaRain.Reclaim.ABANDON, NetherLavaRain.reclaim(3, 2, false, true), "lava just outside the box");
    }

    @Test
    void ledgerHandsBackOnlyDropsPastTheirLifetimeOldestFirst() {
        var ledger = new NetherLavaRain.DropLedger<String, String>();
        assertTrue(ledger.track("nether", "a", 0));
        assertTrue(ledger.track("nether", "b", 50));
        assertTrue(ledger.track("overworld", "c", 0));
        assertEquals(List.of(), ledger.due("nether", 99, 100));
        assertEquals(List.of("a"), ledger.due("nether", 100, 100).stream().map(d -> d.pos()).toList());
        assertEquals(1, ledger.size("nether"));
        assertEquals(List.of("b"), ledger.due("nether", 150, 100).stream().map(d -> d.pos()).toList());
        assertEquals(0, ledger.size("nether"));
        assertEquals(1, ledger.size("overworld"), "dimensions are tracked separately");
    }

    @Test
    void ledgerKeepsAWaitingDropWithItsAgeAndHandsEverythingBackOnStop() {
        var ledger = new NetherLavaRain.DropLedger<String, String>();
        ledger.track("nether", "a", 0);
        ledger.track("nether", "b", 10);
        var due = ledger.due("nether", 200, 100);
        assertEquals(2, due.size());
        ledger.keep("nether", due.get(1));
        ledger.keep("nether", due.get(0));
        assertEquals(List.of("a", "b"), ledger.due("nether", 200, 100).stream().map(d -> d.pos()).toList());
        ledger.track("nether", "c", 199);
        assertEquals(List.of("c"), ledger.due("nether", 200, -1).stream().map(d -> d.pos()).toList(), "stop: every drop");
    }

    @Test
    void fullLedgerPlacesNoMoreDrops() {
        var ledger = new NetherLavaRain.DropLedger<String, Integer>();
        for (int i = 0; i < NetherLavaRain.MAX_TRACKED_DROPS; i++) assertTrue(ledger.track("nether", i, i));
        assertFalse(ledger.hasRoom("nether"));
        assertFalse(ledger.track("nether", 99, 99));
        assertTrue(ledger.hasRoom("overworld"));
    }
}
