package io.github.brooswitminecraft.dynamicatmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

/** The exact commands in the released mod. Adding one means changing this list on purpose. */
class ProductionCommandsTest {
    private static CommandDispatcher<CommandSourceStack> shipped() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        new ForgeAtmospherePrototype().registerCommands(dispatcher);
        return dispatcher;
    }

    /** Every literal or argument path under this node, such as {@code smoke status}. */
    private static Set<String> paths(CommandNode<CommandSourceStack> node, String prefix) {
        var paths = new TreeSet<String>();
        for (var child : node.getChildren()) {
            String path = prefix + child.getName();
            if (child.getCommand() != null) paths.add(path);
            paths.addAll(paths(child, path + " "));
        }
        return paths;
    }

    @Test
    void onlyTheOperatorStatusAndDataCommandsShip() {
        assertEquals(Set.of(
                "dynamicatmosphere status",
                "dynamicatmosphere smoke status",
                "dynamicatmosphere delete-material-data",
                "dynamicatmosphere delete-material-data " + AtmosphericDumpSafety.CONFIRM_LITERAL),
            paths(shipped().getRoot(), ""));
        assertEquals(2, AtmosphericDumpSafety.REQUIRED_PERMISSION_LEVEL, "operators only");
    }

    @Test
    void testToolsLiveOnlyInTheFixtureJars() {
        var root = shipped().getRoot().getChild("dynamicatmosphere");
        assertNotNull(root, "the supported commands stay registered");
        for (var moved : Set.of("demo", "wind", "dust")) assertNull(root.getChild(moved), moved);
        for (var fixtureRoot : Set.of("dustfixture", "qafixture", "qafixtureclient", "dynamicatmosphereclient"))
            assertNull(shipped().getRoot().getChild(fixtureRoot), fixtureRoot);
    }

    @Test
    void theOldTestClassesAreGoneFromTheMod() {
        for (var name : Set.of("EntityWindQa", "PlayerWind$Crosswind"))
            assertThrows(ClassNotFoundException.class, () -> Class.forName(
                "io.github.brooswitminecraft.dynamicatmosphere." + name, false, ProductionCommandsTest.class.getClassLoader()), name);
    }
}
