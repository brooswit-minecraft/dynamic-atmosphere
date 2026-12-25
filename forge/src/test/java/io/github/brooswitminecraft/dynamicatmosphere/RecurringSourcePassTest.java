package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The section scan's shortcuts must pick exactly the sections, blocks, rules and order they always did. */
class RecurringSourcePassTest {
    private static final TagKey<Biome> NETHER = biomeTag("nether");
    private static final TagKey<Biome> SPOOKY = biomeTag("spooky");
    private static Holder<Biome> plains, wastes, valley;
    private static MappedRegistry<Biome> biomes;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        biomes = new MappedRegistry<>(Registries.BIOME, com.mojang.serialization.Lifecycle.stable());
        plains = register("plains");
        wastes = register("wastes");
        valley = register("valley");
        biomes.freeze();
        biomes.bindTags(Map.of(NETHER, List.of(wastes, valley), SPOOKY, List.of(valley)));
    }

    private static Holder<Biome> register(String name) {
        var effects = new BiomeSpecialEffects.Builder().fogColor(0).waterColor(0).waterFogColor(0).skyColor(0).build();
        var biome = new Biome.BiomeBuilder().hasPrecipitation(false).temperature(1).downfall(0).specialEffects(effects)
            .mobSpawnSettings(MobSpawnSettings.EMPTY).generationSettings(BiomeGenerationSettings.EMPTY).build();
        return biomes.register(ResourceKey.create(Registries.BIOME, id(name)), biome,
            net.minecraft.core.RegistrationInfo.BUILT_IN);
    }

    private static ResourceLocation id(String name) { return ResourceLocation.fromNamespaceAndPath("test", name); }

    private static TagKey<Biome> biomeTag(String name) { return TagKey.create(Registries.BIOME, id(name)); }

    private static RecurringBlockSource rule(TagKey<Biome> biome, Map<String, Set<String>> state, Block... blocks) {
        return new RecurringBlockSource("dynamicatmosphere:smoke", Set.of(blocks), List.of(), state, "", true, 300, 1, 1,
            null, biome, false, 1, false);
    }

    private static RecurringSourcePass pass() {
        var pass = new RecurringSourcePass(300);
        pass.burning.add(rule(null, Map.of(), Blocks.LAVA));
        pass.burning.add(rule(null, Map.of("lit", Set.of("true")), Blocks.FURNACE));
        pass.burning.add(rule(NETHER, Map.of(), Blocks.GRAVEL, Blocks.BLACKSTONE));
        pass.burning.add(rule(SPOOKY, Map.of(), Blocks.GRAVEL, Blocks.SOUL_SAND));
        return pass;
    }

    private static final List<BlockState> STATES = new ArrayList<>();

    private static List<BlockState> states() {
        if (STATES.isEmpty()) {
            for (var block : List.of(Blocks.AIR, Blocks.STONE, Blocks.LAVA, Blocks.GRAVEL, Blocks.BLACKSTONE, Blocks.SOUL_SAND))
                STATES.add(block.defaultBlockState());
            STATES.add(Blocks.FURNACE.defaultBlockState().setValue(BlockStateProperties.LIT, false));
            STATES.add(Blocks.FURNACE.defaultBlockState().setValue(BlockStateProperties.LIT, true));
        }
        return STATES;
    }

    private static LevelChunkSection section(Holder<Biome> biome) {
        return new LevelChunkSection(
            new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY, Blocks.AIR.defaultBlockState(), PalettedContainer.Strategy.SECTION_STATES),
            new PalettedContainer<>(biomes.asHolderIdMap(), biome, PalettedContainer.Strategy.SECTION_BIOMES));
    }

    private static List<RecurringBlockSource> direct(RecurringSourcePass pass, BlockState state) {
        return pass.burning.stream().filter(rule -> rule.matches(state)).toList();
    }

    @Test
    void everyBlockGetsItsOwnRulesHoweverStatesAlternate() {
        var pass = pass();
        var random = new Random(7);
        BlockState state = states().getFirst();
        for (int i = 0; i < 5000; i++) {
            if (random.nextInt(3) == 0) state = states().get(random.nextInt(states().size()));
            assertEquals(direct(pass, state), pass.matches(state), state.toString());
        }
        pass.clear();
        for (var each : states()) assertEquals(direct(pass, each), pass.matches(each), each.toString());
    }

    @Test
    void theGateAcceptsExactlySectionsSomeRuleCouldEmitFrom() {
        var pass = pass();
        var random = new Random(11);
        int accepted = 0;
        for (int i = 0; i < 400; i++) {
            var biome = List.of(plains, wastes, valley).get(random.nextInt(3));
            var section = section(biome);
            var present = new HashSet<BlockState>(Set.of(Blocks.AIR.defaultBlockState()));
            for (int n = random.nextInt(4); n > 0; n--) {
                var state = states().get(random.nextInt(states().size()));
                section.setBlockState(random.nextInt(16), random.nextInt(8), 8 + n, state, false);
                present.add(state);
            }
            boolean expected = present.stream().flatMap(state -> direct(pass, state).stream())
                .anyMatch(rule -> rule.biome() == null || biome.is(rule.biome()));
            assertEquals(expected, pass.mayEmit(section), present + " in " + biome);
            if (expected) accepted++;
        }
        assertTrue(accepted > 50 && accepted < 350, "both outcomes are covered: " + accepted);
    }

    @Test
    void aNetherOnlyRuleNeverOpensAnOverworldSection() {
        var pass = pass();
        var overworld = section(plains);
        overworld.setBlockState(1, 2, 3, Blocks.GRAVEL.defaultBlockState(), false);
        assertFalse(pass.mayEmit(overworld));
        var nether = section(wastes);
        nether.setBlockState(1, 2, 3, Blocks.GRAVEL.defaultBlockState(), false);
        assertTrue(pass.mayEmit(nether));
    }

    @Test
    void producerCyclesKeepTheirChunkOrder() {
        var random = new Random(3);
        // "a:z" sorts before "b:a" as text; ordering by path first would turn those two around.
        var dimensions = List.of("a:z", "b:a", "minecraft:the_nether", "minecraft:overworld").stream()
            .map(name -> ResourceKey.<Level>create(Registries.DIMENSION, ResourceLocation.parse(name))).toList();
        var keys = new HashSet<ForgeAtmospherePrototype.ChunkKey>();
        while (keys.size() < 500) keys.add(new ForgeAtmospherePrototype.ChunkKey(
            dimensions.get(random.nextInt(4)), random.nextInt(41) - 20, random.nextInt(41) - 20));
        var expected = new TreeSet<ForgeAtmospherePrototype.ChunkKey>((a, b) -> {
            int byId = a.dimension().location().toString().compareTo(b.dimension().location().toString());
            if (byId != 0) return byId;
            return a.x() != b.x() ? Integer.compare(a.x(), b.x()) : Integer.compare(a.z(), b.z());
        });
        expected.addAll(keys);
        assertEquals(List.copyOf(expected), ForgeAtmospherePrototype.producerOrder(keys));
    }
}
