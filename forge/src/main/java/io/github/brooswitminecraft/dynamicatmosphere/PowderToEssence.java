package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Turns some of a colored powder into the same number of units of an essence, in the same cell.
 * Only materials that a pack defines can turn: the built-in ones (vapor, smoke, glow gas, slime and
 * the others) are kept by their own mechanics and are always refused, and so are essences.
 */
final class PowderToEssence {
    private PowderToEssence() {}

    static void check(String powder, String essence, int cost, ColorGraph colors) {
        if (colors.colorOf(essence) == null) throw new IllegalArgumentException(essence + " is not an essence");
        if (colors.colorOf(powder) != null) throw new IllegalArgumentException(powder + " is already an essence");
        if (conserved(powder)) throw new IllegalArgumentException(powder + " never turns into an essence");
        if (cost < 1) throw new IllegalArgumentException("cost_on_success must be at least 1");
    }

    static boolean conserved(String material) {
        return material.equals("dynamicatmosphere:vapor") || material.equals("dynamicatmosphere:smoke")
            || AtmosphereMaterial.BUILT_INS.stream().anyMatch(builtIn -> builtIn.key().equals(material));
    }

    /** The caller has already taken {@code units} of powder and puts them back when this returns false. */
    static boolean add(ForgeAtmospherePrototype runtime, ServerLevel level, BlockPos cell, String essence, int units) {
        var there = runtime.packCell(level, cell, essence);
        return there.amount() + units <= there.capacity() && runtime.emitPack(level, cell, essence, units);
    }
}
