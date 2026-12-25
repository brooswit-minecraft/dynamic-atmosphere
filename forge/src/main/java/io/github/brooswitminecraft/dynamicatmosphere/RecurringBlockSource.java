package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

record RecurringBlockSource(String material, Set<Block> blocks, List<TagKey<Block>> tags,
                            Map<String, Set<String>> state, String multiplier, boolean above,
                            int interval, double chance, double amount, Kinetics kinetics,
                            TagKey<Biome> biome, boolean exposedAbove, double maxFullness,
                            boolean takesLayer, boolean oncePerPlant, SourceChange change) {
    RecurringBlockSource(String material, Set<Block> blocks, List<TagKey<Block>> tags, Map<String, Set<String>> state,
                         String multiplier, boolean above, int interval, double chance, double amount, Kinetics kinetics,
                         TagKey<Biome> biome, boolean exposedAbove, double maxFullness, boolean takesLayer, boolean oncePerPlant) {
        this(material, blocks, tags, state, multiplier, above, interval, chance, amount, kinetics, biome, exposedAbove, maxFullness, takesLayer, oncePerPlant, null);
    }

    RecurringBlockSource(String material, Set<Block> blocks, List<TagKey<Block>> tags, Map<String, Set<String>> state,
                         String multiplier, boolean above, int interval, double chance, double amount, Kinetics kinetics,
                         TagKey<Biome> biome, boolean exposedAbove, double maxFullness, boolean takesLayer) {
        this(material, blocks, tags, state, multiplier, above, interval, chance, amount, kinetics, biome, exposedAbove, maxFullness, takesLayer, false);
    }

    record Point(double load, double amount) {}
    record Kinetics(double minRpm, List<Point> curve) {
        double yield(float rpm, float stress, float capacity) {
            if (!Float.isFinite(rpm) || rpm == 0 || Math.abs(rpm) < minRpm) return 0;
            double load = Float.isFinite(stress) && Float.isFinite(capacity) && capacity > 0
                ? Math.clamp((double) stress / capacity, 0, 1) : 0;
            Point previous = curve.getFirst();
            for (int i = 1; i < curve.size(); i++) {
                Point next = curve.get(i);
                if (load <= next.load()) {
                    double t = (load - previous.load()) / (next.load() - previous.load());
                    return previous.amount() + t * (next.amount() - previous.amount());
                }
                previous = next;
            }
            return previous.amount();
        }
    }

    static RecurringBlockSource parse(JsonObject json) {
        var blocks = new HashSet<Block>();
        var tags = new ArrayList<TagKey<Block>>();
        var selectors = new ArrayList<String>();
        if (json.has("block")) selectors.add(GsonHelper.getAsString(json, "block"));
        if (json.has("blocks")) for (var v : json.getAsJsonArray("blocks")) selectors.add(v.getAsString());
        if (selectors.isEmpty()) throw new IllegalArgumentException("Missing block or blocks");
        for (String selector : selectors) {
            if (selector.startsWith("#")) tags.add(TagKey.create(Registries.BLOCK, ResourceLocation.parse(selector.substring(1))));
            else {
                var id = ResourceLocation.parse(selector);
                if (!BuiltInRegistries.BLOCK.containsKey(id)) throw new IllegalArgumentException("Unknown source block " + id);
                blocks.add(BuiltInRegistries.BLOCK.get(id));
            }
        }
        var filters = new HashMap<String, Set<String>>();
        if (json.has("state")) for (var e : json.getAsJsonObject("state").entrySet()) {
            var values = new HashSet<String>();
            if (e.getValue().isJsonArray()) for (var v : e.getValue().getAsJsonArray()) values.add(v.getAsString());
            else values.add(e.getValue().getAsString());
            if (values.isEmpty()) throw new IllegalArgumentException("Empty state filter: " + e.getKey());
            filters.put(e.getKey(), Set.copyOf(values));
        }
        Kinetics kinetics = null;
        if (GsonHelper.getAsString(json, "on").equals("create_rotation")) {
            var curve = new ArrayList<Point>();
            for (var v : GsonHelper.getAsJsonArray(json, "stress_curve")) {
                var p = v.getAsJsonObject();
                if (!p.has("load") || !p.has("amount")) throw new IllegalArgumentException("Each stress point needs load and amount");
                double load = AtmospherePack.decimal(p,"load",0,0,1);
                if (!curve.isEmpty() && curve.getLast().load() >= load) throw new IllegalArgumentException("Stress loads must increase");
                curve.add(new Point(load, AtmospherePack.decimal(p,"amount",0,0,AtmosphereGrid.MAX_STORED_AMOUNT)));
            }
            if (curve.size() < 2 || curve.getFirst().load() != 0 || curve.getLast().load() != 1)
                throw new IllegalArgumentException("Stress curve must span load 0 to 1");
            kinetics = new Kinetics(AtmospherePack.decimal(json,"min_abs_rpm",0,0,Double.MAX_VALUE),List.copyOf(curve));
        }
        String placement = GsonHelper.getAsString(json,"placement","at_block");
        if (!Set.of("above","at_block").contains(placement)) throw new IllegalArgumentException("Invalid recurring placement");
        boolean takesLayer = GsonHelper.getAsBoolean(json,"takes_layer",false);
        double amount = AtmospherePack.decimal(json,"amount",1,0,AtmosphereGrid.MAX_STORED_AMOUNT);
        if (takesLayer && (kinetics != null || json.has("amount_property") || amount < 1 || amount != Math.rint(amount)))
            throw new IllegalArgumentException("takes_layer needs a whole amount per layer, with no amount_property or stress_curve");
        String material = ResourceLocation.parse(GsonHelper.getAsString(json,"material")).toString();
        SourceChange change = json.has("source_becomes") ? SourceChange.parse(json.getAsJsonObject("source_becomes")) : null;
        if (change != null && (kinetics != null || Set.of("dynamicatmosphere:vapor","dynamicatmosphere:smoke").contains(material)))
            throw new IllegalArgumentException("source_becomes needs an ongoing source of a gas other than vapor and smoke");
        if (change != null && takesLayer) throw new IllegalArgumentException("takes_layer already changes the source block, so source_becomes can't");
        return new RecurringBlockSource(material,
            Set.copyOf(blocks),List.copyOf(tags),Map.copyOf(filters),GsonHelper.getAsString(json,"amount_property",""),
            placement.equals("above"), AtmospherePack.integer(json,"check_interval_ticks",0,1,Integer.MAX_VALUE),
            AtmospherePack.decimal(json,"chance_per_check",1,0,1),
            amount, kinetics,
            biome(json), GsonHelper.getAsBoolean(json,"exposed_above",false),
            AtmospherePack.decimal(json,"max_fullness",1,0,1), takesLayer, change != null || GsonHelper.getAsBoolean(json,"once_per_plant",false), change);
    }

    private static TagKey<Biome> biome(JsonObject json) {
        if (!json.has("biome")) return null;
        String value = GsonHelper.getAsString(json, "biome");
        if (!value.startsWith("#")) throw new IllegalArgumentException("Recurring biome filter must be a #tag");
        return TagKey.create(Registries.BIOME, ResourceLocation.parse(value.substring(1)));
    }

    /**
     * Clamps an emission to the headroom left under this rule's own fill limit, so a cell that
     * starts just below {@code max_fullness} tops up to it and never past it. Without a limit the
     * units pass through unchanged.
     */
    int capped(int units, int amount, int capacity) {
        if (maxFullness >= 1) return units;
        if (capacity <= 0) return 0;
        int limit = (int) Math.floor(maxFullness * capacity);
        return Math.max(0, Math.min(units, limit - amount));
    }

    /** Whether all of {@code units} fits under this rule's fill limit; a layer is never paid out in part. */
    boolean fits(int units, int amount, int capacity) {
        return units > 0 && capacity > 0 && (long) amount + units <= (long) Math.floor(maxFullness * capacity);
    }

    /** Under {@code once_per_plant} the lower half of a two-block plant stands for the whole plant. */
    boolean matches(BlockState block) {
        if (oncePerPlant && FlowerEcology.upperHalf(block)) return false;
        if (!blocks.contains(block.getBlock()) && tags.stream().noneMatch(block::is)) return false;
        for (var e : state.entrySet()) {
            var property = block.getBlock().getStateDefinition().getProperty(e.getKey());
            if (property == null || !e.getValue().contains(value(block, property))) return false;
        }
        return true;
    }

    private static <T extends Comparable<T>> String value(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    int multiplier(BlockState block) {
        if (multiplier.isEmpty()) return 1;
        var p = block.getBlock().getStateDefinition().getProperty(multiplier);
        return p != null && block.getValue(p) instanceof Integer count ? Math.max(0,count) : 0;
    }
}
