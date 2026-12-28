package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.Reader;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** A complete, validated world datapack snapshot. File paths supply stable rule and material IDs. */
final class AtmospherePack extends SimplePreparableReloadListener<AtmospherePack.Snapshot> {
    /** {@code paidOnly} gas can only come from {@code takes_layer} sources, so what it buys was always given up first. */
    record Material(String id, int color, double density, int cohesion, int interval, String home, List<HeightBand> heights, double dailyVariation,
                    double dissipation, boolean paidOnly) {}
    record HeightBand(double belowTemperature, int offsetBlocks) {}

    static int cohesion(JsonObject json) { return integer(json,"cohesion_units",0,0,AtmosphereGrid.MAX_AMOUNT); }

    static List<HeightBand> heightBands(JsonObject json) {
        if (!json.has("temperature_heights")) return List.of();
        var bands = new ArrayList<HeightBand>();
        for (var entry : json.getAsJsonArray("temperature_heights")) {
            var band = entry.getAsJsonObject();
            if (!band.has("offset_blocks")) throw new IllegalArgumentException("Missing offset_blocks");
            double upper = band.has("below_temperature") ? decimal(band,"below_temperature",0,-Double.MAX_VALUE,Double.MAX_VALUE) : Double.POSITIVE_INFINITY;
            int offset = integer(band,"offset_blocks",0,Integer.MIN_VALUE,Integer.MAX_VALUE);
            if (!bands.isEmpty() && (upper <= bands.getLast().belowTemperature() || offset < bands.getLast().offsetBlocks()))
                throw new IllegalArgumentException("Temperature limits must increase and heights cannot decrease");
            bands.add(new HeightBand(upper,offset));
        }
        if (bands.isEmpty() || Double.isFinite(bands.getLast().belowTemperature()))
            throw new IllegalArgumentException("End temperature_heights with an unbounded band");
        return List.copyOf(bands);
    }

    static int restingHeight(int base, List<HeightBand> bands, double temperature, int min, int max) {
        for (var band : bands) if (temperature < band.belowTemperature())
            return Math.clamp((long)base + band.offsetBlocks(),min,max);
        return Math.clamp(base,min,max);
    }

