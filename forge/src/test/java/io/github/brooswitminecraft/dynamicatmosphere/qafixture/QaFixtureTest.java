package io.github.brooswitminecraft.dynamicatmosphere.qafixture;

import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

class QaFixtureTest {
    private static final String OVERWORLD = "minecraft:overworld";

    private static Set<String> children(CommandNode<CommandSourceStack> node) {
        var names = new TreeSet<String>();
        node.getChildren().forEach(child -> names.add(child.getName()));
        return names;
    }

    @Test void theMovedToolsAreRegisteredUnderTheFixturesOwnRootOnly() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        QaFixtureCommands.register(dispatcher);
        assertEquals(Set.of("qafixture"), children(dispatcher.getRoot()), "nothing is added to the mod's own commands");
        var root = dispatcher.getRoot().getChild("qafixture");
        assertEquals(Set.of("demo", "illumination", "wind"), children(root));
        assertEquals(Set.of("prepare","probe","door","seal","held","mainheld","heldprobe","wet","wetprobe","airborne","fallprobe","remove","vapor","glow","shared","sharedRemove","unloadedProbe","inspect","ready","unarm","switchSoul","switchWarm","move","wetTransition"), children(root.getChild("illumination")));
        var wind = root.getChild("wind");
        assertEquals(Set.of("clear", "crosswind", "entities", "measure", "probe"), children(wind));
        assertEquals(Set.of("clear", "crosswind", "measure"), children(wind.getChild("entities")));
        assertNotNull(dispatcher.findNode(java.util.List.of("qafixture", "wind", "crosswind", "x", "z", "radius")));
        assertNotNull(dispatcher.findNode(java.util.List.of("qafixture", "wind", "entities", "measure", "ticks", "radius")));
    }

    @ParameterizedTest @EnumSource(Hidden.class)
    void everyMemberTheToolsReadStillExistsInTheMod(Hidden hidden) {
        assertNotNull(hidden.resolve());
        boolean onInstance = Set.of(Hidden.MATERIAL_CACHE, Hidden.MATERIAL_NAME, Hidden.MATERIAL_SELF_LIT,
            Hidden.STORED_AMOUNT).contains(hidden);
        assertEquals(!onInstance, hidden.isStatic());
    }

    @Test void readsGoToTheModsOwnArithmetic() {
        assertEquals(0.0, Hidden.WIND_RESPONSE.<Double>read(0.0));
        assertTrue(Hidden.WIND_RESPONSE.<Double>read(1.0) > 0);
        assertEquals(0f, Hidden.LIGHT_FACTOR.<Float>read(0, 0, 1f));
        assertEquals(1f, Hidden.LIGHT_FACTOR.<Float>read(14, 0, 1f), 0.01f);
    }

    @Test void everyListedMixinIsInTheFixture() throws Exception {
        try (var stream = QaFixtureTest.class.getResourceAsStream("/dynamicatmosphere_qa_fixture.mixins.json")) {
            assertNotNull(stream);
            var json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            String folder = "/" + json.get("package").getAsString().replace('.', '/') + "/";
            assertEquals(3, json.getAsJsonArray("mixins").size());
            for (var name : json.getAsJsonArray("mixins"))
                assertNotNull(QaFixtureTest.class.getResource(folder + name.getAsString() + ".class"), name.getAsString());
        }
    }

    @Test void theCrosswindReachesOnlyItsOwnAreaAndIsAtMostAUnitCurrent() {
        var crosswind = new Crosswind(OVERWORLD, 100, -40, 48, 0.8, 0);
        assertTrue(crosswind.covers(OVERWORLD, 100, -40));
        assertTrue(crosswind.covers(OVERWORLD, 130, -10));
        assertFalse(crosswind.covers(OVERWORLD, 300, -40));
        assertFalse(crosswind.covers("minecraft:the_nether", 100, -40));
        assertEquals(0.8, crosswind.x(), 1e-12);
        var strong = new Crosswind("d", 0, 0, 8, 3, 4);
        assertEquals(1, Math.hypot(strong.x(), strong.z()), 1e-12);
        assertEquals(0.6, strong.x(), 1e-12);
    }

    private static String line(String material, boolean selfLit, int light, float strength) {
        return ProbeLine.describe(material, selfLit, 120, light, strength,
            (block, sky, s) -> Hidden.LIGHT_FACTOR.<Float>read(block, sky, s));
    }

    @Test void probeLinesTellNonEmissiveVaporFromSelfLitGlowGas() {
        int pitchBlack = 0;
        String vapor = line("VAPOR", false, pitchBlack, 1f);
        assertTrue(vapor.contains("non-emissive"), vapor);
        assertTrue(vapor.contains("0%") && vapor.endsWith("(black)"), vapor);
        String glow = line("GLOW_GAS", true, pitchBlack, 1f);
        assertTrue(glow.contains("self-lit, not darkened"), glow);
        assertFalse(glow.contains("(black)"), glow);
        String faintSky = line("VAPOR", false, 2, 1f);
        assertTrue(faintSky.contains("sky 2") && !faintSky.contains("(black)"), faintSky);
        String torch = line("VAPOR", false, 14 << 4, 1f);
        assertTrue(torch.contains("100%"), torch);
        assertTrue(line("VAPOR", false, pitchBlack, 0f).contains("darkness off"));
        assertTrue(line("VAPOR", false, -1, 1f).contains("not loaded"));
    }
}
