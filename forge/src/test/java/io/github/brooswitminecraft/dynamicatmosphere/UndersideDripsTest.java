package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UndersideDripsTest {
    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static BlockState flowing(net.minecraft.world.level.block.Block liquid) {
        return liquid.defaultBlockState().setValue(LiquidBlock.LEVEL, 3);
    }

    @Test
    void lavaOverOpenAirDripsVanillaLava() {
        assertSame(ParticleTypes.DRIPPING_LAVA, UndersideDrips.particle(Blocks.LAVA.defaultBlockState(), Blocks.AIR.defaultBlockState()));
        assertSame(ParticleTypes.DRIPPING_LAVA, UndersideDrips.particle(Blocks.LAVA.defaultBlockState(), Blocks.CAVE_AIR.defaultBlockState()));
        assertSame(ParticleTypes.DRIPPING_LAVA, UndersideDrips.particle(flowing(Blocks.LAVA), Blocks.AIR.defaultBlockState()));
    }

    @Test
    void solidOrLiquidBelowLavaBlocksTheDrip() {
        var lava = Blocks.LAVA.defaultBlockState();
        assertNull(UndersideDrips.particle(lava, Blocks.STONE.defaultBlockState()));
        assertNull(UndersideDrips.particle(lava, Blocks.GLASS.defaultBlockState()));
        assertNull(UndersideDrips.particle(lava, Blocks.LAVA.defaultBlockState()));
        assertNull(UndersideDrips.particle(lava, Blocks.WATER.defaultBlockState()));
        assertNull(UndersideDrips.particle(lava, flowing(Blocks.LAVA)));
    }

    @Test
    void waterOverOpenAirDripsVanillaWater() {
        assertSame(ParticleTypes.DRIPPING_WATER, UndersideDrips.particle(Blocks.WATER.defaultBlockState(), Blocks.AIR.defaultBlockState()));
        assertSame(ParticleTypes.DRIPPING_WATER, UndersideDrips.particle(flowing(Blocks.WATER), Blocks.AIR.defaultBlockState()));
    }

    @Test
    void solidOrLiquidBelowWaterBlocksTheDrip() {
        var water = Blocks.WATER.defaultBlockState();
        assertNull(UndersideDrips.particle(water, Blocks.STONE.defaultBlockState()));
        assertNull(UndersideDrips.particle(water, Blocks.WATER.defaultBlockState()));
        assertNull(UndersideDrips.particle(water, Blocks.LAVA.defaultBlockState()));
    }

    @Test
    void solidBlocksAboveAirAddNothingSoVanillaWarningDripsAreUntouched() {
        assertNull(UndersideDrips.particle(Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState()));
        assertNull(UndersideDrips.particle(Blocks.DRIPSTONE_BLOCK.defaultBlockState(), Blocks.AIR.defaultBlockState()));
        assertNull(UndersideDrips.particle(Blocks.AIR.defaultBlockState(), Blocks.AIR.defaultBlockState()));
    }

    @Test
    void lavaDripsTenTimesTheVanillaWarningRateAndWaterKeepsIt() {
        assertEquals(10, UndersideDrips.VANILLA_DRIP_ODDS);
        assertEquals(1, UndersideDrips.odds(ParticleTypes.DRIPPING_LAVA));
        assertEquals(UndersideDrips.VANILLA_DRIP_ODDS, UndersideDrips.odds(ParticleTypes.DRIPPING_WATER));
        double vanilla = 1.0 / UndersideDrips.VANILLA_DRIP_ODDS;
        double lava = 1.0 / UndersideDrips.odds(ParticleTypes.DRIPPING_LAVA);
        assertEquals(10.0, lava / vanilla, 1e-9);
    }

    @Test
    void expectedLavaDripIntervalNearThePlayerIsAboutTwoSeconds() {
        // Vanilla ClientLevel.animateTick: 667 iterations per tick, one visit within
        // 16 blocks (33^3 positions) and one within 32 (65^3) per iteration.
        double visitsPerTick = 667 * (1.0 / (33 * 33 * 33) + 1.0 / (65 * 65 * 65));
        double vanillaSeconds = UndersideDrips.VANILLA_DRIP_ODDS / visitsPerTick / 20;
        double lavaSeconds = UndersideDrips.odds(ParticleTypes.DRIPPING_LAVA) / visitsPerTick / 20;
        assertTrue(vanillaSeconds > 20 && vanillaSeconds < 30, "vanilla warning drip every " + vanillaSeconds + "s");
        assertTrue(lavaSeconds > 2 && lavaSeconds < 3, "lava underside drip every " + lavaSeconds + "s");
    }

    @Test
    void dripsAppearJustUnderTheLiquidBlocksLowerFace() {
        assertEquals(63.95, UndersideDrips.dripY(new BlockPos(5, 64, -3)), 1e-9);
    }
}