    enum Family {
        ATMOSPHERE_TO_ESSENCE, ESSENCE_TO_FLOWER, ATMOSPHERE_TO_WOOL,
        ATMOSPHERE_TO_BLOCK, BLOCK_TO_ATMOSPHERE, BLOCK_TO_CLOUD_ATMOSPHERE, ATMOSPHERE_TO_SPAWN_ENTITY,
        ATMOSPHERE_TO_EFFECT_ENTITY, LIVING_ENTITY_TO_ATMOSPHERE, ENTITY_DEATH_TO_ATMOSPHERE,
        WORLD_EVENT_TO_ATMOSPHERE, ATMOSPHERE_TO_ITEM
    }
    record Rule(ResourceLocation id, Family family, FlowerEcology flowers, String material, String trigger, ResourceLocation target,
                ResourceLocation match, int interval, int duration, int amplifier, int amount, int cost,
                double threshold, double chance, double capacityCost, int cooldown, FluidExchange exchange, Map<net.minecraft.world.level.block.state.properties.Property<?>, Comparable<?>> state, BlockDeposition deposition, AtmosphereSpawn spawn, AtmosphereExposure exposure, LivingSource livingSource, DeathSource deathSource, WorldEventSource worldEventSource, ResourceLocation cloudLayer, AtmosphereItem item) {
        boolean matchesState(net.minecraft.world.level.block.state.BlockState block) {
            for (var entry : state.entrySet()) {
                if (!entry.getValue().equals(block.getValue(entry.getKey()))) return false;
            }
            return true;
        }
    }
    enum SeedPlacement { SURFACE_AIR, ABOVE_AIR, ADJACENT_AIR, AT_BLOCK, BELOW_AIR, ADJACENT_WATER, CAVE_MOUTH, CAVE_INTERIOR }
    enum NearbyFluid { WATER, LAVA }
    record WorldgenRule(String material, List<ResourceLocation> blocks, int amount, double chance,
                        SeedPlacement placement, ResourceLocation dimension, net.minecraft.tags.TagKey<net.minecraft.world.level.biome.Biome> biomeTag,
                        int minY, int maxY, NearbyFluid nearbyFluid, double maxFullness) {
        static WorldgenRule parse(JsonObject json) {
            var blocks = new LinkedHashSet<ResourceLocation>();
            if (json.has("block")) blocks.add(ResourceLocation.parse(GsonHelper.getAsString(json,"block")));
            if (json.has("blocks")) for (var value : json.getAsJsonArray("blocks"))
                blocks.add(ResourceLocation.parse(value.getAsString()));
            if (blocks.isEmpty()) throw new IllegalArgumentException("Provide block or blocks");
            for (var block : blocks) if (!BuiltInRegistries.BLOCK.containsKey(block))
                throw new IllegalArgumentException("Unknown worldgen source block " + block);
            int min = integer(json,"min_y",Integer.MIN_VALUE,Integer.MIN_VALUE,Integer.MAX_VALUE);
            int max = integer(json,"max_y",Integer.MAX_VALUE,Integer.MIN_VALUE,Integer.MAX_VALUE);
            if (min > max) throw new IllegalArgumentException("Inverted worldgen height range");
            String biome = GsonHelper.getAsString(json, "biome", "");
            if (!biome.isEmpty() && !biome.startsWith("#")) throw new IllegalArgumentException("Expected a biome tag starting with #");
            var biomeTag = biome.isEmpty() ? null : net.minecraft.tags.TagKey.create(
                net.minecraft.core.registries.Registries.BIOME, ResourceLocation.parse(biome.substring(1)));
            return new WorldgenRule(ResourceLocation.parse(GsonHelper.getAsString(json,"material")).toString(),
                List.copyOf(blocks), integer(json,"amount",1,1,AtmosphereGrid.MAX_STORED_AMOUNT),
                decimal(json,"chance_per_check",1,0,1), SeedPlacement.valueOf(
                    GsonHelper.getAsString(json,"placement","above_air").toUpperCase(Locale.ROOT)),
                json.has("dimension") ? ResourceLocation.parse(GsonHelper.getAsString(json,"dimension")) : null, biomeTag, min, max, json.has("nearby_fluid")
                    ? NearbyFluid.valueOf(GsonHelper.getAsString(json, "nearby_fluid").toUpperCase(Locale.ROOT)) : null,
                decimal(json,"max_fullness",Double.MAX_VALUE,0,Double.MAX_VALUE));
        }
    }
    record Snapshot(Map<String, Material> materials, List<Rule> rules, Map<ResourceLocation, NaturalSpawnRule> spawns,
                    List<WorldgenRule> worldgen, List<RecurringBlockSource> recurring, List<WorldgenCloud> clouds,
                    ColorGraph colors) {
        Snapshot(Map<String, Material> materials, List<Rule> rules, Map<ResourceLocation, NaturalSpawnRule> spawns) {
            this(materials, rules, spawns, List.of(), List.of(), List.of(), ColorGraph.EMPTY);
        }

        /** The largest amount of this material that merges whole into a fuller cell; an unknown one never does. */
        int cohesion(String id) {
            var material = materials.get(id);
            return material == null ? 0 : material.cohesion();
        }
    }
    static final ResourceLocation DYES = ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", "dyes");
    static volatile Snapshot current = new Snapshot(Map.of(), List.of(), Map.of());
    private final ForgeAtmospherePrototype runtime;
    AtmospherePack(ForgeAtmospherePrototype runtime) { this.runtime = runtime; }

