package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The shipped glowstone and slime rules give and take the same amount for one layer. */
class LayerExchangeRulesTest {
    @BeforeAll static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void aLayerCostsExactlyWhatItGivesBack() throws Exception {
        for (var name : List.of("glow", "slime")) {
            var emits = json("block_to_atmosphere/" + (name.equals("glow") ? "glowstone" : name) + "_emits_layers");
            var settles = json("atmosphere_to_block/" + name + "_settles");
            assertTrue(emits.get("takes_layer").getAsBoolean());
            assertEquals(emits.get("material"), settles.get("material"));
            assertEquals(emits.get("amount").getAsInt(), settles.get("cost_on_success").getAsInt(), name);
            // Through an optional tag, so the pack still loads where the layer is missing, as in these tests.
            String tag = (name.equals("glow") ? "glowstone" : name) + "_layers";
            assertTrue(emits.getAsJsonArray("blocks").contains(new com.google.gson.JsonPrimitive("#dynamicatmosphere:" + tag)), name);
            var layer = read("/data/dynamicatmosphere/tags/block/" + tag + ".json").getAsJsonArray("values").get(0).getAsJsonObject();
            assertEquals(settles.get("block"), layer.get("id"), "what settles can be given off again");
            assertFalse(layer.get("required").getAsBoolean() || settles.get("required").getAsBoolean(), name);
            // A block stops giving off before the gas is thick enough to settle, so neither feeds the other.
            assertTrue(emits.get("max_fullness").getAsDouble() < settles.get("min_fullness").getAsDouble(), name);
        }
    }

    /** Breaking glowstone used to release gas while still dropping the glowstone. */
    @Test void brokenGlowstoneAndSlimeReleaseNothing() {
        for (var name : List.of("glowstone_removed_glow_gas", "slime_block_removed_slime"))
            assertNull(getClass().getResource("/data/dynamicatmosphere/atmosphere/block_to_atmosphere/" + name + ".json"));
    }

    /** Every layer of ash is paid for, and nothing in the pack gives gas for one, however it was laid. */
    @Test void ashIsLaidInPaidLayersAndGivesNothingBack() throws Exception {
        for (var rule : List.of("smoke_ash_layer", "ash_fallout", "cinder_residue", "emberfall_residue")) {
            var settles = json("atmosphere_to_block/" + rule);
            assertEquals("layeredblockextralayers:layered_ash", settles.get("block").getAsString(), rule);
            assertEquals("minecraft:air", settles.get("replace").getAsString(), rule);
            assertEquals(4, settles.get("settle_layers").getAsInt(), rule);
            assertTrue(settles.get("cost_on_success").getAsInt() >= 12, rule);
            assertFalse(settles.get("required").getAsBoolean(), rule);
        }
        var sources = java.nio.file.Path.of(getClass().getResource("/data/dynamicatmosphere/atmosphere/block_to_atmosphere").toURI());
        try (var files = java.nio.file.Files.list(sources)) {
            for (var file : files.toList())
                assertFalse(java.nio.file.Files.readString(file).contains("layered_ash\""), file.toString());
        }
    }

    @Test void onlyWholeUnitsBuyALayer() {
        assertTrue(source("\"amount\":64").takesLayer());
        for (var bad : List.of("\"amount\":0.5", "\"amount\":1.5", "\"amount\":0", "\"amount\":2,\"amount_property\":\"candles\""))
            assertThrows(IllegalArgumentException.class, () -> source(bad), bad);
    }

    @Test void theGlowingEffectIsPaidForEachCreature() throws Exception {
        var json = json("atmosphere_to_effect_entity/glow_outline");
        assertTrue(AtmosphereExposure.parse(json).costPerEntity());
        json.remove("cost_on_success");
        assertThrows(IllegalArgumentException.class, () -> AtmosphereExposure.parse(json), "free");
        json.addProperty("cost_on_success", 4);
        json.addProperty("material", "dynamicatmosphere:vapor");
        assertThrows(IllegalArgumentException.class, () -> AtmosphereExposure.parse(json), "vapor");
    }

    private static RecurringBlockSource source(String fields) {
        return RecurringBlockSource.parse(JsonParser.parseString("{\"on\":\"ongoing\",\"block\":\"minecraft:glowstone\","
            + "\"material\":\"dynamicatmosphere:glow_gas\",\"placement\":\"at_block\",\"takes_layer\":true," + fields + "}").getAsJsonObject());
    }

    private static JsonObject json(String path) throws Exception {
        return read("/data/dynamicatmosphere/atmosphere/" + path + ".json");
    }

    private static JsonObject read(String path) throws Exception {
        try (var in = LayerExchangeRulesTest.class.getResourceAsStream(path)) {
            return JsonParser.parseReader(new InputStreamReader(in)).getAsJsonObject();
        }
    }
}
