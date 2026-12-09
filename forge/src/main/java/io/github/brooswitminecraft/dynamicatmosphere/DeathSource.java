package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;

record DeathSource(ResourceKey<DamageType> type, TagKey<DamageType> tag, Boolean inWater) {
    static DeathSource parse(JsonObject json) {
        Boolean water = json.has("in_water") ? GsonHelper.getAsBoolean(json, "in_water") : null;
        if (!json.has("damage_type")) return new DeathSource(null, null, water);
        String id = GsonHelper.getAsString(json, "damage_type");
        if (id.startsWith("#")) {
            return new DeathSource(null, TagKey.create(Registries.DAMAGE_TYPE, ResourceLocation.parse(id.substring(1))), water);
        }
        return new DeathSource(ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.parse(id)), null, water);
    }

    boolean matches(DamageSource source, boolean wet) {
        return (inWater == null || inWater == wet)
            && (type == null || source.is(type))
            && (tag == null || source.is(tag));
    }
}
