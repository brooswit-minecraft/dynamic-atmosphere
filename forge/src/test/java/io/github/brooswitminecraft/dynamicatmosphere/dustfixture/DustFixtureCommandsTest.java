package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class DustFixtureCommandsTest {
    @Test
    void fixtureRegistersStatusAndEmit() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        DustFixtureCommands.register(dispatcher);
        var root = dispatcher.getRoot().getChild(DustFixtureCommands.ROOT);
        assertNotNull(root);
        assertNotNull(root.getChild("status").getChild("pos").getCommand(), "status runs with a position");
        assertNotNull(root.getChild("emit").getChild("pos").getChild("amount").getCommand(),
            "emit runs with a position and an amount");
        for (String action : new String[] {"place", "check", "clear"})
            assertNotNull(root.getChild("weathering").getChild(action).getCommand(), "weathering " + action + " runs");
    }

    @Test
    void statusLineIsStableForTheRuntimeCheck() {
        assertEquals("Dust cell at 8,-60,8: amount=614, capacity=512",
            DustFixtureCommands.describe(new BlockPos(8, -60, 8), 614, 512));
    }
}
