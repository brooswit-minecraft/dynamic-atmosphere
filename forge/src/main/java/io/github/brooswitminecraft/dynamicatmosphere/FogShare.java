package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The part of a Nether Fog unit that returned bucket lava is still owed in one dimension. Three or
 * eight levels of lava make a whole number of fog units, other amounts leave a fraction. It waits here,
 * saved with the world, and is paid with the next lava that returns, so no lava is lost or gained.
 */
final class FogShare extends SavedData {
    private static final String DATA_NAME = DynamicAtmosphereMod.MODID + "_fog_share";
    private static final SavedData.Factory<FogShare> FACTORY = new SavedData.Factory<>(FogShare::new, FogShare::load);
    /** Parts of one fog unit: the smallest number that both three and eight divide. */
    static final int WHOLE = NetherLavaRain.DROP_AMOUNT * LiquidLoad.MAX_UNITS;
    private int left;

    static FogShare of(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    /** What {@code units} of lava are worth: {@code rainCost} fog units rain three levels, or make a full block. */
    static long parts(int units, int rainCost, boolean showers) {
        return (long) units * rainCost * (WHOLE / (showers ? NetherLavaRain.DROP_AMOUNT : LiquidLoad.MAX_UNITS));
    }

    /** Whole fog units to give back for {@code parts} more. Changes nothing. */
    int whole(long parts) { return Math.toIntExact((left + parts) / WHOLE); }

    /** Call when {@link #whole} units really went into the air; keeps the rest for next time. */
    void settle(long parts) {
        int rest = (int) ((left + parts) % WHOLE);
        if (rest == left) return;
        left = rest;
        setDirty();
    }

    int left() { return left; }

    private static FogShare load(CompoundTag tag, HolderLookup.Provider registries) {
        var share = new FogShare();
        share.left = Math.clamp(tag.getInt("Parts"), 0, WHOLE - 1);
        return share;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("Parts", left);
        return tag;
    }
}
