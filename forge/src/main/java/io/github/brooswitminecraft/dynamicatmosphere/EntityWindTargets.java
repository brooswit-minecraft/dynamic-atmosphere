package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.phys.Vec3;

/**
 * Server side of {@link EntityWind}: sorts an entity into a push kind and applies the push.
 *
 * <p>Only entity classes listed here are pushed, so other mods' own vehicles and machines are
 * left to their own physics; for boats and minecarts only vanilla types count. Mods and packs
 * can also exempt any entity type with the {@code dynamicatmosphere:wind_immune} tag.
 */
public final class EntityWindTargets {
    static final TagKey<EntityType<?>> WIND_IMMUNE = TagKey.create(Registries.ENTITY_TYPE,
        ResourceLocation.fromNamespaceAndPath(DynamicAtmosphereMod.MODID, "wind_immune"));

    private EntityWindTargets() {}

    static EntityWind.Kind classify(Entity entity) {
        // A rider moves with its vehicle; pushing both would double the force. Passengers are not
        // ticked through the event today, but the guard keeps that true if that ever changes.
        if (entity.isRemoved() || entity.isSpectator() || entity.isPassenger()) return EntityWind.Kind.NONE;
        if (entity.getType().is(WIND_IMMUNE)) return EntityWind.Kind.NONE;
        // A mount or vehicle a player steers is moved by that player's own game; a server push
        // would only be overwritten and snap back.
        if (entity.getControllingPassenger() instanceof Player) return EntityWind.Kind.NONE;
        // Players are pushed by their own game (PlayerWind), never by the server.
        if (entity instanceof Player) return EntityWind.Kind.NONE;
        if (entity instanceof ItemEntity || entity instanceof ExperienceOrb)
            return entity.isNoGravity() ? EntityWind.Kind.NONE : EntityWind.Kind.LOOSE;
        if (entity instanceof Projectile projectile)
            return inFlight(projectile) ? EntityWind.Kind.PROJECTILE : EntityWind.Kind.NONE;
        if (entity instanceof ArmorStand) return EntityWind.Kind.NONE;
        if (entity instanceof LivingEntity)
            return entity instanceof Mob mob && mob.isNoAi() ? EntityWind.Kind.NONE : EntityWind.Kind.MOB;
        if (entity instanceof PrimedTnt || entity instanceof FallingBlockEntity) return EntityWind.Kind.HEAVY;
        if (entity instanceof Boat && vanilla(entity)) return EntityWind.Kind.HEAVY;
        if (entity instanceof AbstractMinecart && vanilla(entity))
            return onRails(entity) ? EntityWind.Kind.NONE : EntityWind.Kind.HEAVY;
        // Hanging decorations, display and marker entities, end crystals, effect clouds, eyes
        // of ender, and anything else not listed above.
        return EntityWind.Kind.NONE;
    }

    private static boolean inFlight(Projectile projectile) {
        // A hooked or bobbing line and a rocket boosting a glider are anchored to something else.
        if (projectile instanceof FishingHook || projectile instanceof FireworkRocketEntity) return false;
        // A returning loyalty trident flies without physics toward its owner.
        if (projectile instanceof AbstractArrow arrow && arrow.isNoPhysics()) return false;
        // Embedded arrows and tridents do not move between ticks; flying projectiles always do.
        // This runs after the entity's own tick, so xo/yo/zo is where it started this tick.
        return projectile.position().distanceToSqr(projectile.xo, projectile.yo, projectile.zo) > 1.0e-6;
    }

    private static boolean vanilla(Entity entity) {
        return "minecraft".equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace());
    }

    private static boolean onRails(Entity entity) {
        var level = entity.level();
        var pos = entity.blockPosition();
        return BaseRailBlock.isRail(level.getBlockState(pos)) || BaseRailBlock.isRail(level.getBlockState(pos.below()));
    }

    /**
     * Whether the entity's eyes are under any fluid. Air does not push what is under water, while a
     * boat, a floating item or someone wading still catches the wind. Read from the world because
     * falling blocks and primed TNT do not keep the entity's own eye-in-fluid state up to date. Works on
     * both sides: the client asks this for its own player before every step.
     */
    public static boolean submerged(Entity entity) {
        var eye = BlockPos.containing(entity.getX(), entity.getEyeY(), entity.getZ());
        var chunk = entity.level().getChunkSource().getChunkNow(eye.getX() >> 4, eye.getZ() >> 4);
        if (chunk == null) return false;
        var fluid = chunk.getFluidState(eye);
        return !fluid.isEmpty() && EntityWind.submerged(entity.getEyeY(), eye.getY(), fluid.getHeight(chunk, eye));
    }

    /**
     * Applies one tick of push from {@code current}. The server stays the authority for non-players.
     *
     * @return whether any velocity was added
     */
    static boolean apply(Entity entity, Vec3 current, long gameTime) {
        var kind = classify(entity);
        if (kind == EntityWind.Kind.NONE || submerged(entity)) return false;
        double width = entity.getBbWidth();
        var profile = EntityWind.profile(kind, width * width * entity.getBbHeight(), entity.onGround());
        var velocity = entity.getDeltaMovement();
        var added = EntityWind.push(profile, current.x, current.y, current.z, velocity.x, velocity.y, velocity.z);
        if (added == null) return false;
        entity.setDeltaMovement(velocity.add(added[0], added[1], added[2]));
        // Never hurtMarked: no forced client correction. Items and projectiles simulate their own
        // motion on the client, so they get a velocity update now and then instead of every tick.
        if (profile.resyncsClient() && EntityWind.resyncDue(gameTime, entity.getId())) entity.hasImpulse = true;
        return true;
    }
}
