package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.TallFlowerBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Which flowers give off which essence, how faintly, and the files of the five new flowers. */
class FlowerEssencesTest {
    private static final Map<String, String> NEW_FLOWERS = Map.of("green_hellebore", "green", "bells_of_ireland", "lime",
        "turquoise_puya", "cyan", "chocolate_cosmos", "brown", "wild_violet", "purple");

    @BeforeAll static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static JsonObject json(String path) throws Exception {
        try (var in = FlowerEssencesTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static Map<String, String> colorsByFlower() throws Exception {
        var colors = new HashMap<String, String>();
        for (var color : ColorGraph.parse(json("/data/dynamicatmosphere/atmosphere/color_graph/dyes.json")).colors())
            for (var flower : json("/data/dynamicatmosphere/tags/block/essence_flowers/" + color + ".json").getAsJsonArray("values"))
                assertNull(colors.put(flower.getAsString(), color), flower + " has one color");
        return colors;
    }

    @Test void everyFlowerHasOneColorAndPotsHaveNone() throws Exception {
        var colors = colorsByFlower();
        for (Block block : BuiltInRegistries.BLOCK) {
            var id = BuiltInRegistries.BLOCK.getKey(block);
            if (!id.getNamespace().equals("minecraft")) continue;
            if (block instanceof FlowerBlock || block instanceof TallFlowerBlock
                || block == Blocks.PINK_PETALS || block == Blocks.PITCHER_PLANT)
                assertTrue(colors.containsKey(id.toString()), id.toString());
            else assertFalse(colors.containsKey(id.toString()), id.toString());
        }
        NEW_FLOWERS.forEach((flower, color) -> assertEquals(color, colors.get("dynamicatmosphere:" + flower)));
    }

    @Test void everyColorHasOneFaintSlowRule() throws Exception {
        for (var dye : net.minecraft.world.item.DyeColor.values()) {
            var rule = RecurringBlockSource.parse(
                json("/data/dynamicatmosphere/atmosphere/block_to_atmosphere/" + dye.getName() + "_flowers.json"));
            assertEquals("dynamicatmosphere:" + dye.getName() + "_essence", rule.material());
            assertEquals(List.of("dynamicatmosphere:essence_flowers/" + dye.getName()),
                rule.tags().stream().map(tag -> tag.location().toString()).toList());
            assertTrue(rule.blocks().isEmpty());
            assertEquals(300, rule.interval());
            assertEquals(0.1, rule.chance() * rule.amount(), 1e-9, "expected units per check");
            assertEquals(0.05, rule.maxFullness());
            assertTrue(rule.oncePerPlant());
        }
    }

    @Test void aTallFlowerEmitsOnceNotOncePerHalf() {
        var rule = new RecurringBlockSource("dynamicatmosphere:pink_essence", Set.of(Blocks.PEONY, Blocks.POPPY),
            List.of(), Map.of(), "", false, 300, 1, 1, null, null, false, 1, false, true);
        var peony = Blocks.PEONY.defaultBlockState();
        assertTrue(rule.matches(peony.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER)));
        assertFalse(rule.matches(peony.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER)));
        assertTrue(rule.matches(Blocks.POPPY.defaultBlockState()));
    }

    @Test void otherRulesStillMatchTheUpperHalf() {
        var parsed = RecurringBlockSource.parse(JsonParser.parseString(
            "{\"block\":\"minecraft:tall_grass\",\"material\":\"dynamicatmosphere:pollen\",\"on\":\"ongoing\",\"state\":{\"half\":\"upper\"}}")
            .getAsJsonObject());
        assertFalse(parsed.oncePerPlant());
        var grass = Blocks.TALL_GRASS.defaultBlockState();
        assertTrue(parsed.matches(grass.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER)));
        assertFalse(parsed.matches(grass.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER)));
        var either = new RecurringBlockSource("dynamicatmosphere:pollen", Set.of(Blocks.TALL_GRASS), List.of(), Map.of(), "",
            false, 300, 1, 1, null, null, false, 1, false);
        for (var half : DoubleBlockHalf.values()) assertTrue(either.matches(grass.setValue(DoublePlantBlock.HALF, half)));
    }

    @Test void vaporAndSmokeRefuseADissipationThatTheyWouldIgnore() {
        var fades = JsonParser.parseString("{\"dissipation_per_check\":0.2}").getAsJsonObject();
        for (var id : List.of("vapor", "smoke")) {
            assertThrows(IllegalArgumentException.class, () -> AtmospherePack.dissipation("dynamicatmosphere:" + id, fades), id);
            assertEquals(0, AtmospherePack.dissipation("dynamicatmosphere:" + id, new JsonObject()));
        }
        for (var id : List.of("red_essence", "pollen", "slime")) assertEquals(0.2, AtmospherePack.dissipation("dynamicatmosphere:" + id, fades));
    }

    @Test void dissipationLosesItsShareOnAverageAndNeverMoreThanIsThere() {
        assertEquals(0, ForgeAtmospherePrototype.fractionalLoss(7, 0, 0));
        assertEquals(7, ForgeAtmospherePrototype.fractionalLoss(7, 1, 0));
        assertEquals(1, ForgeAtmospherePrototype.fractionalLoss(10, 0.1, 0));
        var random = new Random(4242);
        for (int amount : new int[] {1, 3, 25, 512}) {
            long lost = 0;
            for (int i = 0; i < 100_000; i++) {
                int loss = ForgeAtmospherePrototype.fractionalLoss(amount, 0.1, random.nextDouble());
                assertTrue(loss >= 0 && loss <= amount);
                lost += loss;
            }
            assertEquals(amount * 0.1, lost / 100_000.0, 0.01, "amount " + amount);
        }
    }

    @Test void newFlowersHaveEveryFileTheyNeed() throws Exception {
        var assets = "/assets/dynamicatmosphere/";
        var data = "/data/dynamicatmosphere/";
        var lang = json(assets + "lang/en_us.json");
        var small = json("/data/minecraft/tags/block/small_flowers.json").getAsJsonArray("values");
        assertEquals(small, json("/data/minecraft/tags/item/small_flowers.json").getAsJsonArray("values"));
        assertEquals(NEW_FLOWERS.size(), small.size());
        for (var entry : NEW_FLOWERS.entrySet()) {
            String name = entry.getKey(), id = "dynamicatmosphere:" + name;
            assertTrue(small.contains(new com.google.gson.JsonPrimitive(id)));
            for (var block : List.of(name, "potted_" + name)) {
                assertTrue(DynamicAtmosphereRegistry.declaresBlock(ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", block)));
                json(assets + "blockstates/" + block + ".json");
                json(assets + "models/block/" + block + ".json");
                json(data + "loot_table/blocks/" + block + ".json");
                assertTrue(lang.has("block.dynamicatmosphere." + block), block);
            }
            json(assets + "models/item/" + name + ".json");
            var texture = javax.imageio.ImageIO.read(FlowerEssencesTest.class.getResource(assets + "textures/block/" + name + ".png"));
            assertEquals(16, texture.getWidth());
            assertEquals(16, texture.getHeight());
            var recipe = json(data + "recipe/" + entry.getValue() + "_dye_from_" + name + ".json");
            assertEquals("minecraft:" + entry.getValue() + "_dye", recipe.getAsJsonObject("result").get("id").getAsString());
            assertEquals(id, recipe.getAsJsonArray("ingredients").get(0).getAsJsonObject().get("item").getAsString());
        }
    }
}
