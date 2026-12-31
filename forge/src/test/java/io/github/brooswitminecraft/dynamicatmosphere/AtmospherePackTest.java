package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonParser;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AtmospherePackTest {
    @Test void shippedPackLoadsThroughMinecraftResourceManager() throws Exception {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var marker = Objects.requireNonNull(getClass().getResource(
            "/data/dynamicatmosphere/atmosphere/materials/smoke.json"));
        var root = java.nio.file.Path.of(marker.toURI()).getParent().getParent().getParent().getParent().getParent();
        var location = new net.minecraft.server.packs.PackLocationInfo("atmosphere-test",
            net.minecraft.network.chat.Component.literal("Atmosphere test"),
            net.minecraft.server.packs.repository.PackSource.DEFAULT, Optional.empty());
        var pack = new net.minecraft.server.packs.PathPackResources(location, root);
        try (var manager = new net.minecraft.server.packs.resources.MultiPackResourceManager(
                net.minecraft.server.packs.PackType.SERVER_DATA, List.of(pack))) {
            var snapshot = new AtmospherePack(null).prepare(manager,net.minecraft.util.profiling.InactiveProfiler.INSTANCE);
            assertEquals(84, snapshot.materials().size());
            assertEquals(16, snapshot.colors().colors().size());
            for (var color : snapshot.colors().colors()) {
                var essence = snapshot.colors().essence(color);
                assertEquals(0.1, snapshot.materials().get(essence).dissipation(), essence);
                assertEquals(2, snapshot.recurring().stream().filter(r -> r.material().equals(essence)).count(), essence);
                assertEquals(2, snapshot.rules().stream().filter(r -> r.flowers() != null && r.material().equals(essence)).count(), essence);
                assertEquals(java.util.List.of("minecraft:" + color), snapshot.rules().stream()
                    .filter(r -> r.family() == AtmospherePack.Family.ATMOSPHERE_TO_WOOL && r.material().equals(essence))
                    .map(r -> String.valueOf(r.target())).toList());
            }
            assertOlderRulesKeepTheirTurns(snapshot);
            assertEquals(0, snapshot.materials().get("dynamicatmosphere:pollen").dissipation());
            assertEquals(129, snapshot.worldgen().size());
            // What may settle as glowstone or slime comes from their own layers alone.
            assertEquals(List.of("dynamicatmosphere:glowstone_gas", "dynamicatmosphere:slime_block_gas"), snapshot.materials().values().stream()
                .filter(AtmospherePack.Material::paidOnly).map(AtmospherePack.Material::id).toList());
            assertTrue(snapshot.worldgen().stream().noneMatch(r -> r.blocks().contains(
                net.minecraft.resources.ResourceLocation.withDefaultNamespace("glowstone"))));
            var caveWater = net.minecraft.resources.ResourceLocation.withDefaultNamespace("water");
            var caveVapor = snapshot.worldgen().stream().filter(r -> r.material().equals("dynamicatmosphere:vapor")
                && r.placement() == AtmospherePack.SeedPlacement.CAVE_INTERIOR).toList();
            assertEquals(1, caveVapor.size());
            assertEquals(List.of(caveWater), caveVapor.getFirst().blocks());
            assertEquals(0.35, caveVapor.getFirst().maxFullness());
            assertEquals(Double.MAX_VALUE, silt(snapshot).maxFullness());
            // Cave fog is vapor: no shipped rule fills caves with cave mist regardless of water.
            assertTrue(snapshot.worldgen().stream().noneMatch(r -> r.material().equals("dynamicatmosphere:cave_mist")));
            assertTrue(snapshot.rules().stream().noneMatch(r -> r.trigger().equals("sampled_cave")
                && !r.material().equals("dynamicatmosphere:vapor")));
            var sampledCave = snapshot.rules().stream().filter(r -> r.trigger().equals("sampled_cave")).toList();
            assertEquals(1, sampledCave.size());
            assertEquals(caveWater, sampledCave.getFirst().target());
            assertEquals(7, snapshot.clouds().size());
            var silt = silt(snapshot);
            assertEquals(AtmospherePack.SeedPlacement.ADJACENT_WATER, silt.placement());
            var fume = snapshot.worldgen().stream().filter(r -> r.material().equals("dynamicatmosphere:basalt_fume"))
                .findFirst().orElseThrow();
            assertEquals(AtmospherePack.NearbyFluid.LAVA, fume.nearbyFluid());
            assertEquals(48, snapshot.spawns().size());
            var hoglin = snapshot.spawns().get(net.minecraft.resources.ResourceLocation.withDefaultNamespace("hoglin"));
            assertEquals(1, hoglin.rate(id -> 0));
            assertEquals(1.30, hoglin.rate(id -> id.endsWith(":crimson_spores") ? 1 : 0), 1e-9);
            assertEquals(.60, hoglin.rate(id -> id.endsWith(":warped_spores") ? 1 : 0), 1e-9);
            var bat = snapshot.spawns().get(net.minecraft.resources.ResourceLocation.withDefaultNamespace("bat"));
            assertEquals(1, bat.rate(id -> 0));
            assertEquals(1.5, bat.rate(id -> 1));
            var sandDust = snapshot.worldgen().stream()
                .filter(rule -> rule.material().equals("dynamicatmosphere:dust") && rule.blocks().contains(
                    net.minecraft.resources.ResourceLocation.withDefaultNamespace("red_sand")))
                .findFirst().orElseThrow();
            assertEquals(AtmospherePack.SeedPlacement.ABOVE_AIR, sandDust.placement());
            assertEquals(0.12, sandDust.chance());
            assertEquals(25, sandDust.amount());
            // Item drops are there for datapacks: no shipped rule makes them, so none can compete with a layer.
            assertEquals(EnumSet.complementOf(EnumSet.of(AtmospherePack.Family.ATMOSPHERE_TO_ITEM)), snapshot.rules().stream()
                .map(AtmospherePack.Rule::family).collect(java.util.stream.Collectors.toSet()));
            var wear = snapshot.recurring().stream().filter(r -> r.kinetics() != null).findFirst().orElseThrow();
            assertEquals(300, wear.interval());
            assertEquals(0.128, wear.kinetics().yield(32, 0, 100));
            assertEquals(0.576, wear.kinetics().yield(-32, 50, 100));
            assertEquals(1.024, wear.kinetics().yield(32, 100, 100));
            assertEquals(0, wear.kinetics().yield(0, 100, 100));
            assertNetherCoverage(snapshot);
            var burning = snapshot.recurring().stream().filter(r -> r.blocks().contains(
                net.minecraft.world.level.block.Blocks.FURNACE)).findFirst().orElseThrow();
            var furnace = net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState();
            assertFalse(burning.matches(furnace));
            assertTrue(burning.matches(furnace.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, true)));
            assertEquals(10, burning.amount());
            var depositionRules = snapshot.rules().stream()
                .filter(r -> r.family() == AtmospherePack.Family.ATMOSPHERE_TO_BLOCK)
                .collect(java.util.stream.Collectors.toMap(r -> r.id().getPath(), AtmospherePack.Rule::deposition));
            // Settling needs Layered Blocks, which is absent here, so required:false skips those rules.
            assertEquals(68, depositionRules.size());
            for (var settles : List.of("dust_settles","glow_settles","slime_settles")) assertFalse(depositionRules.containsKey(settles));
            var snow = net.minecraft.world.level.block.Blocks.SNOW.defaultBlockState();
            var layers = net.minecraft.world.level.block.SnowLayerBlock.LAYERS;
            var accumulation = depositionRules.get("avalanche_accumulation");
            assertNull(accumulation.result(snow, snow.getBlock()), "no fallback to vanilla snow");
            assertEquals(Set.of("frost_hollow_snow", "snow_haze_coating", "void_rime",
                "avalanche_accumulation", "ice_crystal_accumulation"), depositionRules.entrySet().stream()
                .filter(entry -> entry.getValue().layeredSnow()).map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet()));
            for (int before = 0; before <= 16; before++)
                assertEquals(before <= 14 ? before + 2 : -1, SnowDeposition.after(before));
            // Unmarked third-party rules retain the generic vanilla property increment.
            var vanilla = BlockDeposition.parse(JsonParser.parseString("{\"increment_property\":\"layers\"}").getAsJsonObject(),
                net.minecraft.resources.ResourceLocation.withDefaultNamespace("snow"),
                net.minecraft.resources.ResourceLocation.withDefaultNamespace("snow"));
            assertEquals(2, vanilla.result(snow, snow.getBlock()).getValue(layers).intValue());
            assertNull(vanilla.result(snow.setValue(layers,8),snow.getBlock()));
            var snowId = net.minecraft.resources.ResourceLocation.withDefaultNamespace("snow");
            var airId = net.minecraft.resources.ResourceLocation.withDefaultNamespace("air");
            var stoneId = net.minecraft.resources.ResourceLocation.withDefaultNamespace("stone");
            var optIn = JsonParser.parseString("{\"layered_snow\":true}").getAsJsonObject();
            assertTrue(BlockDeposition.parse(optIn, snowId, airId).layeredSnow());
            assertThrows(IllegalArgumentException.class, () -> BlockDeposition.parse(optIn, stoneId, airId));
            assertThrows(IllegalArgumentException.class, () -> BlockDeposition.parse(optIn, snowId, stoneId));
            assertThrows(IllegalArgumentException.class, () -> BlockDeposition.parse(optIn, snowId, snowId));
            var copying = JsonParser.parseString("{\"layered_snow\":true,\"copy_properties\":true}").getAsJsonObject();
            assertThrows(IllegalArgumentException.class, () -> BlockDeposition.parse(copying, snowId, airId));
            var facing = net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
            var wet = net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED;
            var bud = net.minecraft.world.level.block.Blocks.SMALL_AMETHYST_BUD.defaultBlockState()
                .setValue(facing, net.minecraft.core.Direction.DOWN).setValue(wet, true);
            var grown = depositionRules.get("grow_small_amethyst_bud").result(bud, net.minecraft.world.level.block.Blocks.MEDIUM_AMETHYST_BUD);
            assertEquals(net.minecraft.core.Direction.DOWN, grown.getValue(facing));
            assertTrue(grown.getValue(wet));
            assertEquals(BlockDeposition.Exposure.WATER, depositionRules.get("silt_clay_bed").exposure());
            assertEquals(0.5, accumulation.maxTemp());
            var worldEvents = snapshot.rules().stream().filter(r -> r.family() == AtmospherePack.Family.WORLD_EVENT_TO_ATMOSPHERE)
                .collect(java.util.stream.Collectors.toMap(r -> r.id().getPath(), AtmospherePack.Rule::worldEventSource));
            assertEquals(40, worldEvents.size());
            assertNull(worldEvents.get("explosion_smoke").event());
            var spray = worldEvents.get("splash_sea_spray");
            assertEquals("minecraft:splash", spray.event().location().toString());
            assertEquals(net.minecraft.world.level.Level.END, worldEvents.get("teleport_chorus_musk").dimension());
            assertEquals(net.minecraft.world.level.block.Blocks.RED_SAND, worldEvents.get("hit_ground_red_ochre").nearBlock());
            var deaths = snapshot.rules().stream().filter(r -> r.family() == AtmospherePack.Family.ENTITY_DEATH_TO_ATMOSPHERE)
                .collect(java.util.stream.Collectors.toMap(r -> r.id().getPath(), AtmospherePack.Rule::deathSource));
            assertEquals(56, deaths.size());
            assertTrue(deaths.get("zombie_fog").matches(null, false));
            assertFalse(deaths.get("elder_guardian_reef_mist").matches(null, false));
            assertTrue(deaths.get("elder_guardian_reef_mist").matches(null, true));
            assertEquals(net.minecraft.tags.DamageTypeTags.IS_FIRE, deaths.get("zombie_smoke").tag());
            assertEquals(net.minecraft.world.damagesource.DamageTypes.DROWN, deaths.get("snow_golem_drip_spray").type());
            var living = snapshot.rules().stream().filter(r -> r.family() == AtmospherePack.Family.LIVING_ENTITY_TO_ATMOSPHERE)
                .collect(java.util.stream.Collectors.toMap(r -> r.id().getPath(), AtmospherePack.Rule::livingSource));
            assertEquals(49, living.size());
            var nectar = living.get("bee_orchard_bloom");
            assertEquals(LivingSource.Trait.CARRYING_NECTAR, nectar.trait());
            assertEquals(LivingSource.Medium.AIR, nectar.medium());
            assertTrue(nectar.atEyes());
            assertTrue(nectar.motion("travelling", 0, .1, 0, false));
            assertFalse(nectar.motion("moving", 0, .1, 0, false));
            assertFalse(nectar.motion("travelling", 0, .001, 0, false));
            assertEquals(LivingSource.Medium.ANY, living.get("creeper_exhaust").medium());
            var effects = snapshot.rules().stream().filter(r -> r.family() == AtmospherePack.Family.ATMOSPHERE_TO_EFFECT_ENTITY)
                .collect(java.util.stream.Collectors.toMap(r -> r.id().getPath(), AtmospherePack.Rule::exposure));
            assertEquals(49, effects.size());
            var reef = effects.get("reef_breath");
            assertTrue(reef.accepts(net.minecraft.world.entity.EntityType.PLAYER));
            assertFalse(reef.accepts(net.minecraft.world.entity.EntityType.COD));
            assertEquals(AtmosphereExposure.Activity.EYES_IN_WATER, reef.activity());
            assertFalse(effects.get("glacier_chill").accepts(net.minecraft.world.entity.EntityType.STRAY));
            var cell = new net.minecraft.world.phys.AABB(0, 0, 0, 4, 4, 4);
            var eyes = new net.minecraft.world.phys.Vec3(2, 4, 2);
            var feet = new net.minecraft.world.phys.Vec3(2, 3, 2);
            var body = new net.minecraft.world.phys.AABB(1, 3, 1, 3, 5, 3);
            assertFalse(effects.get("clear_sight").touches(cell,eyes,feet,body));
            assertTrue(effects.get("slime_spring").touches(cell,eyes,feet,body));
            assertTrue(effects.get("gate_outline").touches(cell,eyes,feet,body));
            var spawnRules = snapshot.rules().stream()
                .filter(r -> r.family() == AtmospherePack.Family.ATMOSPHERE_TO_SPAWN_ENTITY)
                .collect(java.util.stream.Collectors.toMap(r -> r.id().getPath(), AtmospherePack.Rule::spawn));
            assertEquals(40, spawnRules.size());
            assertTrue(spawnRules.values().stream().allMatch(r -> r.nearbyLimit() > 0));
            assertEquals(AtmosphereSpawn.Site.WATER, spawnRules.get("reef_fish").site());
            assertEquals(AtmosphereSpawn.Site.LAVA_SURFACE, spawnRules.get("nether_fog_strider").site());
            assertEquals(1, spawnRules.get("smoke_ghast").nearbyLimit());
            var overnight = AtmosphereSpawn.parse(JsonParser.parseString(
                "{\"start_day_tick\":18000,\"end_day_tick\":3000}").getAsJsonObject());
            assertTrue(overnight.timeMatches(24000));
            assertTrue(overnight.timeMatches(18000));
            assertFalse(overnight.timeMatches(6000));
            var ash = snapshot.rules().stream().filter(r -> r.id().getPath().equals("smoke_ash_layer"))
                .findFirst().orElseThrow();
            assertEquals("dynamicatmosphere:ash_layer", ash.target().toString());
            assertEquals(AtmospherePack.Family.ATMOSPHERE_TO_BLOCK, ash.family());
            assertEquals(12, ash.cost());
            var cold = snapshot.rules().stream().filter(r -> r.id().getPath().equals("cold_water")).findFirst().orElseThrow();
            var flow = snapshot.rules().stream().filter(r -> r.trigger().equals("fluid_flow")).findFirst().orElseThrow();
            assertEquals(1, flow.exchange().units());
            assertEquals(.005, flow.chance());
            assertEquals(1, flow.amount());
            var feeds = snapshot.rules().stream().filter(r -> r.family() == AtmospherePack.Family.BLOCK_TO_CLOUD_ATMOSPHERE).toList();
            assertEquals(3, feeds.size());
            for (var feed : feeds) {
                assertTrue(feed.exchange().drainsWholeBlock());
                for (int stored = 1; stored <= 8; stored++) {
                    var water = net.minecraft.world.level.block.Blocks.WATER;
                    var state = FluidExchange.change(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), water, stored);
                    int removed = feed.exchange().unitsToRemove(state);
                    assertEquals(stored, removed);
                    assertTrue(FluidExchange.change(state, water, -removed).isAir());
                }
                assertTrue(snapshot.clouds().stream().anyMatch(c -> c.id().equals(feed.cloudLayer()) && c.material().equals(feed.material())));
            }
            assertEquals(-2, WorldgenCloud.columnCenter(-1));
            assertEquals(-14, WorldgenCloud.columnCenter(-16));
            assertEquals(18, WorldgenCloud.columnCenter(16));
            var warm = snapshot.rules().stream().filter(r -> r.id().getPath().equals("warm_water")).findFirst().orElseThrow();
            assertEquals(10,cold.interval());
            assertEquals(2,warm.interval());
            var vapor = snapshot.materials().get("dynamicatmosphere:vapor");
            assertEquals(128, AtmospherePack.restingHeight(256,vapor.heights(),0.45,-64,319));
            assertEquals(256, AtmospherePack.restingHeight(256,vapor.heights(),0.5,-64,319));
            assertEquals(288, AtmospherePack.restingHeight(256,vapor.heights(),0.8,-64,319));
            assertEquals(127, AtmospherePack.restingHeight(120,vapor.heights(),0.95,0,127));
            for (var material : snapshot.materials().values())
                assertTrue(material.heights().getLast().offsetBlocks() > material.heights().getFirst().offsetBlocks());
            assertEquals(1,cold.exchange().units());
            assertEquals(cold.cost(),warm.amount());
            var chance = cold.exchange().condensation();
            assertEquals(.5, chance.rainThreshold());
            assertTrue(chance.probability(.69,.5,82,.5) >= chance.rainThreshold());
            assertTrue(chance.probability(.30,.5,82,.5) < chance.rainThreshold());
            double baseline = chance.probability(.5,.5,0,.5);
            assertEquals(.22,baseline,1e-9);
            assertTrue(chance.probability(.2,1.0,0,.1) > 0);
            assertTrue(chance.probability(.3,.5,0,.5) < baseline);
            assertTrue(chance.probability(.5,.7,0,.5) < baseline);
            assertTrue(chance.probability(.5,.5,64,.5) > baseline);
            assertTrue(chance.probability(.5,.5,0,.8) > baseline);
            assertTrue(chance.probability(.9,.1,150,.8) < 1);
            assertNull(warm.exchange().condensation());
            assertEquals(0.95,warm.exchange().temperature(0.70,6000),1e-9);
            assertEquals(0.45,cold.exchange().temperature(0.70,18000),1e-9);
            assertEquals(1.75,cold.exchange().temperature(2.0,18000),1e-9);
            assertEquals(0.70,cold.exchange().temperature(0.70,24000),1e-9);

            // Normal, deep and warm vanilla oceans have a base climate temperature of 0.5.
            var evaporation = warm.exchange();
            int eligibleOceanTicks = 0;
            for (long tick = 0; tick < 24000; tick++) {
                if (evaporation.acceptsTemperature(evaporation.temperature(0.5,tick))) eligibleOceanTicks++;
            }
            assertTrue(eligibleOceanTicks > 6000 && eligibleOceanTicks < 12000);
            assertTrue(evaporation.acceptsTemperature(evaporation.temperature(0.5,6000)));
            assertFalse(evaporation.acceptsTemperature(evaporation.temperature(0.5,18000)));
            assertFalse(evaporation.acceptsTemperature(evaporation.temperature(0.0,6000)));

            var water = net.minecraft.world.level.block.Blocks.WATER;
            var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
            var liquid = air;
            for (int units = 1; units <= 8; units++) {
                liquid = FluidExchange.change(liquid,water,1);
                assertEquals(units,liquid.getFluidState().getAmount());
            }
            assertNull(FluidExchange.change(liquid,water,1));
            for (int units = 7; units >= 1; units--) {
                liquid = FluidExchange.change(liquid,water,-1);
                assertEquals(units,liquid.getFluidState().getAmount());
            }
            assertTrue(FluidExchange.change(liquid,water,-1).isAir());
            assertNull(FluidExchange.change(air,water,-1));
            assertNull(FluidExchange.change(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),water,1));
            var zombie = snapshot.spawns().get(net.minecraft.resources.ResourceLocation.withDefaultNamespace("zombie"));
            assertNotNull(zombie);
            assertEquals(0,zombie.rate(id -> 0.5));
            assertEquals(1,zombie.rate(id -> 0.51));
        }
    }

    @Test void everyShippedMaterialStatesItsCohesion() throws Exception {
        var expected = new TreeMap<String, Integer>();
        Map.ofEntries(
            Map.entry(0, "cave_breath end_haze exhaust gateway_afterglow nether_fog nether_gas obsidian_powder "
                + "thermal_steam vapor void_frost void_gas"),
            Map.entry(1, "conifer_haze forest_haze meadow_haze smoke"),
            Map.entry(2, "drip_spray frost_hollow glacial_breath reef_mist saltpan_haze sea_spray snow_haze"),
            Map.entry(4, "bog_gas cave_mist"),
            Map.entry(8, "basalt_fume brimstone chorus_musk cinder_haze mangrove_tannin peat_mist"),
            Map.entry(12, "grave_wisp soul_mist"),
            Map.entry(16, "avalanche_powder dandelion_down emberfall ice_crystals zombie_fog"),
            Map.entry(24, "canyon_grit chalk_dust copper_dust gypsum_dust loess red_ochre"),
            Map.entry(32, "amethyst_haze ash basement_dust cherry_pollen chorus_pollen coal_dust crimson_spores "
                + "crystal_bloom drowned_silt dust kelp_bloom lush_spores orchard_bloom pine_pollen pollen "
                + "reed_pollen sculk_motes spores twisting_spores vault_dust warped_spores"),
            Map.entry(48, "glow_gas glowstone_gas"),
            Map.entry(64, "slime slime_block_gas")
        ).forEach((units, names) -> {
            for (String name : names.split(" ")) expected.put(name, units);
        });
        var stated = new TreeMap<String, Integer>();
        var folder = java.nio.file.Path.of(Objects.requireNonNull(getClass().getResource(
            "/data/dynamicatmosphere/atmosphere/materials/vapor.json")).toURI()).getParent();
        try (var files = java.nio.file.Files.list(folder)) {
            for (var file : files.toList()) {
                var json = JsonParser.parseString(java.nio.file.Files.readString(file)).getAsJsonObject();
                String name = file.getFileName().toString().replace(".json", "");
                assertTrue(json.has("cohesion_units"), name);
                if (name.endsWith("_essence")) assertEquals(32, json.get("cohesion_units").getAsInt(), name);
                else stated.put(name, json.get("cohesion_units").getAsInt());
            }
        }
        assertEquals(expected, stated);
    }

    @Test void cohesionStaysWithinOneFullCellAndDefaultsToNone() {
        var material = JsonParser.parseString("{}").getAsJsonObject();
        assertEquals(0, AtmospherePack.cohesion(material));
        for (int units : List.of(0, 32, 512)) {
            material.addProperty("cohesion_units", units);
            assertEquals(units, AtmospherePack.cohesion(material));
        }
        for (Number units : List.<Number>of(-1, 513, 1.5)) {
            material.addProperty("cohesion_units", units);
            assertThrows(RuntimeException.class, () -> AtmospherePack.cohesion(material));
        }
        assertEquals(0, new AtmospherePack.Snapshot(Map.of(), List.of(), Map.of()).cohesion("sickos:unknown"));
    }

    @Test void onlyALayerCanPayForAPaidOnlyMaterial(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var folder = java.nio.file.Files.createDirectories(root.resolve("data/test/atmosphere"));
        java.nio.file.Files.createDirectories(folder.resolve("materials"));
        String lamp = "\"block\":\"minecraft:glowstone\"", ongoing = "{\"on\":\"ongoing\",\"placement\":\"at_block\",\"amount\":64," + lamp;
        var sources = new LinkedHashMap<String, String>();
        sources.put("block_to_atmosphere/ongoing", ongoing);
        sources.put("block_to_atmosphere/removed", "{\"on\":\"removed\"," + lamp);
        sources.put("worldgen_block_to_atmosphere/seed", "{" + lamp);
        sources.put("living_entity_to_atmosphere/moving", "{\"entity\":\"minecraft:slime\"");
        sources.put("entity_death_to_atmosphere/death", "{\"entity\":\"minecraft:slime\"");
        sources.put("world_event_to_atmosphere/explosion", "{\"on\":\"explosion\"");
        for (boolean paidOnly : new boolean[] {false, true}) {
            java.nio.file.Files.writeString(folder.resolve("materials/gas.json"), "{\"color\":\"#FFFFFF\",\"paid_only\":" + paidOnly + "}");
            assertDoesNotThrow(() -> load(root, folder, "block_to_atmosphere/paid", ongoing + ",\"takes_layer\":true"));
            // What items are made of has to have been a block, too.
            org.junit.jupiter.api.function.Executable item = () -> load(root, folder, "atmosphere_to_item/item",
                "{\"item\":\"minecraft:slime_block\",\"cost_per_item\":320");
            if (paidOnly) assertDoesNotThrow(item);
            else assertTrue(assertThrows(IllegalArgumentException.class, item).getMessage().contains("paid_only"));
            // Air is a registered item, but a drop of it would take gas for nothing.
            if (paidOnly) assertTrue(assertThrows(IllegalArgumentException.class, () -> load(root, folder, "atmosphere_to_item/item",
                "{\"item\":\"minecraft:air\",\"cost_per_item\":320")).getCause().getMessage().contains("Air"));
            for (var source : sources.entrySet()) {
                if (!paidOnly) assertDoesNotThrow(() -> load(root, folder, source.getKey(), source.getValue()), source.getKey());
                else assertTrue(assertThrows(IllegalArgumentException.class, () -> load(root, folder, source.getKey(), source.getValue()),
                    source.getKey()).getMessage().contains("paid_only"), source.getKey());
            }
        }
    }

    /** Loads a pack of one material and this one source of it. */
    private static AtmospherePack.Snapshot load(java.nio.file.Path root, java.nio.file.Path folder, String name, String fields) throws Exception {
        var file = folder.resolve(name + ".json");
        java.nio.file.Files.createDirectories(file.getParent());
        java.nio.file.Files.writeString(file, fields + ",\"material\":\"test:gas\"}");
        var pack = new net.minecraft.server.packs.PathPackResources(new net.minecraft.server.packs.PackLocationInfo("test",
            net.minecraft.network.chat.Component.literal("Test"), net.minecraft.server.packs.repository.PackSource.DEFAULT, Optional.empty()), root);
        try (var manager = new net.minecraft.server.packs.resources.MultiPackResourceManager(
                net.minecraft.server.packs.PackType.SERVER_DATA, List.of(pack))) {
            return new AtmospherePack(null).prepare(manager, net.minecraft.util.profiling.InactiveProfiler.INSTANCE);
        } finally {
            java.nio.file.Files.delete(file);
        }
    }

    /** Glowstone Gas and Slime Block Gas must stay able to become the layers they came from. */
    @Test void aPaidOnlyMaterialNeverTurnsIntoAnEssenceNorIsMadeAsOne(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var folder = java.nio.file.Files.createDirectories(root.resolve("data/test/atmosphere"));
        java.nio.file.Files.createDirectories(folder.resolve("materials"));
        var graph = java.nio.file.Files.createDirectories(root.resolve("data/dynamicatmosphere/atmosphere/color_graph"));
        java.nio.file.Files.writeString(graph.resolve("dyes.json"), "{\"essences\":{\"red\":\"test:dye\"},\"links\":[]}");
        for (var paid : List.of("neither", "gas", "dye")) {
            for (var name : List.of("gas", "dye")) java.nio.file.Files.writeString(folder.resolve("materials/" + name + ".json"),
                "{\"color\":\"#FFFFFF\",\"paid_only\":" + name.equals(paid) + "}");
            org.junit.jupiter.api.function.Executable powder = () -> load(root, folder, "atmosphere_to_essence/powder",
                "{\"essence\":\"test:dye\",\"cost_on_success\":8");
            if (paid.equals("neither")) assertDoesNotThrow(powder);
            else assertTrue(assertThrows(IllegalArgumentException.class, powder, paid).getMessage().contains("paid_only"), paid);
        }
    }

    @Test void heightBandsAreOptionalAndRejectInvalidRanges() {
        var empty = JsonParser.parseString("{}").getAsJsonObject();
        assertEquals(64, AtmospherePack.restingHeight(64,AtmospherePack.heightBands(empty),1,-64,319));
        for (String rows : List.of("[]","[{}]","[{\"below_temperature\":0.5,\"offset_blocks\":0}]",
                "[{\"offset_blocks\":2},{\"offset_blocks\":3}]",
                "[{\"below_temperature\":0.5,\"offset_blocks\":3},{\"offset_blocks\":1}]")) {
            var json = JsonParser.parseString("{\"temperature_heights\":"+rows+"}").getAsJsonObject();
            assertThrows(IllegalArgumentException.class,() -> AtmospherePack.heightBands(json));
        }
    }

    @Test void customIdsRoundTripWithoutDependingOnRegistryOrder() {
        var material = AtmosphereMaterial.fromId("sickos:vapor");
        assertEquals("sickos:vapor", material.key());
        assertEquals(material, AtmosphereMaterial.fromId(material.key()));
        assertNotEquals(material, AtmosphereMaterial.fromId("dynamicatmosphere:vapor"));
        assertSame(AtmosphereMaterial.DUST, AtmosphereMaterial.fromId("dynamicatmosphere:dust"));
        assertSame(AtmosphereMaterial.DUST, AtmosphereMaterial.fromId("dust"));
    }

    @Test void intervalsRejectFractionsAndZero() {
        for (String value : List.of("0","-7","2.5","2147483648")) {
            var json=JsonParser.parseString("{\"ticks\":"+value+"}").getAsJsonObject();
            assertThrows(RuntimeException.class, () -> AtmospherePack.integer(json,"ticks",200,1,Integer.MAX_VALUE));
        }
        var empty=JsonParser.parseString("{}").getAsJsonObject();
        assertEquals(200,AtmospherePack.integer(empty,"ticks",200,1,Integer.MAX_VALUE));
    }

    @Test void reloadSeedsExistingCellsAndTracksRemovalAndReuse() {
        var grid=new AtmosphereGrid<String>(t -> t+20);
        var key=new AtmosphereGrid.CellKey<>("overworld",1,2,3);
        grid.emit(key,10,0);
        var changes=new ArrayList<Boolean>();
        grid.observeMembership((k,added) -> { assertEquals(key,k); changes.add(added); });
        grid.emit(key,5,1);
        grid.remove(key);
        grid.emit(key,10,2);
        grid.clear();
        assertEquals(List.of(true,false,true,false),changes);
    }

    /** Rules that move color wait apart, so the older rules' list, and with it their turns, is as if they weren't there. */
    private static void assertOlderRulesKeepTheirTurns(AtmospherePack.Snapshot snapshot) {
        var color = Set.of(AtmospherePack.Family.ATMOSPHERE_TO_ESSENCE, AtmospherePack.Family.ESSENCE_TO_FLOWER,
            AtmospherePack.Family.ATMOSPHERE_TO_WOOL);
        var older = new AtmosphereRuleRunner(null);
        older.configure(new AtmospherePack.Snapshot(snapshot.materials(),
            snapshot.rules().stream().filter(r -> !color.contains(r.family())).toList(), snapshot.spawns()), 0);
        var all = new AtmosphereRuleRunner(null);
        all.configure(snapshot, 0);
        assertFalse(all.scheduledRules().isEmpty());
        assertEquals(older.scheduledRules(), all.scheduledRules());
        assertEquals(List.of(), older.scheduledColorRules());
        assertEquals(snapshot.rules().stream().filter(r -> color.contains(r.family())).map(AtmospherePack.Rule::id).toList(),
            all.scheduledColorRules());
        assertEquals(128, AtmosphereRuleRunner.CHECKS_PER_TICK);
    }

    private static AtmospherePack.WorldgenRule silt(AtmospherePack.Snapshot snapshot) {
        return snapshot.worldgen().stream().filter(r -> r.material().equals("dynamicatmosphere:drowned_silt") && r.blocks().contains(net.minecraft.resources.ResourceLocation.withDefaultNamespace("mossy_stone_bricks")))
            .findFirst().orElseThrow();
    }

    /**
     * Every natural Nether ground and organic block has an explicit ambient source, Nether-only by
     * biome tag so the Nether Depths overlay counts, and every basalt variant stays inert.
     */
    private static void assertNetherCoverage(AtmospherePack.Snapshot snapshot) {
        var nether = net.minecraft.tags.BiomeTags.IS_NETHER;
        var expected = new LinkedHashMap<String, String>();
        for (var b : List.of("crimson_fungus","crimson_roots","weeping_vines","weeping_vines_plant","nether_wart",
                "crimson_nylium","crimson_stem","crimson_hyphae","nether_wart_block")) expected.put(b, "crimson_spores");
        for (var b : List.of("warped_fungus","warped_roots","warped_nylium","warped_stem","warped_hyphae","warped_wart_block"))
            expected.put(b, "warped_spores");
        for (var b : List.of("twisting_vines","twisting_vines_plant","nether_sprouts")) expected.put(b, "twisting_spores");
        for (var b : List.of("soul_sand","soul_soil")) expected.put(b, "soul_mist");
        for (var b : List.of("blackstone","gilded_blackstone","gravel")) expected.put(b, "basalt_fume");
        for (var b : List.of("nether_quartz_ore","nether_gold_ore","ancient_debris")) expected.put(b, "brimstone");
        expected.put("magma_block", "emberfall");
        expected.put("shroomlight", "glow_gas");
        expected.put("bone_block", "chalk_dust");
        expected.forEach((id, material) -> {
            var state = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .get(net.minecraft.resources.ResourceLocation.withDefaultNamespace(id)).defaultBlockState();
            var rules = snapshot.recurring().stream().filter(r -> r.matches(state)).toList();
            assertEquals(1, rules.size(), id);
            var rule = rules.getFirst();
            assertEquals("dynamicatmosphere:" + material, rule.material(), id);
            assertEquals(nether, rule.biome(), id);
            assertTrue(rule.maxFullness() < .4, id);
            int limit = (int) Math.floor(rule.maxFullness() * AtmosphereGrid.MAX_AMOUNT);
            assertEquals(3, rule.capped(3, 0, AtmosphereGrid.MAX_AMOUNT), id);
            assertEquals(1, rule.capped(3, limit - 1, AtmosphereGrid.MAX_AMOUNT), id);
            assertEquals(0, rule.capped(3, limit, AtmosphereGrid.MAX_AMOUNT), id);
            assertEquals(300, rule.interval(), id);
        });
        var floor = snapshot.recurring().stream()
            .filter(r -> r.matches(net.minecraft.world.level.block.Blocks.CRIMSON_NYLIUM.defaultBlockState())).findFirst().orElseThrow();
        assertTrue(floor.exposedAbove());
        assertTrue(floor.above());
        for (var basalt : List.of(net.minecraft.world.level.block.Blocks.BASALT,
                net.minecraft.world.level.block.Blocks.POLISHED_BASALT, net.minecraft.world.level.block.Blocks.SMOOTH_BASALT))
            assertTrue(snapshot.recurring().stream().noneMatch(r -> r.matches(basalt.defaultBlockState())), basalt.toString());
        assertTrue(snapshot.recurring().stream().filter(r -> r.biome() == null)
            .noneMatch(r -> r.material().equals("dynamicatmosphere:twisting_spores")));
        assertLayeredNetherFloors(snapshot);
        var removed = snapshot.rules().stream().filter(r -> r.id().getPath().equals("twisting_vines_removed_twisting_spores"))
            .findFirst().orElseThrow();
        assertEquals("dynamicatmosphere:twisting_spores", removed.material());
    }
    /**
     * Layered Block Generation swaps natural Nether floors for Layered Blocks variants. Each colored
     * floor family gets one matching rule over its own optional tag, only for floor-anchored layers,
     * with the same Nether biome gate, exposure and cap as the full-block rule. The tags list exact
     * ids (never a registry-wide match), all optional so the pack loads without Layered Blocks, and
     * never name basalt.
     */
    private static void assertLayeredNetherFloors(AtmospherePack.Snapshot snapshot) {
        var expected = new LinkedHashMap<String, List<String>>();
        expected.put("soul", List.of("dynamicterrain:layered_soul_sand", "dynamicterrain:layered_soul_soil"));
        expected.put("ashen", List.of("dynamicterrain:layered_blackstone", "dynamicterrain:layered_gravel"));
        expected.put("magma", List.of("dynamicterrain:layered_magma_block"));
        var full = Map.of("soul", net.minecraft.world.level.block.Blocks.SOUL_SAND,
            "ashen", net.minecraft.world.level.block.Blocks.BLACKSTONE,
            "magma", net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
        expected.forEach((family, ids) -> {
            var tag = net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK,
                net.minecraft.resources.ResourceLocation.parse("dynamicatmosphere:layered_nether_" + family + "_floor"));
            var rules = snapshot.recurring().stream().filter(r -> r.tags().contains(tag)).toList();
            assertEquals(1, rules.size(), family);
            var layered = rules.getFirst();
            var vanilla = snapshot.recurring().stream()
                .filter(r -> r.matches(full.get(family).defaultBlockState())).findFirst().orElseThrow();
            assertEquals(List.of(tag), layered.tags(), family);
            assertTrue(layered.blocks().isEmpty(), family);
            assertEquals(Map.of("anchor", Set.of("floor")), layered.state(), family);
            assertEquals(vanilla.material(), layered.material(), family);
            assertEquals(net.minecraft.tags.BiomeTags.IS_NETHER, layered.biome(), family);
            assertTrue(layered.above() && layered.exposedAbove(), family);
            assertEquals(vanilla.maxFullness(), layered.maxFullness(), family);
            assertEquals(vanilla.chance(), layered.chance(), family);
            assertEquals(vanilla.amount(), layered.amount(), family);
            assertEquals(300, layered.interval(), family);
            var path = "/data/dynamicatmosphere/tags/block/layered_nether_" + family + "_floor.json";
            try (var in = AtmospherePackTest.class.getResourceAsStream(path)) {
                assertNotNull(in, path);
                var json = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in,
                    java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                var ids2 = new java.util.ArrayList<String>();
                for (var v : json.getAsJsonArray("values")) {
                    var entry = v.getAsJsonObject();
                    assertFalse(entry.get("required").getAsBoolean(), path);
                    ids2.add(entry.get("id").getAsString());
                }
                assertEquals(ids, ids2, path);
                assertTrue(ids2.stream().noneMatch(id -> id.contains("basalt")), path);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }
}
