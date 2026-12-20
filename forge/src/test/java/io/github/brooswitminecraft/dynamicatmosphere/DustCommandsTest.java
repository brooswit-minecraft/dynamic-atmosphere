package io.github.brooswitminecraft.dynamicatmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class DustCommandsTest {
    @Test
    void dustProbeJoinsTheExistingRootWithoutReplacingIt() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        new ForgeAtmospherePrototype().registerCommands(dispatcher);
        DustCommands.register(dispatcher);

        var root = dispatcher.getRoot().getChild("dynamicatmosphere");
        assertNotNull(root.getChild("status"), "the existing commands stay registered");
        assertNotNull(root.getChild("smoke"), "the existing commands stay registered");
        var dust = root.getChild("dust");
        assertNotNull(dust);
        assertNotNull(dust.getChild("status").getChild("pos").getCommand(), "status runs with a position");
        assertNotNull(dust.getChild("emit").getChild("pos").getChild("amount").getCommand(),
            "emit runs with a position and an amount");
    }

    @Test
    void statusLineIsStableForTheRuntimeCheck() {
        assertEquals("Dust cell at 8,-60,8: amount=614, capacity=512",
            DustCommands.describe(new BlockPos(8, -60, 8), 614, 512));
    }
}
