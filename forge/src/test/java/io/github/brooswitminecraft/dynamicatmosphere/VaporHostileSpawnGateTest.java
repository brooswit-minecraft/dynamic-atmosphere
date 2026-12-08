package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static io.github.brooswitminecraft.dynamicatmosphere.VaporHostileSpawnGate.Decision.DENY;
import static io.github.brooswitminecraft.dynamicatmosphere.VaporHostileSpawnGate.Decision.PASS_THROUGH;
import static org.junit.jupiter.api.Assertions.assertEquals;

class VaporHostileSpawnGateTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void monstersWithoutQualifyingOverheadTerrainRequireDenseVapor() {
        assertEquals(DENY, decide(MobSpawnType.NATURAL, false, false));
        assertEquals(PASS_THROUGH, decide(MobSpawnType.NATURAL, false, true));
        assertEquals(DENY, decide(MobSpawnType.CHUNK_GENERATION, false, false));
        assertEquals(PASS_THROUGH, decide(MobSpawnType.CHUNK_GENERATION, false, true));
    }

    @Test
    void qualifyingOverheadTerrainLeavesMonstersUnderVanillaControl() {
        assertEquals(PASS_THROUGH, decide(MobSpawnType.NATURAL, true, false));
    }

    @Test
    void nonHostileAndExplicitSpawnSourcesRemainUnderVanillaControl() {
        assertEquals(PASS_THROUGH,
            VaporHostileSpawnGate.evaluate(MobSpawnType.NATURAL, EntityType.COW, true, false, false));
        assertEquals(PASS_THROUGH, decide(MobSpawnType.COMMAND, false, false));
        assertEquals(PASS_THROUGH, decide(MobSpawnType.SPAWN_EGG, false, false));
        assertEquals(PASS_THROUGH, decide(MobSpawnType.SPAWNER, false, false));
        assertEquals(PASS_THROUGH, decide(MobSpawnType.TRIAL_SPAWNER, false, false));
    }

    @Test
    void densityDecisionIsReadOnlyAndRepeatable() {
        // MINECRAFT-17: this boolean is "dense enough" at the decision layer, true whether the
        // call site derived it from Vapor or from a sufficiently full Void Gas cell — evaluate()
        // itself cannot tell the two apart, which is the point: Void Gas satisfies the gate the
        // same way Vapor does.
        boolean denseAtmosphere = true;
        assertEquals(PASS_THROUGH, decide(MobSpawnType.NATURAL, false, denseAtmosphere));
        assertEquals(PASS_THROUGH, decide(MobSpawnType.NATURAL, false, denseAtmosphere));
    }

    @Test
    void denseAtmosphereIsVaporOrVoidGasEither() {
        // MINECRAFT-17: the actual Vapor-OR-Void-Gas composition onSpawnPlacementCheck wires
        // into evaluate()'s single denseAtmosphere boolean, not just the decision table above.
        assertEquals(true, VaporHostileSpawnGate.denseAtmosphere(true, false));
        assertEquals(true, VaporHostileSpawnGate.denseAtmosphere(false, true));
        assertEquals(true, VaporHostileSpawnGate.denseAtmosphere(true, true));
        assertEquals(false, VaporHostileSpawnGate.denseAtmosphere(false, false));
    }

    @Test
    void netherAndEndMonstersAreNeverGatedByVaporOrVoidGas() {
        // ATMO-9: no qualifying terrain above and zero Vapor must still pass through
        // outside the Overworld — the gate has no business there at all. MINECRAFT-17
        // generalized the third argument to Vapor-OR-Void-Gas, and per Brooswit's explicit
        // product decision on PR #60, Void Gas eligibility is Overworld-only too, with no
        // broader/configurable option: `overworld = false` must still mean PASS_THROUGH no
        // matter how denseAtmosphere was computed, including when it is true.
        assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
            MobSpawnType.NATURAL, EntityType.ZOMBIE, false, false, false));
        assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
            MobSpawnType.CHUNK_GENERATION, EntityType.ZOMBIE, false, false, false));
        assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
            MobSpawnType.NATURAL, EntityType.ZOMBIE, false, false, true));
    }

    @Test
    void otherMonstersKeepVanillaEligibility() {
        for (var type : List.of(EntityType.ENDERMAN, EntityType.CREEPER, EntityType.HUSK, EntityType.DROWNED)) {
            assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
                MobSpawnType.NATURAL, type, true, false, false));
            assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
                MobSpawnType.CHUNK_GENERATION, type, true, false, false));
        }
        assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
            MobSpawnType.NATURAL, EntityType.ENDERMAN, true, true, false));
    }

    @Test
    void endermenOutsideTheOverworldAreNeverGatedByVaporOrObsidianPowder() {
        // Vapor gating is Overworld-only (ATMO-9) and Obsidian Powder never gates spawning at all
        // (ATMO-19). `evaluate` does not distinguish Nether from End — both are simply
        // `overworld = false` — so covering that one boolean covers both dimensions.
        assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
            MobSpawnType.NATURAL, EntityType.ENDERMAN, false, false, false));
        assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
            MobSpawnType.CHUNK_GENERATION, EntityType.ENDERMAN, false, false, false));
    }

    @Test
    void nonNaturalEndermanSpawnsRemainUnderVanillaControl() {
        assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
            MobSpawnType.COMMAND, EntityType.ENDERMAN, true, false, false));
        assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
            MobSpawnType.SPAWN_EGG, EntityType.ENDERMAN, true, false, false));
        assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
            MobSpawnType.SPAWNER, EntityType.ENDERMAN, true, false, false));
        assertEquals(PASS_THROUGH, VaporHostileSpawnGate.evaluate(
            MobSpawnType.TRIAL_SPAWNER, EntityType.ENDERMAN, true, false, false));
    }

    private static VaporHostileSpawnGate.Decision decide(
        MobSpawnType spawnType,
        boolean qualifyingTerrainAbove,
        boolean vaporMoreThanHalfFull
    ) {
        return VaporHostileSpawnGate.evaluate(
            spawnType, EntityType.ZOMBIE, true, qualifyingTerrainAbove, vaporMoreThanHalfFull);
    }
}
