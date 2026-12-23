package io.github.brooswitminecraft.dynamicatmosphere;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

class ProductionCommandsTest {
    @Test
    void theShippedModRegistersNoDustProbe() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        new ForgeAtmospherePrototype().registerCommands(dispatcher);
        var root = dispatcher.getRoot().getChild("dynamicatmosphere");
        assertNotNull(root, "the existing commands stay registered");
        assertNull(root.getChild("dust"), "the Dust probe lives only in the test fixture jar");
        assertNull(dispatcher.getRoot().getChild("dustfixture"), "the fixture root is not in the shipped mod");
    }
}
