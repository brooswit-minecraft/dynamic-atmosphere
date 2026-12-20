package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Cosmetic warning drips from the open-air underside of exposed liquid blocks.
 *
 * <p>The particles are vanilla's own warning drips: {@code dripping_lava} and
 * {@code dripping_water}, which hang, then turn into the falling and landing
 * particles. Vanilla only shows them under a solid block that has liquid above it;
 * it never drips straight out of a liquid block into the air below. This adds that
 * case and leaves vanilla's own drips, fluids and rain alone.
 *
 * <p>Baseline: vanilla {@code ClientLevel.animateTick} visits two random blocks
 * per iteration, 667 iterations a tick, one within 16 blocks of the player and one
 * within 32. {@code ClientLevel.doAnimateTick} then spawns a fluid's warning drip on
 * 1 in 10 of those visits ({@link #VANILLA_DRIP_ODDS}). Water keeps that rate. Lava
 * drips on every visit, ten times the vanilla rate. Emission rides those same
 * visits, so it reads only the visited block and the one below it, adds no world
 * scan, and goes through {@code Level.addParticle}, which applies the player's
 * particle setting and the particle engine's caps.
 */
public final class UndersideDrips {
    private UndersideDrips() {}

    /** Vanilla spawns a fluid's warning drip on 1 in this many animate-tick visits. */
    public static final int VANILLA_DRIP_ODDS = 10;
    /** Lava drips on every visit: ten times vanilla's warning-drip rate. */
    public static final int LAVA_DRIP_ODDS = 1;
    /** Water keeps vanilla's warning-drip rate. */
    public static final int WATER_DRIP_ODDS = VANILLA_DRIP_ODDS;
    /** Vanilla's drip offset below a block's lower face. */
    static final double BELOW_FACE = 0.05;

    /** The drip for a liquid block whose underside meets {@code below}, or null when nothing drips. */
    public static SimpleParticleType particle(BlockState liquid, BlockState below) {
        if (!below.isAir()) return null;
        if (liquid.is(Blocks.LAVA)) return ParticleTypes.DRIPPING_LAVA;
        if (liquid.is(Blocks.WATER)) return ParticleTypes.DRIPPING_WATER;
        return null;
    }

    /** One drip in this many animate-tick visits. */
    public static int odds(SimpleParticleType particle) {
        return particle == ParticleTypes.DRIPPING_LAVA ? LAVA_DRIP_ODDS : WATER_DRIP_ODDS;
    }

    /** Height a drip appears at, just under the liquid block's lower face. */
    static double dripY(BlockPos liquid) {
        return liquid.getY() - BELOW_FACE;
    }

    /** Called for each client animate-tick visit, after vanilla's own handling of that block. */
    public static void animate(Level level, BlockPos pos, RandomSource random) {
        var state = level.getBlockState(pos);
        if (!state.is(Blocks.LAVA) && !state.is(Blocks.WATER)) return;
        var particle = particle(state, level.getBlockState(pos.below()));
        if (particle == null) return;
        int odds = odds(particle);
        if (odds > 1 && random.nextInt(odds) != 0) return;
        level.addParticle(particle,
            Mth.lerp(random.nextDouble(), pos.getX(), pos.getX() + 1), dripY(pos),
            Mth.lerp(random.nextDouble(), pos.getZ(), pos.getZ() + 1), 0, 0, 0);
    }
}
