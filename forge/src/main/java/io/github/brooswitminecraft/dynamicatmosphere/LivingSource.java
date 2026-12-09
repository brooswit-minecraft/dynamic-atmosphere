package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Bee;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.block.Block;

record LivingSource(Medium medium, Trait trait, Block ground, TagKey<Block> groundTag,
                    double minSpeed, boolean atEyes) {
    enum Medium { ANY, GROUND, AIR, WATER, LAVA }
    enum Trait { ANY, BABY, BURNING, SLEEPING, AGGRESSIVE, GLIDING, CARRYING_NECTAR, CHARGED }

    static LivingSource parse(JsonObject json) {
        Block block = null;
        TagKey<Block> tag = null;
        if (json.has("standing_on")) {
            String id = GsonHelper.getAsString(json,"standing_on");
            if (id.startsWith("#")) tag = TagKey.create(Registries.BLOCK, ResourceLocation.parse(id.substring(1)));
            else {
                var key = ResourceLocation.parse(id);
                if (!BuiltInRegistries.BLOCK.containsKey(key)) throw new IllegalArgumentException("Unknown standing_on " + key);
                block = BuiltInRegistries.BLOCK.get(key);
            }
        }
        String pos = GsonHelper.getAsString(json,"emission_position","feet");
        if (!pos.equals("feet") && !pos.equals("eyes")) throw new IllegalArgumentException("Unknown emission_position " + pos);
        return new LivingSource(Medium.valueOf(GsonHelper.getAsString(json,"medium","any").toUpperCase(Locale.ROOT)),
            Trait.valueOf(GsonHelper.getAsString(json,"trait","any").toUpperCase(Locale.ROOT)),block,tag,
            AtmospherePack.decimal(json,"min_speed",0,0,Double.MAX_VALUE),pos.equals("eyes"));
    }

    boolean motion(String trigger, double dx, double dy, double dz, boolean sprinting) {
        double horizontal = dx*dx + dz*dz;
        double distance = trigger.equals("moving") ? horizontal : horizontal + dy*dy;
        if (distance < minSpeed*minSpeed) return false;
        return switch (trigger) {
            case "moving", "travelling" -> distance > 0;
            case "sprinting" -> sprinting;
            default -> true;
        };
    }

    boolean matches(ServerLevel level, LivingEntity e) {
        boolean inMedium = switch (medium) {
            case ANY -> true;
            case GROUND -> e.onGround();
            case AIR -> !e.onGround() && !e.isInWater() && !e.isInLava();
            case WATER -> e.isInWater();
            case LAVA -> e.isInLava();
        };
        if (!inMedium) return false;
        if (ground != null || groundTag != null) {
            if (!e.onGround()) return false;
            var pos = e.getOnPos();
            if (!level.hasChunkAt(pos)) return false;
            var state = level.getBlockState(pos);
            if (ground != null && !state.is(ground) || groundTag != null && !state.is(groundTag)) return false;
        }
        return switch (trait) {
            case ANY -> true;
            case BABY -> e.isBaby();
            case BURNING -> e.isOnFire();
            case SLEEPING -> e.isSleeping();
            case AGGRESSIVE -> e instanceof Mob mob && mob.isAggressive();
            case GLIDING -> e.isFallFlying();
            case CARRYING_NECTAR -> e instanceof Bee bee && bee.hasNectar();
            case CHARGED -> e instanceof Creeper creeper && creeper.isPowered();
        };
    }

    BlockPos position(LivingEntity e) {
        return atEyes ? BlockPos.containing(e.getEyePosition()) : e.blockPosition();
    }
}
