package io.github.brooswitminecraft.dynamicatmosphere.qafixture;

import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Test-only companion mod for QA and CI boot checks. It is built into its own jar under
 * {@code forge/build/fixtures}, never into the Dynamic Atmosphere jar, and is never released.
 */
@Mod(QaFixtureMod.MOD_ID)
public final class QaFixtureMod {
    public static final String MOD_ID = "dynamicatmosphere_qa_fixture";

    public QaFixtureMod() {
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent event) -> QaFixtureCommands.register(event.getDispatcher()));
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> QaEntityWind.tick());
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
            QaPlayerWind.reset();
            QaEntityWind.reset();
        });
    }
}
