package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

/**
 * The one combined air direction of a cell: its stored current plus lift from liquid, never longer
 * than 1. Gas spreading, entity wind, player wind and tracers all read it here. It is worked out
 * for each read and never stored, so gases sharing a cell cannot add it up. Any later influence
 * belongs in this sum too, instead of moving gas or entities on its own.
 */
final class EffectiveCurrent {
    private EffectiveCurrent() { }

    /** In a cell whose liquid has not been counted yet, only the stored current. Never causes a scan. */
    static Vec3 at(LevelChunk chunk, int cellX, int cellY, int cellZ) {
        int size = AtmosphereGridLayout.CELL_SIZE;
        return LiquidLift.over(
            AtmosphereMomentum.current(chunk, AtmosphereMomentum.index(cellX * size, cellY * size, cellZ * size)),
            ForgeTerrainFacts.get(chunk).liquidBlockCount(cellX, cellY, cellZ));
    }
}
