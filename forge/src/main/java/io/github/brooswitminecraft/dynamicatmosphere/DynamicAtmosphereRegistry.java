package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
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

    /** The dye flowers vanilla lacks. Meadows and Flower Forests grow them in new chunks. */
    static final List<DeferredBlock<WildflowerBlock>> WILDFLOWERS = List.of(
        wildflower("green_hellebore", MobEffects.POISON, 8),
        wildflower("bells_of_ireland", MobEffects.JUMP, 6),
        wildflower("turquoise_puya", MobEffects.NIGHT_VISION, 5),
        wildflower("chocolate_cosmos", MobEffects.SATURATION, 0.35F),
        wildflower("wild_violet", MobEffects.WEAKNESS, 7));
    private static final List<DeferredBlock<FlowerPotBlock>> POTTED_WILDFLOWERS = WILDFLOWERS.stream()
        .map(DynamicAtmosphereRegistry::potted).toList();

    private static DeferredBlock<WildflowerBlock> wildflower(String name, Holder<MobEffect> stewEffect, float stewSeconds) {
        var block = BLOCKS.register(name, () -> new WildflowerBlock(stewEffect, stewSeconds, BlockBehaviour.Properties.of()
            .mapColor(MapColor.PLANT).noCollission().instabreak().sound(SoundType.GRASS)
            .offsetType(BlockBehaviour.OffsetType.XZ).pushReaction(PushReaction.DESTROY)));
        ITEMS.registerSimpleBlockItem(name, block, new Item.Properties());
        return block;
    }

    private static DeferredBlock<FlowerPotBlock> potted(DeferredBlock<WildflowerBlock> flower) {
        return BLOCKS.register("potted_" + flower.getId().getPath(), () -> new FlowerPotBlock(
            () -> (FlowerPotBlock) Blocks.FLOWER_POT, flower,
            BlockBehaviour.Properties.of().instabreak().noOcclusion().pushReaction(PushReaction.DESTROY)));
    }

    static void registerPottedWildflowers() {
        for (int i = 0; i < WILDFLOWERS.size(); i++)
            ((FlowerPotBlock) Blocks.FLOWER_POT).addPlant(WILDFLOWERS.get(i).getId(), POTTED_WILDFLOWERS.get(i));
    }

    private static final DeferredRegister<net.minecraft.world.entity.EntityType<?>> ENTITY_TYPES =
        DeferredRegister.create(net.minecraft.core.registries.Registries.ENTITY_TYPE, DynamicAtmosphereMod.MODID);
    /** Condensed water or lava on its way down; see {@link FallingCondensation}. */
    public static final net.neoforged.neoforge.registries.DeferredHolder<net.minecraft.world.entity.EntityType<?>,
        net.minecraft.world.entity.EntityType<FallingCondensation>> FALLING_CONDENSATION = ENTITY_TYPES.register("falling_condensation",
        id -> net.minecraft.world.entity.EntityType.Builder.<FallingCondensation>of(FallingCondensation::new, net.minecraft.world.entity.MobCategory.MISC)
            .sized(0.25F, 0.25F).fireImmune().noSummon().clientTrackingRange(4).updateInterval(20).build(id.toString()));

    static boolean declaresBlock(net.minecraft.resources.ResourceLocation id) {
        return BLOCKS.getEntries().stream().anyMatch(entry -> entry.getId().equals(id));
    }

    private static void addCreativeItems(net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(net.minecraft.world.item.CreativeModeTabs.NATURAL_BLOCKS)) {
            event.accept(ASH_LAYER_ITEM.get());
            for (var flower : WILDFLOWERS) event.accept(flower.get());
        }
    }

    private DynamicAtmosphereRegistry() { }

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        ENTITY_TYPES.register(modEventBus);
        modEventBus.addListener(DynamicAtmosphereRegistry::addCreativeItems);
    }
}
