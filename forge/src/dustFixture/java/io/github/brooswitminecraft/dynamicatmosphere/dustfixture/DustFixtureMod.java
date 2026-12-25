package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Test-only companion mod for CI boot checks. It is built into its own jar under
 * {@code forge/build/fixtures}, never into the Dynamic Atmosphere jar, and is never released.
 */
@Mod(DustFixtureMod.MOD_ID)
public final class DustFixtureMod {
    public static final String MOD_ID = "dynamicatmosphere_dust_fixture";

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MOD_ID);
    static final DeferredBlock<RefusingBlock> REFUSING =
        BLOCKS.registerBlock("refusing_block", RefusingBlock::new, BlockBehaviour.Properties.of());
    static final DeferredBlock<RefusingBlock> REFUSING_AIR = BLOCKS.registerBlock("refusing_air", RefusingBlock::new,
        BlockBehaviour.Properties.of().replaceable().noCollission().noLootTable().air());

    public DustFixtureMod(IEventBus modBus) {
        BLOCKS.register(modBus);
        NeoForge.EVENT_BUS.addListener(DustFixtureMod::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(FlowerFixture::onNotify);
        NeoForge.EVENT_BUS.addListener(WoolFixture::onNotify);
    }

    private static void onRegisterCommands(RegisterCommandsEvent event) {
        DustFixtureCommands.register(event.getDispatcher());
        FlowerFixture.register(event.getDispatcher());
        WoolFixture.register(event.getDispatcher());
    }
}
