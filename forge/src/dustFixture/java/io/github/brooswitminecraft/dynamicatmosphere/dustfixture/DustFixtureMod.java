package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * Test-only companion mod for CI boot checks. It is built into its own jar under
 * {@code forge/build/fixtures}, never into the Dynamic Atmosphere jar, and is never released.
 */
@Mod(DustFixtureMod.MOD_ID)
public final class DustFixtureMod {
    public static final String MOD_ID = "dynamicatmosphere_dust_fixture";

    public DustFixtureMod() {
        NeoForge.EVENT_BUS.addListener(DustFixtureMod::onRegisterCommands);
    }

    private static void onRegisterCommands(RegisterCommandsEvent event) {
        DustFixtureCommands.register(event.getDispatcher());
    }
}
