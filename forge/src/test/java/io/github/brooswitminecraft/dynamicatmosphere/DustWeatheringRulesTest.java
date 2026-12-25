package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.brooswitminecraft.layeredslopes.Anchor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The shipped dust weathering rules and the {@code moisture} and {@code settle_layers} fields they use. */
class DustWeatheringRulesTest {
    private static final int BREAK_EMISSION = 16;

    @BeforeAll static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void rulesListExactlyTheApprovedSteps() throws Exception {
        assertEquals(Map.of("grass_block","dirt", "dirt","coarse_dirt",
            "layered_grass","layered_dirt", "layered_dirt","layered_coarse_dirt"), pairs("dust_covers_grass"));
        assertEquals(Map.of("grass_block","mud", "dirt","mud", "coarse_dirt","mud",
            "layered_grass","layered_mud", "layered_dirt","layered_mud", "layered_coarse_dirt","layered_mud"), pairs("dust_mud"));
        var smooth = new TreeMap<String,String>();
        for (var id : List.of("stone","stone_slab","sandstone","sandstone_slab","sandstone_stairs",
                "red_sandstone","red_sandstone_slab","red_sandstone_stairs")) smooth.put(id, "smooth_" + id);
        smooth.put("layered_stone", "layered_smooth_stone");
        assertEquals(smooth, pairs("dust_smooths_stone"));
        assertEquals(Map.of("air","layered_dirt"), pairs("dust_settles"));
    }

    @Test void conversionsKeepEverySharedState() throws Exception {
        for (var name : List.of("dust_covers_grass","dust_mud","dust_smooths_stone")) {
            var json = rule(name);
            var deposition = parse(json);
            var input = id(json,"replace");
            var main = BuiltInRegistries.BLOCK.get(id(json,"block"));
            for (var pair : pairs(name).entrySet()) {
                if (pair.getKey().startsWith("layered_")) continue;
                Block from = block(pair.getKey()), to = block(pair.getValue());
                for (var state : from.getStateDefinition().getPossibleStates()) {
                    assertTrue(deposition.matchesInput(state, input), state.toString());
                    var next = deposition.result(state, deposition.output(state, main));
                    assertSame(to, next.getBlock(), state.toString());
                    for (var property : to.getStateDefinition().getProperties())
                        assertEquals(state.getValue(property), next.getValue(property), state + " " + property);
                }
            }
            for (var other : List.of(Blocks.AIR, Blocks.WATER, Blocks.OAK_PLANKS, Blocks.CHEST, Blocks.STONE_BRICKS,
                    Blocks.CUT_SANDSTONE, Blocks.CHISELED_SANDSTONE, Blocks.SMOOTH_STONE, Blocks.MUD, Blocks.FARMLAND))
                assertFalse(deposition.matchesInput(other.defaultBlockState(), input), name + " " + other);
        }
    }

    @Test void wetAndDryNeverApplyToTheSameBlock() throws Exception {
        var mud = parse(rule("dust_mud"));
        assertEquals(BlockDeposition.Moisture.WET, mud.moisture());
        var dry = List.of(parse(rule("dust_covers_grass")), parse(rule("dust_settles")));
        for (var deposition : dry) assertEquals(BlockDeposition.Moisture.DRY, deposition.moisture());
        for (boolean air : new boolean[] {false,true}) for (boolean water : new boolean[] {false,true})
            for (double vapor : new double[] {0,0.49,0.5,1}) {
                boolean wet = mud.matchesNeighbors(air, water, () -> vapor);
                assertEquals(water || air && vapor >= 0.5, wet);
                for (var deposition : dry) if (wet && air) assertFalse(deposition.matchesNeighbors(air, water, () -> vapor));
            }
        assertFalse(dry.getFirst().matchesNeighbors(false, false, () -> 0), "buried grass");
        assertTrue(dry.getFirst().matchesNeighbors(true, false, () -> 0));
        // A layer settles into air, so vapor counts there even when every neighbour is solid.
        assertFalse(dry.getLast().matchesNeighbors(false, false, () -> 1));
        assertTrue(dry.getLast().matchesNeighbors(false, false, () -> 0));
        assertTrue(mud.matchesNeighbors(false, true, () -> { throw new AssertionError("water already decides"); }));
    }

