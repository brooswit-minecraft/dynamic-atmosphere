package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** The output of an {@code atmosphere_to_item} rule: a few items on a floor of the cell, for a short while. */
record AtmosphereItem(Item item, int count, int lifetime, int nearbyLimit, int nearbyRadius) {
    /** Longer than this and it would no longer be a passing thing. */
    private static final int MAX_LIFETIME = 1200;

    static AtmosphereItem parse(JsonObject json, Item item) {
        if (AtmospherePack.integer(json,"cost_on_success",0,0,AtmosphereGrid.MAX_STORED_AMOUNT) == 0
            && AtmospherePack.decimal(json,"cost_capacity_fraction",0,0,1) == 0)
            throw new IllegalArgumentException("An item needs cost_on_success or cost_capacity_fraction");
        return new AtmosphereItem(item, AtmospherePack.integer(json,"count",1,1,item.getDefaultMaxStackSize()),
            AtmospherePack.integer(json,"lifetime_ticks",100,1,MAX_LIFETIME),
            AtmospherePack.integer(json,"nearby_limit",8,1,64), AtmospherePack.integer(json,"nearby_radius",8,1,64));
    }

    /** False, with nothing dropped, without a floor to lie on or with enough of these around already. */
    boolean drop(ServerLevel level, BlockPos origin) {
        var area = new AABB(origin).expandTowards(3,3,3).inflate(nearbyRadius);
        if (level.getEntitiesOfClass(VanishingItem.class, area, Entity::isAlive).size() >= nearbyLimit) return false;
        int start = level.random.nextInt(64);
        for (int i = 0; i < 64; i++) {
            int index = (start+i) % 64;
            var pos = origin.offset(index%4,index/16,index/4%4);
            if (!level.isInWorldBounds(pos) || !level.isPositionEntityTicking(pos) || !level.getBlockState(pos).isAir()
                || !level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP)) continue;
            return VanishingItem.drop(level, Vec3.atBottomCenterOf(pos), new ItemStack(item,count), lifetime);
        }
        return false;
    }
}
