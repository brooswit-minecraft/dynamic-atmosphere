package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;

/** Atmospheric eligibility for exposed Overworld zombie spawns. */
public final class VaporHostileSpawnGate {

    enum Decision {
        PASS_THROUGH,
        DENY
    }

    static Decision evaluate(
        MobSpawnType spawnType,
        EntityType<?> entityType,
        boolean overworld,
        boolean qualifyingTerrainAbove,
        boolean denseAtmosphere
    ) {
        if (!overworld || !appliesTo(spawnType, entityType) || qualifyingTerrainAbove) {
            return Decision.PASS_THROUGH;
        }
        return denseAtmosphere ? Decision.PASS_THROUGH : Decision.DENY;
    }

    /** True if either material alone would satisfy the gate's "dense enough" bar. */
    static boolean denseAtmosphere(boolean vaporMoreThanHalfFull, boolean voidGasMoreThanHalfFull) {
        return vaporMoreThanHalfFull || voidGasMoreThanHalfFull;
    }

    public static void onSpawnPlacementCheck(MobSpawnEvent.SpawnPlacementCheck event) {
        MobSpawnType spawnType = event.getSpawnType();
        EntityType<?> entityType = event.getEntityType();
        if (!appliesTo(spawnType, entityType)) {
            return;
        }

        var level = event.getLevel().getLevel();
        if (level.dimension() != Level.OVERWORLD) {
            return;
        }

        var pos = event.getPos();
        boolean qualifyingTerrainAbove = VaporOverheadTerrain.hasQualifyingTerrainAbove(level, pos);
        boolean denseAtmosphere = !qualifyingTerrainAbove && denseAtmosphere(
            DynamicAtmosphereMod.isVaporMoreThanHalfFull(level, pos),
            DynamicAtmosphereMod.isMaterialMoreThanHalfFull(level, AtmosphereMaterial.VOID_GAS, pos));
        if (evaluate(spawnType, entityType, true, qualifyingTerrainAbove, denseAtmosphere) == Decision.DENY) {
            event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
        }
    }

    private static boolean appliesTo(MobSpawnType spawnType, EntityType<?> entityType) {
        return (spawnType == MobSpawnType.NATURAL || spawnType == MobSpawnType.CHUNK_GENERATION)
            && entityType == EntityType.ZOMBIE;
    }

    private VaporHostileSpawnGate() { }
}
