package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import io.github.brooswitminecraft.layeredslopes.GravityLayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredSideBlock;
import net.minecraft.world.level.block.Block;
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
    static final DeferredBlock<SwappingBlock> SWAPPING =
        BLOCKS.registerBlock("swapping_block", SwappingBlock::new, BlockBehaviour.Properties.of());
    static final DeferredBlock<RefusingBlock> REFUSING_AIR = BLOCKS.registerBlock("refusing_air", RefusingBlock::new,
        BlockBehaviour.Properties.of().replaceable().noCollission().noLootTable().air());
    /** A layered material that neither Dynamic Atmosphere nor Layered Blocks knows, with its full block. */
    static final DeferredBlock<GravityLayeredBlock> TEST_LAYER =
        BLOCKS.registerBlock("test_layer", GravityLayeredBlock::new, BlockBehaviour.Properties.of());
    static final DeferredBlock<LayeredSideBlock> TEST_LAYER_SIDE =
        BLOCKS.registerBlock("test_layer_side", properties -> new LayeredSideBlock(TEST_LAYER, properties), BlockBehaviour.Properties.of());
    static final DeferredBlock<Block> TEST_BLOCK =
        BLOCKS.registerBlock("test_block", Block::new, BlockBehaviour.Properties.of());
    static final DeferredBlock<RefusingLayer> REFUSING_LAYER =
        BLOCKS.registerBlock("refusing_layer", RefusingLayer::new, BlockBehaviour.Properties.of());

    public DustFixtureMod(IEventBus modBus) {
        BLOCKS.register(modBus);
        NeoForge.EVENT_BUS.addListener(DustFixtureMod::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(FlowerFixture::onNotify);
        NeoForge.EVENT_BUS.addListener(WoolFixture::onNotify);
        NeoForge.EVENT_BUS.addListener(WoolFixture::onLoad);
        NeoForge.EVENT_BUS.addListener(LayerExchangeFixture::onEffect);
        NeoForge.EVENT_BUS.addListener(VanishingItemFixture::onJoin);
        NeoForge.EVENT_BUS.addListener(VanishingItemFixture::onTick);
        NeoForge.EVENT_BUS.addListener(VanishingItemFixture::onLeave);
        NeoForge.EVENT_BUS.addListener(FallingLiquidFixture::onJoin);
        NeoForge.EVENT_BUS.addListener(NaturalGlowstoneFixture::onLoad);
        NeoForge.EVENT_BUS.addListener(NaturalGlowstoneFixture::onUnload);
        BucketFixture.listen(NeoForge.EVENT_BUS);
    }

    private static void onRegisterCommands(RegisterCommandsEvent event) {
        DustFixtureCommands.register(event.getDispatcher());
        FlowerFixture.register(event.getDispatcher());
        WoolFixture.register(event.getDispatcher());
    }
}
