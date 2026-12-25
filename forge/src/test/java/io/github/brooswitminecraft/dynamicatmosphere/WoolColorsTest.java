package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The color steps of wool and sheep, and the record that leads wool back to its original color. */
class WoolColorsTest {
    private static final String ATMOSPHERE = "/data/dynamicatmosphere/atmosphere/";

    @BeforeAll static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static JsonObject json(String path) throws Exception {
        try (var in = WoolColorsTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static ColorGraph colors() throws Exception { return ColorGraph.parse(json(ATMOSPHERE + "color_graph/dyes.json")); }

    @Test void everyPairOfColorsGoesOneLinkAtATimeThereAndBack() throws Exception {
        var graph = colors();
        for (var from : DyeColor.values()) for (var to : DyeColor.values()) {
            var now = from;
            int steps = 0;
            for (DyeColor next; (next = WoolColors.next(graph, now, to.getName())) != null; now = next) {
                assertEquals(next.getName(), graph.step(now.getName(), to.getName()));
                assertTrue(++steps <= 4, from + " to " + to);
            }
            assertEquals(to, now, from + " to " + to);
            assertEquals(from == to, steps == 0);
        }
        assertNull(WoolColors.next(graph, DyeColor.RED, "original"));
    }

    @Test void onlyTheSixteenWoolBlocksHaveAColor() {
        var found = new HashSet<DyeColor>();
        for (var block : BuiltInRegistries.BLOCK) {
            var color = WoolColors.color(block.defaultBlockState());
            if (color == null) continue;
            assertEquals("minecraft:" + color.getName() + "_wool", BuiltInRegistries.BLOCK.getKey(block).toString());
            assertTrue(found.add(color));
        }
        assertEquals(DyeColor.values().length, found.size());
        assertNull(WoolColors.color(Blocks.RED_CARPET.defaultBlockState()));
    }

    @Test void aRecordKeepsTheOriginalOnlyWhileTheBlockHasTheColorWeLeft() {
        var records = new WoolRecords();
        var pos = new BlockPos(-3, -64, 35);
        assertNull(records.original(pos, DyeColor.PINK));
        records.put(pos, DyeColor.WHITE, DyeColor.PINK);
        assertEquals(DyeColor.WHITE, records.original(pos, DyeColor.PINK));
        assertNull(records.original(pos, DyeColor.BLUE), "someone changed it since");
        assertNull(records.original(pos, null), "the wool is gone");
        assertNull(records.original(pos.above(), DyeColor.PINK));
        assertTrue(records.remove(pos));
        assertFalse(records.remove(pos));
        assertTrue(records.isEmpty());
    }

    @Test void recordsSurviveSavingForEveryPlaceAndColorPair() {
        var records = new WoolRecords();
        int n = 0;
        var places = new BlockPos[256];
        for (var original : DyeColor.values()) for (var left : DyeColor.values()) {
            var pos = new BlockPos(-32 + n % 16, n % 3 == 0 ? -2048 + n : n % 3 == 1 ? n - 128 : 2047 - n, 48 + n / 16);
            places[n++] = pos;
            records.put(pos, original, left);
        }
        assertEquals(256, records.size());
        var loaded = WoolRecords.load(records.save());
        assertEquals(256, loaded.size());
        n = 0;
        for (var original : DyeColor.values()) for (var left : DyeColor.values())
            assertEquals(original, loaded.original(places[n++], left));
        assertEquals(Arrays.stream(places).collect(Collectors.toSet()), new HashSet<>(List.of(loaded.some(77, 1000, -2, 3))));
    }

    @Test void aVisitGoesRoundAndStaysBounded() {
        var records = new WoolRecords();
        for (int i = 0; i < 200; i++) records.put(new BlockPos(i % 16, i / 16, 0), DyeColor.WHITE, DyeColor.PINK);
        for (int start : new int[] {0, 150, 199}) {
            var some = records.some(start, WoolColors.PER_VISIT, 0, 0);
            assertEquals(WoolColors.PER_VISIT, some.length);
            assertEquals(WoolColors.PER_VISIT, new HashSet<>(List.of(some)).size());
        }
    }

    @Test void aFullChunkTakesNoMoreAndLoadingKeepsTheLimit() {
        var records = new WoolRecords();
        for (int i = 0; i < WoolRecords.LIMIT; i++) {
            assertFalse(records.full());
            records.put(new BlockPos(i % 16, i / 256, i / 16 % 16), DyeColor.WHITE, DyeColor.PINK);
        }
        assertTrue(records.full());
        assertEquals(WoolRecords.LIMIT, WoolRecords.load(records.save()).size());
        assertEquals(WoolRecords.LIMIT, WoolRecords.load(new int[WoolRecords.LIMIT * 2]).size()
            + WoolRecords.LIMIT - 1, "a damaged save with one repeated key loads one entry");
    }

    @Test void theShippedRulesCoverEveryEssenceAndAllCostSomething() throws Exception {
        var graph = colors();
        for (var color : graph.colors()) {
            var rule = json(ATMOSPHERE + "atmosphere_to_wool/" + color + "_essence.json");
            assertEquals(graph.essence(color), rule.get("material").getAsString());
            assertEquals(color, rule.get("toward").getAsString());
        }
        var others = Map.of("smoke_darkens", "black", "slime_greens", "green", "glow_gas_yellows", "yellow", "vapor_restores", "original");
        for (var entry : others.entrySet())
            assertEquals(entry.getValue(), json(ATMOSPHERE + "atmosphere_to_wool/" + entry.getKey() + ".json").get("toward").getAsString());
        var folder = java.nio.file.Path.of(WoolColorsTest.class.getResource(ATMOSPHERE + "atmosphere_to_wool").toURI());
        try (var files = java.nio.file.Files.list(folder)) {
            var names = files.map(file -> file.getFileName().toString()).toList();
            assertEquals(20, names.size());
            for (var name : names) assertTrue(json(ATMOSPHERE + "atmosphere_to_wool/" + name).get("cost_on_success").getAsInt() > 0, name);
        }
    }
}
