package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * MINECRAFT-1 (B4): the mod's first registered block and item. ID {@code dynamicatmosphere:end_sand}
 * is FROZEN -- sickos pins it, so renaming it later is a breaking change.
 */
public final class DynamicAtmosphereRegistry {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(DynamicAtmosphereMod.MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(DynamicAtmosphereMod.MODID);

    public static final DeferredBlock<EndSandBlock> END_SAND_BLOCK = BLOCKS.register("end_sand",
        key -> new EndSandBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_PURPLE)
            .sound(SoundType.SAND)
            .strength(0.5F)));
    public static final DeferredItem<BlockItem> END_SAND_ITEM =
        ITEMS.registerSimpleBlockItem("end_sand", END_SAND_BLOCK, new Item.Properties());

    public static final DeferredBlock<AshLayerBlock> ASH_LAYER = BLOCKS.register("ash_layer",
        key -> new AshLayerBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_GRAY)
            .sound(SoundType.SAND).strength(0.1F).noOcclusion().noCollission()));
    public static final DeferredItem<BlockItem> ASH_LAYER_ITEM =
        ITEMS.registerSimpleBlockItem("ash_layer", ASH_LAYER, new Item.Properties());

    private static final DeferredRegister<net.minecraft.world.entity.EntityType<?>> ENTITY_TYPES =
        DeferredRegister.create(net.minecraft.core.registries.Registries.ENTITY_TYPE, DynamicAtmosphereMod.MODID);
    /** Condensed water or lava on its way down; see {@link FallingCondensation}. */
    public static final net.neoforged.neoforge.registries.DeferredHolder<net.minecraft.world.entity.EntityType<?>,
        net.minecraft.world.entity.EntityType<FallingCondensation>> FALLING_CONDENSATION = ENTITY_TYPES.register("falling_condensation",
        id -> net.minecraft.world.entity.EntityType.Builder.<FallingCondensation>of(FallingCondensation::new, net.minecraft.world.entity.MobCategory.MISC)
            .sized(0.25F, 0.25F).fireImmune().noSummon().clientTrackingRange(4).updateInterval(20).build(id.toString()));

    private static final DeferredRegister<net.minecraft.core.particles.ParticleType<?>> PARTICLE_TYPES =
        DeferredRegister.create(net.minecraft.core.registries.Registries.PARTICLE_TYPE, DynamicAtmosphereMod.MODID);
    /** Client-local wisps use a neutral original sprite; no server particle packet is sent. */
    public static final net.neoforged.neoforge.registries.DeferredHolder<net.minecraft.core.particles.ParticleType<?>,
        net.minecraft.core.particles.SimpleParticleType> MATERIAL_WISP = PARTICLE_TYPES.register("material_wisp",
        () -> new net.minecraft.core.particles.SimpleParticleType(false));

    static boolean declaresBlock(net.minecraft.resources.ResourceLocation id) {
        return BLOCKS.getEntries().stream().anyMatch(entry -> entry.getId().equals(id));
    }

    private static void addCreativeItems(net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(net.minecraft.world.item.CreativeModeTabs.NATURAL_BLOCKS)) {
            event.accept(ASH_LAYER_ITEM.get());
        }
    }

    private DynamicAtmosphereRegistry() { }

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        ENTITY_TYPES.register(modEventBus);
        PARTICLE_TYPES.register(modEventBus);
        modEventBus.addListener(DynamicAtmosphereRegistry::addCreativeItems);
    }
}
