package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/** QA build only: the Nether test commands sit under the existing operator-only root. */
class NetherQaCommandsTest {
    @Test
    void netherQaCommandsAreUnderTheOperatorRootAlongsideTheExistingOnes() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        new ForgeAtmospherePrototype().registerCommands(dispatcher);
        var root = dispatcher.getRoot().getChild("dynamicatmosphere");
        assertNotNull(root.getChild("delete-material-data"), "the existing commands stay registered");
        var nether = root.getChild("nether");
        assertNotNull(nether, "nether QA commands are registered");
        assertNotNull(nether.getChild("probe").getChild("pos").getCommand());
        assertNotNull(nether.getChild("emit").getChild("pos").getCommand());
        var rain = nether.getChild("rain").getChild("start");
        assertNotNull(rain.getCommand());
        assertNotNull(rain.getChild("ticks").getCommand());
    }
}