    @Override protected Snapshot prepare(ResourceManager resources, ProfilerFiller profiler) {
        var materials = new TreeMap<String, Material>();
        var rules = new ArrayList<Rule>();
        var recurring = new ArrayList<RecurringBlockSource>();
        var worldgen = new ArrayList<WorldgenRule>();
        var clouds = new ArrayList<WorldgenCloud>();
        var cloudIds = new HashSet<ResourceLocation>();
        var spawns = new TreeMap<ResourceLocation, NaturalSpawnRule>();
        var colors = ColorGraph.EMPTY;
        var files = new TreeMap<>(resources.listResources("atmosphere", id -> id.getPath().endsWith(".json")));
        for (var entry : files.entrySet()) {
            var file = entry.getKey();
            String[] path = file.getPath().split("/", 3);
            if (path.length != 3) continue;
            var id = ResourceLocation.fromNamespaceAndPath(file.getNamespace(), path[2].substring(0, path[2].length()-5));
            try (Reader reader = entry.getValue().openAsReader()) {
                var json = JsonParser.parseReader(reader).getAsJsonObject();
                if (path[1].equals("materials")) {
                    String home = GsonHelper.getAsString(json, "preferred_height", "dimension_floor");
                    if (!Set.of("dimension_floor", "cloudline", "legacy").contains(home)) Integer.parseInt(home);
                    String color = GsonHelper.getAsString(json, "color");
                    if (!color.equals("fog") && !color.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("expected fog or #RRGGBB");
                    materials.put(id.toString(), new Material(id.toString(), color.equals("fog") ? -1 : Integer.parseInt(color.substring(1),16),
                        decimal(json,"optical_density",1,0.001,128),
                        cohesion(json),
                        optionalInterval(json, "propagation_interval_ticks"), home, heightBands(json),
                        decimal(json,"daily_temperature_variation",0.25,0,Double.MAX_VALUE),
                        dissipation(id.toString(), json), GsonHelper.getAsBoolean(json,"paid_only",false)));
                } else if (path[1].equals("color_graph")) {
                    if (!id.equals(DYES)) throw new IllegalArgumentException("The only color graph is " + DYES);
                    colors = ColorGraph.parse(json);
                } else if (path[1].equals("block_to_atmosphere") && Set.of("ongoing","create_rotation")
                    .contains(GsonHelper.getAsString(json,"on",""))) {
                    if (GsonHelper.getAsBoolean(json, "enabled", true)) recurring.add(RecurringBlockSource.parse(json));
                } else if (path[1].equals("worldgen_block_to_atmosphere")) {
                    if (GsonHelper.getAsBoolean(json, "enabled", true)) worldgen.add(WorldgenRule.parse(json));
                } else if (path[1].equals("worldgen_cloud_to_atmosphere")) {
                    cloudIds.add(id);
                    if (GsonHelper.getAsBoolean(json, "enabled", true)) clouds.add(WorldgenCloud.parse(id, json));
                } else if (path[1].equals("natural_spawn")) {
                    if (GsonHelper.getAsBoolean(json, "enabled", true)) {
                        if (!BuiltInRegistries.ENTITY_TYPE.containsKey(id)) throw new IllegalArgumentException("Unknown entity " + id);
                        spawns.put(id, NaturalSpawnRule.parse(json));
                    }
                } else {
                    Family family = Family.valueOf(path[1].toUpperCase(Locale.ROOT));
                    if (GsonHelper.getAsBoolean(json, "enabled", true) && !lacksOptionalBlock(family, json))
                        rules.add(parseRule(id, family, json));
                }
            } catch (Exception ex) { throw new IllegalArgumentException("Invalid atmospheric definition " + file, ex); }
        }
        if (materials.size() > 4096) throw new IllegalArgumentException("Too many atmospheric materials");
        for (var rule : rules) if (!materials.containsKey(rule.material()))
            throw new IllegalArgumentException(rule.id() + " references missing material " + rule.material());
        for (var rule : worldgen) if (!materials.containsKey(rule.material()))
            throw new IllegalArgumentException("Worldgen rule references missing material " + rule.material());
        for (var rule : rules) if (rule.cloudLayer() != null && !cloudIds.contains(rule.cloudLayer()))
            throw new IllegalArgumentException(rule.id() + " references missing cloud layer " + rule.cloudLayer());
        if (clouds.stream().mapToLong(WorldgenCloud::seedCost).sum() > 2048)
            throw new IllegalArgumentException("Worldgen cloud definitions exceed the per-chunk seeding budget");
        var perBlock = new HashMap<ResourceLocation,Integer>();
        for (var rule : worldgen) for (var block : rule.blocks())
            if (perBlock.merge(block,1,Integer::sum) > 256) throw new IllegalArgumentException("Too many worldgen rules for " + block);
        for (var cloud : clouds) if (!materials.containsKey(cloud.material()))
            throw new IllegalArgumentException("Cloud references missing material " + cloud.material());
        for (var rule : recurring) if (!materials.containsKey(rule.material()))
            throw new IllegalArgumentException("Recurring source references missing material " + rule.material());
        for (var color : colors.colors()) if (!materials.containsKey(colors.essence(color)))
            throw new IllegalArgumentException(color + " references missing material " + colors.essence(color));
        for (var rule : rules) if (rule.flowers() != null && colors.colorOf(rule.material()) == null)
            throw new IllegalArgumentException(rule.id() + " needs an essence, not " + rule.material());
        for (var rule : rules) if (rule.family() == Family.ATMOSPHERE_TO_ESSENCE) {
            PowderToEssence.check(rule.material(), rule.target().toString(), rule.cost(), colors);
            // What a layer paid for has to stay able to become that layer again, and essence is given off for free.
            for (var id : List.of(rule.material(), rule.target().toString())) if (materials.get(id).paidOnly())
                throw new IllegalArgumentException(rule.id() + " uses " + id + ", which is paid_only");
        }
        for (var rule : rules) if (rule.family() == Family.ATMOSPHERE_TO_WOOL && rule.target() != null
            && !colors.colors().contains(rule.target().getPath()))
            throw new IllegalArgumentException(rule.id() + " leads to " + rule.target().getPath() + ", which is no color of the color graph");
        spawns.forEach((id, rule) -> {
            for (var m : rule.modifiers()) if (!materials.containsKey(m.material()))
                throw new IllegalArgumentException(id + " references missing material " + m.material());
        });
        for (var rule : rules) if (GIVES_GAS.contains(rule.family())) refuseFree(materials, rule.material(), rule.id().toString());
        for (var rule : rules) if (rule.item() != null && !materials.get(rule.material()).paidOnly())
            throw new IllegalArgumentException(rule.id() + " makes items of " + rule.material() + ", which is not paid_only: they could come from nothing");
        for (var rule : worldgen) refuseFree(materials, rule.material(), "A worldgen rule");
        for (var cloud : clouds) refuseFree(materials, cloud.material(), cloud.id().toString());
        for (var rule : recurring) if (!rule.takesLayer()) refuseFree(materials, rule.material(), "An ongoing source");
        return new Snapshot(Collections.unmodifiableMap(materials), List.copyOf(rules), Map.copyOf(spawns), List.copyOf(worldgen), List.copyOf(recurring), List.copyOf(clouds), colors);
    }

    private static final Set<Family> GIVES_GAS = EnumSet.of(Family.BLOCK_TO_ATMOSPHERE, Family.BLOCK_TO_CLOUD_ATMOSPHERE,
        Family.LIVING_ENTITY_TO_ATMOSPHERE, Family.ENTITY_DEATH_TO_ATMOSPHERE, Family.WORLD_EVENT_TO_ATMOSPHERE);

    private static void refuseFree(Map<String, Material> materials, String material, String source) {
        if (materials.get(material).paidOnly())
            throw new IllegalArgumentException(source + " gives " + material + " for free, but that material is paid_only");
    }

    private static Rule parseRule(ResourceLocation id, Family family, JsonObject json) {
        String material = ResourceLocation.parse(GsonHelper.getAsString(json,"material")).toString();
        String trigger = GsonHelper.getAsString(json,"on",switch(family) {
            case BLOCK_TO_ATMOSPHERE, BLOCK_TO_CLOUD_ATMOSPHERE -> "sampled";
            case LIVING_ENTITY_TO_ATMOSPHERE -> "tick";
            case ENTITY_DEATH_TO_ATMOSPHERE -> "death";
            case WORLD_EVENT_TO_ATMOSPHERE -> "explosion";
            case ATMOSPHERE_TO_WOOL -> restoresWool(json) ? "recorded" : "cell";
            default -> "cell";
        });
        boolean valid = switch(family) {
            case BLOCK_TO_CLOUD_ATMOSPHERE -> trigger.equals("sampled");
            case BLOCK_TO_ATMOSPHERE -> Set.of("sampled","sampled_volume","sampled_cave","fluid_flow","placed","removed","state_changed").contains(trigger);
            case LIVING_ENTITY_TO_ATMOSPHERE -> Set.of("tick","moving","sprinting","travelling").contains(trigger);
            case ENTITY_DEATH_TO_ATMOSPHERE -> trigger.equals("death");
            case WORLD_EVENT_TO_ATMOSPHERE -> trigger.equals("explosion") || trigger.equals("game_event");
            case ATMOSPHERE_TO_WOOL -> !json.has("on");
            default -> trigger.equals("cell");
        };
        if (!valid) throw new IllegalArgumentException("Unknown trigger " + trigger);
        String field = switch(family) {
            case BLOCK_TO_ATMOSPHERE, BLOCK_TO_CLOUD_ATMOSPHERE, ATMOSPHERE_TO_BLOCK -> "block";
            case LIVING_ENTITY_TO_ATMOSPHERE, ENTITY_DEATH_TO_ATMOSPHERE, ATMOSPHERE_TO_SPAWN_ENTITY -> "entity";
            case ATMOSPHERE_TO_EFFECT_ENTITY -> "effect";
            case ATMOSPHERE_TO_ITEM -> "item";
            case WORLD_EVENT_TO_ATMOSPHERE -> null;
            case ATMOSPHERE_TO_ESSENCE -> "essence";
            case ESSENCE_TO_FLOWER, ATMOSPHERE_TO_WOOL -> null;
        };
        // A wool rule's target is the color it leads to, or null when it leads back to the original color.
        ResourceLocation target = family == Family.ATMOSPHERE_TO_WOOL
            ? restoresWool(json) ? null : ResourceLocation.withDefaultNamespace(GsonHelper.getAsString(json,"toward"))
            : field == null ? null : ResourceLocation.parse(GsonHelper.getAsString(json,field));
        ResourceLocation match = family == Family.ATMOSPHERE_TO_BLOCK
            ? ResourceLocation.parse(GsonHelper.getAsString(json,"replace","minecraft:air")) : null;
        if (field != null) {
            boolean known = switch(field) {
                case "essence" -> true; // Checked against the color graph once every file is read.
                case "block" -> BuiltInRegistries.BLOCK.containsKey(target) || DynamicAtmosphereRegistry.declaresBlock(target);
                case "entity" -> BuiltInRegistries.ENTITY_TYPE.containsKey(target);
                case "item" -> BuiltInRegistries.ITEM.containsKey(target);
                default -> BuiltInRegistries.MOB_EFFECT.containsKey(target);
            };
            if (!known) throw new IllegalArgumentException("Unknown " + field + " " + target);
        }
        if (match != null && !BuiltInRegistries.BLOCK.containsKey(match))
            throw new IllegalArgumentException("Unknown replacement target " + match);
        var state = new HashMap<net.minecraft.world.level.block.state.properties.Property<?>, Comparable<?>>();
        if (json.has("state")) {
            if (family != Family.BLOCK_TO_ATMOSPHERE && family != Family.BLOCK_TO_CLOUD_ATMOSPHERE) throw new IllegalArgumentException("state requires a block source");
            var definition = BuiltInRegistries.BLOCK.get(target).getStateDefinition();
            for (var entry : GsonHelper.getAsJsonObject(json, "state").entrySet()) {
                var property = definition.getProperty(entry.getKey());
                if (property == null) throw new IllegalArgumentException("Unknown property " + entry.getKey() + " on " + target);
                var value = property.getValue(entry.getValue().getAsString()).orElseThrow(
                    () -> new IllegalArgumentException("Unknown value for " + entry.getKey() + " on " + target));
                state.put(property, value);
            }
        }
        if (trigger.equals("state_changed") && state.isEmpty())
            throw new IllegalArgumentException("state_changed requires a non-empty state filter");
        return new Rule(id,family,family == Family.ESSENCE_TO_FLOWER ? FlowerEcology.parse(json) : null,material,trigger,target,match,optionalInterval(json,"check_interval_ticks"),
            integer(json,"duration_ticks",100,1,Integer.MAX_VALUE),integer(json,"amplifier",0,0,255),
            integer(json,"amount",1,1,AtmosphereGrid.MAX_STORED_AMOUNT),
            family == Family.ATMOSPHERE_TO_ITEM ? AtmosphereItem.price(json, BuiltInRegistries.ITEM.get(target))
                : integer(json,"cost_on_success",0,0,AtmosphereGrid.MAX_STORED_AMOUNT),
            decimal(json,"min_fullness",0,0,Double.MAX_VALUE),decimal(json,"chance_per_check",1,0,1),
            decimal(json,"cost_capacity_fraction",0,0,1),
            integer(json,"cooldown_ticks",0,0,Integer.MAX_VALUE), FluidExchange.parse(json,family,trigger,target), Map.copyOf(state),
            family == Family.ATMOSPHERE_TO_BLOCK ? BlockDeposition.parse(json, target, match) : null,
            family == Family.ATMOSPHERE_TO_SPAWN_ENTITY ? AtmosphereSpawn.parse(json) : null,
            family == Family.ATMOSPHERE_TO_EFFECT_ENTITY ? AtmosphereExposure.parse(json) : null,
            family == Family.LIVING_ENTITY_TO_ATMOSPHERE ? LivingSource.parse(json) : null,
            family == Family.ENTITY_DEATH_TO_ATMOSPHERE ? DeathSource.parse(json) : null,
            family == Family.WORLD_EVENT_TO_ATMOSPHERE ? WorldEventSource.parse(json, trigger) : null,
            family == Family.BLOCK_TO_CLOUD_ATMOSPHERE ? ResourceLocation.parse(GsonHelper.getAsString(json,"cloud_layer")) : null,
            family == Family.ATMOSPHERE_TO_ITEM ? AtmosphereItem.parse(json, BuiltInRegistries.ITEM.get(target)) : null);
    }

    /** A block rule marked {@code "required": false} is skipped while its input or output block is missing. */
    private static boolean lacksOptionalBlock(Family family, JsonObject json) {
        if (!json.has("required")) return false;
        if (family != Family.ATMOSPHERE_TO_BLOCK) throw new IllegalArgumentException("required belongs to atmosphere_to_block rules");
        if (GsonHelper.getAsBoolean(json, "required")) return false;
        for (var key : List.of("block", "replace")) {
            var id = ResourceLocation.parse(GsonHelper.getAsString(json, key, "minecraft:air"));
            if (!BuiltInRegistries.BLOCK.containsKey(id) && !DynamicAtmosphereRegistry.declaresBlock(id)) return true;
        }
        return false;
    }

    private static boolean restoresWool(JsonObject json) {
        return GsonHelper.getAsString(json,"toward").equals("original");
    }

    static int integer(JsonObject json,String key,int fallback,int min,int max) {
        if (!json.has(key)) return fallback;
        int number = json.get(key).getAsBigDecimal().intValueExact();
        if (number < min || number > max) throw new IllegalArgumentException(key + " out of bounds");
        return number;
    }
    private static int optionalInterval(JsonObject json,String key) {
        return integer(json,key,0,1,Integer.MAX_VALUE);
    }
    static double decimal(JsonObject json,String key,double fallback,double min,double max) {
        double number = GsonHelper.getAsDouble(json,key,fallback);
        if (!Double.isFinite(number) || number < min || number > max) throw new IllegalArgumentException(key + " out of bounds");
        return number;
    }
    @Override protected void apply(Snapshot snapshot, ResourceManager resources, ProfilerFiller profiler) {
        if (!AtmosphereItem.available() && snapshot.rules().stream().anyMatch(rule -> rule.item() != null))
            com.mojang.logging.LogUtils.getLogger().warn("atmosphere_to_item rules do nothing: they need the mod Dynamic Despawn");
        runtime.installPack(snapshot);
    }
    static int interval(String id,int fallback) {
        var m = current.materials().get(id);
        return m == null || m.interval() == 0 ? fallback : m.interval();
    }
    /** Vapor and smoke move and fade in their own simulation, which doesn't read this field. */
    static double dissipation(String id, JsonObject json) {
        double share = decimal(json,"dissipation_per_check",0,0,1);
        if (share > 0 && Set.of("dynamicatmosphere:vapor", "dynamicatmosphere:smoke").contains(id))
            throw new IllegalArgumentException("dissipation_per_check doesn't work for vapor and smoke: the server config sets how they fade");
        return share;
    }
    static double dissipation(String id) {
        var material = current.materials().get(id);
        return material == null ? 0 : material.dissipation();
    }
    static int home(String id,int fallback,ServerLevel level, net.minecraft.core.BlockPos pos) {
        var material = current.materials().get(id);
        int y = material == null ? fallback : switch(material.home()) {
            case "legacy" -> fallback;
            case "dimension_floor" -> level.getMinBuildHeight();
            case "cloudline" -> {
                var conf = DynamicAtmosphereServerConfig.snapshot().vapor();
                if (level.dimension() == net.minecraft.world.level.Level.NETHER) yield conf.netherCloudlineHeight();
                if (level.dimension() == net.minecraft.world.level.Level.END) yield level.getMaxBuildHeight()-conf.endCloudlineBlocksBelowTop();
                yield conf.rainCloudHeight();
            }
            default -> Integer.parseInt(material.home());
        };
        if (material == null || material.heights().isEmpty() || pos == null)
            return Math.clamp(y,level.getMinBuildHeight(),level.getMaxBuildHeight()-1);
        return restingHeight(y,material.heights(),LocalTemperature.at(level,pos,material.dailyVariation()),
            level.getMinBuildHeight(),level.getMaxBuildHeight()-1);
    }
    static void sync(OnDatapackSyncEvent event) {
        var payload = new MaterialPalettePayload(current.materials().values().stream()
            .map(m -> new MaterialPalettePayload.Entry(m.id(),m.color(),m.density())).toList(),VaporRain.rules());
        if (event.getPlayer() != null) PacketDistributor.sendToPlayer(event.getPlayer(),payload);
        else for (var player : event.getPlayerList().getPlayers()) PacketDistributor.sendToPlayer(player,payload);
    }
}
