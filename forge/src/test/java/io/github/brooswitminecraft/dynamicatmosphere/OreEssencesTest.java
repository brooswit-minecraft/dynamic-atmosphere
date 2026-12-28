package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.item.DyeColor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Ore blocks as a slow trace source, and which Nether powders may turn into an essence. */
class OreEssencesTest {
    private static final String ATMOSPHERE = "/data/dynamicatmosphere/atmosphere/";

    @BeforeAll static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static JsonObject json(String path) throws Exception {
        try (var in = OreEssencesTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static ColorGraph colors() throws Exception { return ColorGraph.parse(json(ATMOSPHERE + "color_graph/dyes.json")); }

    @Test void everyColorHasOneOreRuleSlowerThanItsFlowers() throws Exception {
        for (var dye : DyeColor.values()) {
            var ores = RecurringBlockSource.parse(json(ATMOSPHERE + "block_to_atmosphere/" + dye.getName() + "_ores.json"));
            var flowers = RecurringBlockSource.parse(json(ATMOSPHERE + "block_to_atmosphere/" + dye.getName() + "_flowers.json"));
            assertEquals(flowers.material(), ores.material());
            assertEquals(List.of(OreEssences.tag(dye)), ores.tags());
            assertTrue(ores.blocks().isEmpty());
            double ore = ores.chance() * ores.amount() / ores.interval();
            double flower = flowers.chance() * flowers.amount() / flowers.interval();
            assertEquals(0.5, ore / flower, 1e-9, "an ore gives off half as much as a flower");
            assertTrue(ores.maxFullness() < flowers.maxFullness());
        }
    }

    @Test void everyVanillaOreTagHasOneColorAndOnlyModdedOnesAreOptional() throws Exception {
        var found = new HashMap<String, String>();
        var required = new HashSet<String>();
        for (var dye : DyeColor.values())
            for (var value : json("/data/dynamicatmosphere/tags/block/essence_ores/" + dye.getName() + ".json").getAsJsonArray("values")) {
                boolean optional = value.isJsonObject();
                String id = optional ? value.getAsJsonObject().get("id").getAsString() : value.getAsString();
                if (optional) assertFalse(value.getAsJsonObject().get("required").getAsBoolean());
                else required.add(id);
                assertTrue(id.startsWith("#c:ores/"), id);
                assertNull(found.put(id, dye.getName()), id + " has one color");
            }
        assertEquals(Set.of("#c:ores/coal", "#c:ores/iron", "#c:ores/copper", "#c:ores/gold", "#c:ores/redstone", "#c:ores/lapis",
            "#c:ores/diamond", "#c:ores/emerald", "#c:ores/quartz", "#c:ores/netherite_scrap"), required);
        for (var ore : required) assertNotNull(OreEssencesTest.class.getResource("/data/c/tags/block/" + ore.substring(3) + ".json"), ore);
    }

    @Test void anOreInTwoColorTagsGlintsInBothAndOthersInOneOrNone() {
        var random = net.minecraft.util.RandomSource.create(4242);
        var counts = new java.util.EnumMap<DyeColor, Integer>(DyeColor.class);
        for (int i = 0; i < 10_000; i++)
            counts.merge(OreEssences.color(tag -> tag == OreEssences.tag(DyeColor.BLUE) || tag == OreEssences.tag(DyeColor.WHITE), random), 1, Integer::sum);
        assertEquals(Set.of(DyeColor.BLUE, DyeColor.WHITE), counts.keySet());
        assertEquals(0.5, counts.get(DyeColor.BLUE) / 10_000.0, 0.02);
        for (var dye : DyeColor.values()) assertEquals(dye, OreEssences.color(tag -> tag == OreEssences.tag(dye), random));
        assertNull(OreEssences.color(tag -> false, random));
    }

    @Test void aGlintStaysVisibleForTheDarkestDye() {
        for (var dye : DyeColor.values()) for (int shift : new int[] {0, 8, 16}) {
            float channel = OreEssences.channel(dye, shift);
            assertTrue(channel >= 0.3f && channel <= 1, dye + " " + channel);
        }
    }

    @Test void onlyFourPowdersTurnIntoTheEssenceOfTheirColor() throws Exception {
        for (var entry : Map.of("crimson_spores", "red", "warped_spores", "cyan", "twisting_spores", "green", "brimstone", "yellow").entrySet()) {
            var rule = json(ATMOSPHERE + "atmosphere_to_essence/" + entry.getKey() + ".json");
            String powder = "dynamicatmosphere:" + entry.getKey(), essence = "dynamicatmosphere:" + entry.getValue() + "_essence";
            assertEquals(powder, rule.get("material").getAsString());
            assertEquals(essence, rule.get("essence").getAsString());
            assertDoesNotThrow(() -> PowderToEssence.check(powder, essence, rule.get("cost_on_success").getAsInt(), colors()));
        }
        var folder = java.nio.file.Path.of(OreEssencesTest.class.getResource(ATMOSPHERE + "atmosphere_to_essence").toURI());
        try (var files = java.nio.file.Files.list(folder)) { assertEquals(4, files.count()); }
    }

    @Test void keptGasesEssencesAndFreeConversionsAreRefused() throws Exception {
        var graph = colors();
        String yellow = "dynamicatmosphere:yellow_essence";
        for (var kept : List.of("vapor", "smoke", "glow_gas", "slime", "nether_fog", "nether_gas", "dust", "void_gas",
            "exhaust", "zombie_fog", "obsidian_powder", "red_essence"))
            assertThrows(IllegalArgumentException.class, () -> PowderToEssence.check("dynamicatmosphere:" + kept, yellow, 8, graph), kept);
        assertThrows(IllegalArgumentException.class, () -> PowderToEssence.check("dynamicatmosphere:brimstone", "dynamicatmosphere:pollen", 8, graph));
        assertThrows(IllegalArgumentException.class, () -> PowderToEssence.check("dynamicatmosphere:brimstone", yellow, 0, graph));
        // A pack's own color graph can't open the way to a kept gas either.
        for (var kept : List.of("vapor", "glow_gas", "slime")) {
            var override = json(ATMOSPHERE + "color_graph/dyes.json");
            override.getAsJsonObject("essences").addProperty("yellow", "dynamicatmosphere:" + kept);
            assertThrows(IllegalArgumentException.class, () -> ColorGraph.parse(override), kept);
        }
    }
}
