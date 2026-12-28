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
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Which flowers spread, what an attempt costs, and the two even chances. */
class FlowerSpreadingTest {
    private static final String PACK = "/data/dynamicatmosphere/atmosphere/";

    @BeforeAll static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static JsonObject json(String path) throws Exception {
        try (var in = FlowerSpreadingTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static Set<String> tag(String name) throws Exception {
        var values = new HashSet<String>();
        for (var value : json("/data/dynamicatmosphere/tags/block/" + name + ".json").getAsJsonArray("values"))
            assertTrue(values.add(value.getAsString()), "listed twice: " + value);
        return values;
    }

    private static ColorGraph graph() throws Exception { return ColorGraph.parse(json(PACK + "color_graph/dyes.json")); }

    @Test void onlyMeadowAndFlowerForestSpeciesTakePart() throws Exception {
        var species = tag("essence_wildflowers");
        assertEquals(Set.of("minecraft:dandelion", "minecraft:poppy", "minecraft:allium", "minecraft:azure_bluet",
            "minecraft:red_tulip", "minecraft:orange_tulip", "minecraft:white_tulip", "minecraft:pink_tulip",
            "minecraft:oxeye_daisy", "minecraft:cornflower", "minecraft:lily_of_the_valley", "minecraft:lilac",
            "minecraft:rose_bush", "minecraft:peony", "dynamicatmosphere:green_hellebore", "dynamicatmosphere:bells_of_ireland",
            "dynamicatmosphere:turquoise_puya", "dynamicatmosphere:chocolate_cosmos", "dynamicatmosphere:wild_violet"), species);
        var colored = new HashSet<String>();
        for (var color : graph().colors()) colored.addAll(tag("essence_flowers/" + color));
        assertTrue(colored.containsAll(species));
        for (var other : List.of("blue_orchid", "sunflower", "torchflower", "pitcher_plant", "pink_petals", "wither_rose"))
            assertTrue(colored.contains("minecraft:" + other) && !species.contains("minecraft:" + other), other);
    }

    @Test void thirteenColorsHaveAWildflowerToGrow() throws Exception {
        var species = tag("essence_wildflowers");
        var without = new HashSet<String>();
        for (var color : graph().colors()) {
            var permitted = tag("essence_flowers/" + color);
            permitted.retainAll(species);
            if (permitted.isEmpty()) without.add(color);
        }
        assertEquals(Set.of("light_blue", "gray", "black"), without);
    }

    @Test void everyColorHasOneSpreadAndOneGrassRuleWithTheSameLimits() throws Exception {
        for (var color : graph().colors()) {
            for (var kind : List.of("spread", "grass")) {
                var json = json(PACK + "essence_to_flower/" + color + "_" + kind + ".json");
                assertEquals("dynamicatmosphere:" + color + "_essence", json.get("material").getAsString());
                assertEquals(2, json.get("cost_on_success").getAsInt());
                var rule = FlowerEcology.parse(json);
                assertEquals("dynamicatmosphere:essence_wildflowers", rule.species().location().toString());
                assertEquals(kind.equals("spread") ? FlowerEcology.Action.SPREAD : FlowerEcology.Action.FLOWER_FROM_GRASS, rule.action());
                assertEquals(kind.equals("spread") ? 0.5 : 1, rule.growChance());
                assertEquals(kind.equals("spread") ? null : Blocks.SHORT_GRASS, rule.grass());
                assertEquals(4, rule.maxNearby());
                assertEquals(8, rule.minLight());
            }
            var rule = json(PACK + "block_to_atmosphere/" + color + "_flowers.json");
            rule.remove("once_per_plant");
            assertTrue(RecurringBlockSource.parse(rule).oncePerPlant(), "a rule that changes its source takes the whole plant");
            var source = RecurringBlockSource.parse(rule).change();
            assertEquals(Blocks.SHORT_GRASS, source.becomes(), "the plant, not a grass block");
            assertEquals(0.5, source.chance());
            assertEquals("dynamicatmosphere:essence_wildflowers", source.only().location().toString());
        }
    }

    @Test void aSpreadAttemptIsAnEvenChanceForEverySeed() throws Exception {
        var spread = FlowerEcology.parse(json(PACK + "essence_to_flower/blue_spread.json"));
        var counts = new HashMap<Boolean, Integer>();
        for (long seed = 0; seed < 20; seed++) {
            var random = RandomSource.create(seed);
            int grown = 0;
            for (int i = 0; i < 20_000; i++) {
                boolean grows = spread.grows(random);
                counts.merge(grows, 1, Integer::sum);
                if (grows) grown++;
            }
            assertEquals(0.5, grown / 20_000.0, 0.018, "seed " + seed); // five standard deviations
        }
        assertEquals(0.5, counts.get(true) / 400_000.0, 0.004);
        var grass = FlowerEcology.parse(json(PACK + "essence_to_flower/blue_grass.json"));
        for (int i = 0; i < 1000; i++) assertTrue(grass.grows(RandomSource.create(i)));
    }

    @Test void upperHalvesAreNeverAPlantOfTheirOwn() {
        var peony = Blocks.PEONY.defaultBlockState();
        assertTrue(FlowerEcology.upperHalf(peony.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER)));
        assertFalse(FlowerEcology.upperHalf(peony.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER)));
        assertFalse(FlowerEcology.upperHalf(Blocks.POPPY.defaultBlockState()));
    }

