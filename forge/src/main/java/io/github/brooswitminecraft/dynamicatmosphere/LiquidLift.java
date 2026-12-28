package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.world.phys.Vec3;

/**
 * Upward air over liquid, as pure arithmetic: a cell's liquid blocks add an upward part to its
 * current. {@link EffectiveCurrent} is the only production caller.
 *
 * <p>For gas, a current only weighs how an outgoing amount is split between neighbors. Lift
 * therefore never moves gas by itself, and room, barriers and unloaded chunks limit it like any
 * other spread.
 */
final class LiquidLift {
    /** Upward part for a cell full of liquid, against a strongest possible current of 1. */
    static final double FULL_CELL = 1;
    private static final int CELL_BLOCKS =
        AtmosphereGridLayout.CELL_SIZE * AtmosphereGridLayout.CELL_SIZE * AtmosphereGridLayout.CELL_SIZE;

    private LiquidLift() { }

    /**
     * The current including lift, never longer than 1. With no liquid, or a count that is not
     * known yet, the given current comes back untouched.
     */
    static Vec3 over(Vec3 current, int liquidBlocks) {
        if (liquidBlocks <= 0) return current;
        double lift = FULL_CELL * Math.min(liquidBlocks, CELL_BLOCKS) / CELL_BLOCKS;
        var lifted = current.add(0, lift, 0);
        double lengthSqr = lifted.lengthSqr();
        return lengthSqr <= 1 ? lifted : lifted.scale(1 / Math.sqrt(lengthSqr));
    }
}
