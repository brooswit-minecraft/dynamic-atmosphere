package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.OreEssences;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;

/**
 * A small glowing speck of its essence color, now and then, on an open face of an ore block. It
 * rides vanilla's random animate-tick visits, so nothing is scanned, and it changes no light level.
 */
public final class OreGlints {
    private OreGlints() {}

    public static void animate(ClientLevel level, BlockPos pos, RandomSource random) {
        // The roll comes first: most visits stop here without reading a block or a tag.
        if (random.nextInt(OreEssences.GLINT_ODDS) != 0 || !DynamicAtmosphereClientConfig.oreGlints()) return;
        var color = OreEssences.color(level.getBlockState(pos), random);
        if (color == null) return;
        var face = Direction.getRandom(random);
        if (!level.getBlockState(pos.relative(face)).isAir()) return;
        var game = Minecraft.getInstance();
        var setting = game.options.particles().get();
        if (setting == ParticleStatus.MINIMAL || setting == ParticleStatus.DECREASED && random.nextBoolean()) return;
        double x = pos.getX() + along(face.getStepX(), random);
        double y = pos.getY() + along(face.getStepY(), random);
        double z = pos.getZ() + along(face.getStepZ(), random);
        var glint = game.particleEngine.createParticle(ParticleTypes.GLOW, x, y, z, 0, 0, 0);
        if (glint == null) return;
        glint.setColor(OreEssences.channel(color, 16), OreEssences.channel(color, 8), OreEssences.channel(color, 0));
        glint.setParticleSpeed(face.getStepX() * 0.004, face.getStepY() * 0.004, face.getStepZ() * 0.004);
        glint.setLifetime(24 + random.nextInt(16));
        glint.scale(0.6f);
    }

    /** Just outside the face on its own axis, anywhere along the block on the other two. */
    private static double along(int step, RandomSource random) {
        return step == 0 ? random.nextDouble() : step > 0 ? 1.06 : -0.06;
    }
}