    private static void refused(JsonObject json, java.util.function.Consumer<JsonObject> change, java.util.function.Consumer<JsonObject> parse) {
        parse.accept(json);
        change.accept(json);
        assertThrows(RuntimeException.class, () -> parse.accept(json), json.toString());
    }

    @Test void brokenRulesAreRefused() throws Exception {
        String spread = PACK + "essence_to_flower/red_spread.json", grass = PACK + "essence_to_flower/red_grass.json";
        String source = PACK + "block_to_atmosphere/red_flowers.json";
        refused(json(spread), j -> j.addProperty("cost_on_success", 0), FlowerEcology::parse);
        refused(json(spread), j -> j.addProperty("species", "minecraft:poppy"), FlowerEcology::parse);
        refused(json(spread), j -> j.addProperty("action", "eat"), FlowerEcology::parse);
        refused(json(spread), j -> j.addProperty("grow_chance", 1.5), FlowerEcology::parse);
        for (var other : List.of("tall_grass", "stone", "grass_block", "poppy", "rose_bush", "air", "wheat")) {
            refused(json(grass), j -> j.addProperty("replace", "minecraft:" + other), FlowerEcology::parse);
            refused(json(source), j -> j.getAsJsonObject("source_becomes").addProperty("block", "minecraft:" + other), RecurringBlockSource::parse);
        }
        refused(json(grass), j -> j.remove("replace"), FlowerEcology::parse);
        refused(json(source), j -> j.addProperty("material", "dynamicatmosphere:vapor"), RecurringBlockSource::parse);
        refused(json(source), j -> j.getAsJsonObject("source_becomes").addProperty("block", "minecraft:nothing"), RecurringBlockSource::parse);
        refused(json(source), j -> j.getAsJsonObject("source_becomes").remove("only"), RecurringBlockSource::parse);
    }

    /** A spot counts the flowers around it, so all of that has to be loaded, not only the two blocks a change needs. */
    @Test void aSpotWaitsUntilEverythingItCountsIsLoaded() throws Exception {
        LoadedWriteNeighborhood.FullChunkReady onlyOne = (x, z) -> x == 0 && z == 0;
        for (int radius : new int[] {1, 2, 4, 8}) {
            var json = json(PACK + "essence_to_flower/red_spread.json");
            json.addProperty("nearby_radius", radius);
            int reads = FlowerEcology.parse(json).loadedRadius();
            assertEquals(Math.max(radius, 2), reads);
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                boolean inside = x >= reads && x <= 15 - reads && z >= reads && z <= 15 - reads;
                assertEquals(inside, LoadedWriteNeighborhood.allReady(x, z, reads, onlyOne), radius + " at " + x + ", " + z);
            }
        }
        // Reading the cell itself needs its own chunk and no other one, and not before that chunk is finished.
        for (int x = 0; x < 16; x += 4) for (int z = 0; z < 16; z += 4) {
            assertTrue(LoadedWriteNeighborhood.allReady(x, z, 0, onlyOne));
            assertFalse(LoadedWriteNeighborhood.allReady(x, z, 0, (cx, cz) -> cx != 0 || cz != 0));
        }
        // Radius 4 at x = 12 and radius 8 at x = 8: enough for the change itself, not for the count.
        assertTrue(LoadedWriteNeighborhood.allReady(12, 8, onlyOne));
        assertFalse(LoadedWriteNeighborhood.allReady(12, 8, 4, onlyOne));
        assertTrue(LoadedWriteNeighborhood.allReady(8, 8, onlyOne));
        assertFalse(LoadedWriteNeighborhood.allReady(8, 8, 8, onlyOne));
    }
}
