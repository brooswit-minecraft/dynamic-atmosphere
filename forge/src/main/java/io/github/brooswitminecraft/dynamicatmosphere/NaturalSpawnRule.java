package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleSupplier;
import java.util.function.ToDoubleFunction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;

/** One optional rule per entity type. A rate of one keeps the original spawn. */
record NaturalSpawnRule(double base, double maximum, ResourceLocation dimension,
                        boolean exposedOnly, List<Modifier> modifiers) {
    record Modifier(String material, double adjustment, double above, boolean scale) {}

    static NaturalSpawnRule parse(JsonObject json) {
        var modifiers = new ArrayList<Modifier>();
        if (json.has("modifiers")) for (var entry : json.getAsJsonArray("modifiers")) {
            var m = entry.getAsJsonObject();
            var material = ResourceLocation.parse(GsonHelper.getAsString(m, "material"));
            double adjustment = finite(GsonHelper.getAsDouble(m, "adjustment"));
            double above = finite(GsonHelper.getAsDouble(m, "above_fullness", 0));
            if (above < 0) throw new IllegalArgumentException("above_fullness must be nonnegative");
            modifiers.add(new Modifier(material.toString(), adjustment, above,
                GsonHelper.getAsBoolean(m, "scale_with_fullness", true)));
        }
        double base = finite(GsonHelper.getAsDouble(json, "base_rate", 1));
        double maximum = finite(GsonHelper.getAsDouble(json, "max_rate", Integer.MAX_VALUE));
        if (base < 0 || maximum < 0 || maximum > Integer.MAX_VALUE)
            throw new IllegalArgumentException("Invalid natural spawn rate");
        ResourceLocation dimension = json.has("dimension")
            ? ResourceLocation.parse(GsonHelper.getAsString(json, "dimension")) : null;
        return new NaturalSpawnRule(base, maximum, dimension,
            GsonHelper.getAsBoolean(json, "exposed_only", false), List.copyOf(modifiers));
    }

    private static double finite(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Expected finite spawn rate");
        return value;
    }

    double rate(ToDoubleFunction<String> fullness) {
        double rate = base;
        for (var modifier : modifiers) {
            double fill = fullness.applyAsDouble(modifier.material());
            if (fill > modifier.above())
                rate += modifier.adjustment() * (modifier.scale() ? Math.min(1, fill) : 1);
        }
        return Math.clamp(rate, 0, maximum);
    }

    static int count(double rate, DoubleSupplier random) {
        int whole = (int) Math.floor(rate);
        double fraction = rate - whole;
        return whole + (fraction > 0 && random.getAsDouble() < fraction ? 1 : 0);
    }
}
