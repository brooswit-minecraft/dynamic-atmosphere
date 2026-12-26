package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import io.github.brooswitminecraft.dynamicdespawn.api.ShortLivedDrops;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;

/**
 * The output of an {@code atmosphere_to_item} rule: a few items on a floor of the cell, for a short while.
 * Dynamic Despawn takes them away when their time is up. Without that mod nothing is dropped at all, since
 * the items would lie there for the ordinary five minutes.
 */
record AtmosphereItem(Item item, int count, int lifetime, int nearbyLimit, int nearbyRadius) {
    /** Longer than this and it would no longer be a passing thing. */
    private static final int MAX_LIFETIME = 1200;

    static AtmosphereItem parse(JsonObject json, Item item) {
        // Air is a registered item too, but a stack of it is nothing at all.
        if (new ItemStack(item).isEmpty()) throw new IllegalArgumentException("Air can't be dropped");
        // Such an item turns itself into another entity in the world, which no longer has the short time.
        if (item.hasCustomEntity(new ItemStack(item))) throw new IllegalArgumentException("This item can't be made to vanish");
        return new AtmosphereItem(item, count(json, item), AtmospherePack.integer(json,"lifetime_ticks",100,1,MAX_LIFETIME),
            AtmospherePack.integer(json,"nearby_limit",8,1,64), AtmospherePack.integer(json,"nearby_radius",8,1,64));
    }

    private static int count(JsonObject json, Item item) {
        return AtmospherePack.integer(json,"count",1,1,item.getDefaultMaxStackSize());
    }

    /** What the whole stack costs. The price is given per item, so a bigger {@code count} is never cheaper. */
    static int price(JsonObject json, Item item) {
        if (!json.has("cost_per_item") || json.has("cost_on_success") || json.has("cost_capacity_fraction"))
            throw new IllegalArgumentException("An item rule needs cost_per_item, and no other cost");
        int count = count(json, item);
        return count * AtmospherePack.integer(json,"cost_per_item",1,1,AtmosphereGrid.MAX_STORED_AMOUNT / count);
    }

    /** {@code neoforge.mods.toml} refuses a Dynamic Despawn too old to have {@link ShortLivedDrops}. */
    static boolean available() {
        return ModList.get() != null && ModList.get().isLoaded("dynamicdespawn");
    }

    /** False, with nothing dropped, without Dynamic Despawn, a floor to lie on, or with enough of these around already. */
    boolean drop(ServerLevel level, BlockPos origin) {
        if (!available()) return false;
        var stack = new ItemStack(item,count);
        if (stack.isEmpty()) return false;
        var area = new AABB(origin).expandTowards(3,3,3).inflate(nearbyRadius);
        if (level.getEntitiesOfClass(ItemEntity.class, area, near -> near.isAlive() && ShortLivedDrops.isShortLived(near)).size() >= nearbyLimit)
            return false;
        int start = level.random.nextInt(64);
        for (int i = 0; i < 64; i++) {
            int index = (start+i) % 64;
            var pos = origin.offset(index%4,index/16,index/4%4);
            if (!level.isInWorldBounds(pos) || !level.isPositionEntityTicking(pos) || !level.getBlockState(pos).isAir()
                || !level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP)) continue;
            var drop = new ItemEntity(level, pos.getX()+0.5, pos.getY(), pos.getZ()+0.5, stack, 0, 0, 0);
            drop.setDefaultPickUpDelay();
            return ShortLivedDrops.makeShortLived(drop, lifetime) && level.addFreshEntity(drop);
        }
        return false;
    }
}
