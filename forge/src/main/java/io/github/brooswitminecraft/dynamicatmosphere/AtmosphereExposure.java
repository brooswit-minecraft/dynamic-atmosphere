package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Entity-side conditions on a cell's potion-effect rule. */
record AtmosphereExposure(Contact contact, Activity activity, Targets include, Targets exclude,
                          boolean ambient, boolean particles, boolean icon, boolean costPerEntity) {
    enum Contact { EYES, FEET, BODY }
    enum Activity { ANY, ON_GROUND, AIRBORNE, EYES_IN_WATER, SPRINTING, BURNING }

    record Targets(List<EntityType<?>> types, List<TagKey<EntityType<?>>> tags) {
        boolean empty() { return types.isEmpty() && tags.isEmpty(); }

        boolean matches(EntityType<?> type) {
            if (types.contains(type)) return true;
            for (var tag : tags) if (type.is(tag)) return true;
            return false;
        }

        static Targets parse(JsonObject json, String field) {
            var types = new ArrayList<EntityType<?>>();
            var tags = new ArrayList<TagKey<EntityType<?>>>();
            if (json.has(field)) for (var value : GsonHelper.getAsJsonArray(json, field)) {
                String selector = value.getAsString();
                if (selector.startsWith("#")) {
                    tags.add(TagKey.create(Registries.ENTITY_TYPE, ResourceLocation.parse(selector.substring(1))));
                } else {
                    var id = ResourceLocation.parse(selector);
                    if (!BuiltInRegistries.ENTITY_TYPE.containsKey(id))
                        throw new IllegalArgumentException("Unknown entity in " + field + ": " + id);
                    types.add(BuiltInRegistries.ENTITY_TYPE.get(id));
                }
            }
            return new Targets(List.copyOf(types), List.copyOf(tags));
        }
    }

    static AtmosphereExposure parse(JsonObject json) {
        boolean particles = GsonHelper.getAsBoolean(json,"show_particles",true);
        boolean costPerEntity = GsonHelper.getAsBoolean(json,"cost_per_entity",false);
        if (costPerEntity) {
            if (AtmospherePack.integer(json,"cost_on_success",0,0,AtmosphereGrid.MAX_STORED_AMOUNT) == 0 || json.has("cost_capacity_fraction"))
                throw new IllegalArgumentException("cost_per_entity requires cost_on_success and no cost_capacity_fraction");
            var material = GsonHelper.getAsString(json,"material");
            if (material.equals("dynamicatmosphere:vapor") || material.equals("dynamicatmosphere:smoke"))
                throw new IllegalArgumentException("cost_per_entity does not support " + material);
        }
        return new AtmosphereExposure(
            Contact.valueOf(GsonHelper.getAsString(json,"exposure","eyes").toUpperCase(Locale.ROOT)),
            Activity.valueOf(GsonHelper.getAsString(json,"activity","any").toUpperCase(Locale.ROOT)),
            Targets.parse(json,"affected_entities"), Targets.parse(json,"excluded_entities"),
            GsonHelper.getAsBoolean(json,"ambient",false), particles, GsonHelper.getAsBoolean(json,"show_icon",particles), costPerEntity);
    }

    boolean accepts(EntityType<?> type) {
        return (include.empty() || include.matches(type)) && !exclude.matches(type);
    }

    boolean touches(AABB cell, Vec3 eyes, Vec3 feet, AABB body) {
        return switch (contact) {
            case EYES -> cell.contains(eyes);
            case FEET -> cell.contains(feet);
            case BODY -> cell.intersects(body);
        };
    }

    boolean matches(LivingEntity entity, AABB cell) {
        if (!entity.isAlive() || entity.isSpectator() || !accepts(entity.getType())
            || !touches(cell, entity.getEyePosition(), entity.position(), entity.getBoundingBox())) return false;
        return switch (activity) {
            case ANY -> true;
            case ON_GROUND -> entity.onGround();
            case AIRBORNE -> !entity.onGround() && !entity.isInWater() && !entity.isInLava();
            case EYES_IN_WATER -> entity.isEyeInFluid(net.minecraft.tags.FluidTags.WATER);
            case SPRINTING -> entity.isSprinting();
            case BURNING -> entity.isOnFire();
        };
    }
}
