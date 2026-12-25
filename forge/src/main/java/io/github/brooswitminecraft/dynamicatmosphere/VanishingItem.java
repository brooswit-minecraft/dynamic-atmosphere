package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * A dropped item that is simply gone when its time is up. It can be picked up like any other, and what is
 * picked up is an ordinary item from then on.
 *
 * <p>It counts its own time and keeps the vanilla item age at "never". Vanilla merges only items with an age,
 * so neither another one of these nor an ordinary drop beside it can join it and reset or outlive its time,
 * and no expiry event is ever sent, so a mod that places or stores expired items never sees it.
 */
public final class VanishingItem extends ItemEntity {
    private static final String TICKS_LEFT = "VanishIn";
    private int ticksLeft;

    public VanishingItem(EntityType<? extends VanishingItem> type, Level level) {
        super(type, level);
        // The client keeps counting, or the item would neither turn nor bob.
        if (!level.isClientSide) setUnlimitedLifetime();
    }

    /** False when the level refuses it. */
    public static boolean drop(ServerLevel level, Vec3 at, ItemStack stack, int ticks) {
        var item = new VanishingItem(DynamicAtmosphereRegistry.VANISHING_ITEM.get(), level);
        item.setItem(stack);
        item.ticksLeft = ticks;
        item.setPos(at);
        item.setDefaultPickUpDelay();
        return level.addFreshEntity(item);
    }

    public int ticksLeft() { return ticksLeft; }

    @Override
    public void tick() {
        super.tick();
        if (!level().isClientSide && !isRemoved() && --ticksLeft <= 0) discard();
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt(TICKS_LEFT, ticksLeft);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        setUnlimitedLifetime();
        ticksLeft = tag.getInt(TICKS_LEFT);
    }
}
