package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The shipped vapor and smoke rules, and the {@code also_convert} field that holds their pairs. */
class MossAndCrackRulesTest {
    @BeforeAll static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void vaporCoversEveryMossyPairAndKeepsEveryState() throws Exception {
        assertPairs("vapor_moss", "dynamicatmosphere:vapor", "mossy_",
            List.of("cobblestone","cobblestone_slab","cobblestone_stairs","cobblestone_wall",
                "stone_bricks","stone_brick_slab","stone_brick_stairs","stone_brick_wall"),
            List.of("cobblestone","stone_bricks"));
    }

    @Test void smokeCoversEveryCrackedPair() throws Exception {
        var bricks = List.of("stone_bricks","deepslate_bricks","deepslate_tiles","nether_bricks","polished_blackstone_bricks");
        assertPairs("smoke_cracks", "dynamicatmosphere:smoke", "cracked_", bricks, bricks);
    }

    /** Layered Blocks is absent here, so its pairs must be skipped while all vanilla ones work. */
    private static void assertPairs(String name, String material, String prefix, List<String> vanilla, List<String> layered)
            throws Exception {
        var json = rule(name);
        assertEquals(material, json.get("material").getAsString());
        var expected = new TreeMap<String,String>();
        for (var id : vanilla) expected.put("minecraft:" + id, "minecraft:" + prefix + id);
        for (var id : layered) expected.put("dynamicterrain:layered_" + id, "dynamicterrain:layered_" + prefix + id);
        var actual = new TreeMap<String,String>();
        actual.put(json.get("replace").getAsString(), json.get("block").getAsString());
        for (var element : json.getAsJsonArray("also_convert")) {
            var pair = element.getAsJsonObject();
            var from = pair.get("replace").getAsString();
            assertNull(actual.put(from, pair.get("block").getAsString()), from);
            assertEquals(from.startsWith("minecraft:"), !pair.has("required") || pair.get("required").getAsBoolean(), from);
        }
        assertEquals(expected, actual);

        var deposition = parse(json);
        assertEquals(BlockDeposition.Exposure.AIR, deposition.exposure());
        assertEquals(vanilla.size() - 1, deposition.alsoConvert().size());
        var input = ResourceLocation.parse(json.get("replace").getAsString());
        var main = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(json.get("block").getAsString()));
        for (var id : vanilla) {
            var changed = block(prefix + id);
            for (var state : block(id).getStateDefinition().getPossibleStates()) {
                assertTrue(deposition.matchesInput(state, input), state.toString());
                var next = deposition.result(state, deposition.output(state, main));
                assertSame(changed, next.getBlock(), state.toString());
                assertEquals(state.getValues(), next.getValues(), state.toString());
            }
            assertFalse(deposition.matchesInput(changed.defaultBlockState(), input), "already changed: " + id);
        }
        for (var other : List.of(Blocks.AIR, Blocks.STONE, Blocks.CHISELED_STONE_BRICKS, Blocks.INFESTED_STONE_BRICKS))
            assertFalse(deposition.matchesInput(other.defaultBlockState(), input), other.toString());
    }

    @Test void onlyPairsMarkedOptionalMayNameMissingBlocks() {
        var missing = "{\"replace\":\"minecraft:dirt\",\"block\":\"example:missing\"%s}";
        assertTrue(parse(also(missing.formatted(",\"required\":false"))).alsoConvert().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> parse(also(missing.formatted(""))));
        assertThrows(IllegalArgumentException.class, () -> parse(also(missing.formatted(",\"required\":true"))));
    }

    @Test void rejectsAmbiguousOrUselessPairs() {
        var bad = new ArrayList<JsonObject>();
        bad.add(also("{\"replace\":\"minecraft:stone\",\"block\":\"minecraft:andesite\"}"));
        bad.add(also("{\"replace\":\"minecraft:dirt\",\"block\":\"minecraft:dirt\"}"));
        bad.add(also("{\"replace\":\"minecraft:dirt\",\"block\":\"minecraft:mud\"},{\"replace\":\"minecraft:dirt\",\"block\":\"minecraft:clay\"}"));
        var fluid = also("");
        fluid.addProperty("fluid_units", 1);
        bad.add(fluid);
        var growing = also("{\"replace\":\"minecraft:dirt\",\"block\":\"minecraft:mud\"}");
        growing.addProperty("replace", "minecraft:wheat");
        growing.addProperty("block", "minecraft:wheat");
        growing.addProperty("increment_property", "age");
        bad.add(growing);
        for (var json : bad) assertThrows(IllegalArgumentException.class, () -> parse(json), json.toString());
    }

    private static JsonObject also(String pairs) {
        return JsonParser.parseString("{\"replace\":\"minecraft:stone\",\"block\":\"minecraft:cobblestone\",\"also_convert\":["
            + pairs + "]}").getAsJsonObject();
    }

    private static BlockDeposition parse(JsonObject json) {
        return BlockDeposition.parse(json, ResourceLocation.parse(json.get("block").getAsString()),
            ResourceLocation.parse(json.get("replace").getAsString()));
    }

    private static Block block(String id) {
        var key = ResourceLocation.withDefaultNamespace(id);
        assertTrue(BuiltInRegistries.BLOCK.containsKey(key), id);
        return BuiltInRegistries.BLOCK.get(key);
    }

    private static JsonObject rule(String name) throws Exception {
        try (var in = MossAndCrackRulesTest.class.getResourceAsStream(
                "/data/dynamicatmosphere/atmosphere/atmosphere_to_block/" + name + ".json")) {
            assertNotNull(in, name);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