    @Test void thinLayersStopAtTheirCapAndNeedSupport() {
        var fresh = new DirtLayerDeposition.Placement(Anchor.FLOOR, 1, false);
        assertEquals(Optional.of(fresh), DirtLayerDeposition.placementAt(DirtLayerDeposition.Spot.air(Anchor.FLOOR), 4));
        assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(DirtLayerDeposition.Spot.air(null), 4));
        for (var anchor : Anchor.values()) {
            for (int layers = 1; layers < 4; layers++)
                assertEquals(Optional.of(new DirtLayerDeposition.Placement(anchor, layers + 1, true)),
                    DirtLayerDeposition.placementAt(DirtLayerDeposition.Spot.dirtLayer(anchor, layers, anchor), 4));
            for (int layers = 4; layers <= 16; layers++)
                assertEquals(Optional.empty(), DirtLayerDeposition.placementAt(DirtLayerDeposition.Spot.dirtLayer(anchor, layers, anchor), 4));
        }
    }

    @Test void everyRulePaysAndDiggingLayersUpGivesNoProfit() throws Exception {
        for (var name : List.of("dust_covers_grass","dust_mud","dust_smooths_stone","dust_settles")) {
            var json = rule(name);
            assertEquals("dynamicatmosphere:dust", json.get("material").getAsString());
            assertTrue(json.get("cost_on_success").getAsInt() > BREAK_EMISSION, name);
            assertEquals(1200, json.get("check_interval_ticks").getAsInt());
            assertEquals(0.05, json.get("chance_per_check").getAsDouble());
        }
    }

    /** Nothing that dust changes may be led back by any chain of shipped replacement rules. */
    @Test void dustStepsAreNeverUndone() throws Exception {
        var steps = new HashMap<String,Set<String>>();
        try (var files = Files.list(Path.of(DustWeatheringRulesTest.class.getResource(FOLDER + "dust_mud.json").toURI()).getParent())) {
            for (var file : files.toList()) {
                var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                if (json.has("enabled") && !json.get("enabled").getAsBoolean() || json.has("increment_property")) continue;
                pairs(json).forEach((from, to) -> { if (!from.equals("air")) steps.computeIfAbsent(from, k -> new HashSet<>()).add(to); });
            }
        }
        for (var name : List.of("dust_covers_grass","dust_mud","dust_smooths_stone")) for (var step : pairs(name).entrySet()) {
            var seen = new HashSet<String>();
            var open = new ArrayList<>(List.of(step.getValue()));
            while (!open.isEmpty()) {
                var next = open.removeLast();
                assertNotEquals(step.getKey(), next, "undone after becoming " + step.getValue());
                if (seen.add(next)) open.addAll(steps.getOrDefault(next, Set.of()));
            }
        }
    }

    @Test void rejectsFieldsThatWouldBeIgnored() {
        for (var extra : List.of("\"wet_vapor_fullness\":0.5", "\"moisture\":\"damp\"", "\"settle_layers\":4",
                "\"moisture\":\"wet\",\"wet_vapor_fullness\":0", "\"moisture\":\"wet\",\"fluid_units\":1"))
            assertThrows(IllegalArgumentException.class, () -> parse(json("minecraft:stone", "minecraft:cobblestone", extra)), extra);
        for (var extra : List.of("\"settle_layers\":0", "\"settle_layers\":17", "\"settle_layers\":4,\"copy_properties\":true"))
            assertThrows(IllegalArgumentException.class, () -> parse(json("minecraft:air", "dynamicterrain:layered_dirt", extra)), extra);
        assertThrows(IllegalArgumentException.class, () -> parse(json("minecraft:air", "minecraft:dirt", "\"settle_layers\":4")));
        assertEquals(4, parse(json("minecraft:air", "dynamicterrain:layered_dirt", "\"settle_layers\":4")).maxLayers());
    }

    private static final String FOLDER = "/data/dynamicatmosphere/atmosphere/atmosphere_to_block/";

    private static JsonObject json(String replace, String block, String extra) {
        return JsonParser.parseString("{\"replace\":\"" + replace + "\",\"block\":\"" + block + "\"," + extra + "}").getAsJsonObject();
    }

    private static Map<String,String> pairs(String name) throws Exception { return pairs(rule(name)); }

    private static Map<String,String> pairs(JsonObject json) {
        var pairs = new TreeMap<String,String>();
        pairs.put(json.has("replace") ? id(json,"replace").getPath() : "air", id(json,"block").getPath());
        if (json.has("also_convert")) for (var element : json.getAsJsonArray("also_convert")) {
            var pair = element.getAsJsonObject();
            assertNull(pairs.put(id(pair,"replace").getPath(), id(pair,"block").getPath()));
            assertEquals(id(pair,"replace").getNamespace().equals("minecraft"),
                !pair.has("required") || pair.get("required").getAsBoolean(), pair.toString());
        }
        return pairs;
    }

    private static ResourceLocation id(JsonObject json, String key) { return ResourceLocation.parse(json.get(key).getAsString()); }

    private static BlockDeposition parse(JsonObject json) {
        return BlockDeposition.parse(json, id(json,"block"), id(json,"replace"));
    }

    private static Block block(String path) {
        var key = ResourceLocation.withDefaultNamespace(path);
        assertTrue(BuiltInRegistries.BLOCK.containsKey(key), path);
        return BuiltInRegistries.BLOCK.get(key);
    }

    private static JsonObject rule(String name) throws Exception {
        return JsonParser.parseString(Files.readString(Path.of(DustWeatheringRulesTest.class.getResource(FOLDER + name + ".json").toURI())))
            .getAsJsonObject();
    }
}
