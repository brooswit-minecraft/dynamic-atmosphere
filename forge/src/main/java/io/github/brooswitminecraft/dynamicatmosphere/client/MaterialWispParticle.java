package io.github.brooswitminecraft.dynamicatmosphere.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.phys.Vec3;

/** Neutral soft sprite colored by the exact live material palette. No server particle spawn. */
final class MaterialWispParticle extends TextureSheetParticle {
    private final double phase;
    private float baseAlpha;
    private boolean selfLit;
    private boolean configured;

    MaterialWispParticle(ClientLevel level, double x, double y, double z, SpriteSet sprites) {
        super(level, x, y, z);
        pickSprite(sprites);
        phase = random.nextDouble() * Math.PI * 2;
        lifetime = 20 + random.nextInt(11);
        quadSize = .065f + random.nextFloat() * .065f;
        baseAlpha = .16f + random.nextFloat() * .10f;
        alpha = 0;
        gravity = 0;
        hasPhysics = false; // one bounded point/collision check per tick below, no physics search
    }

    void configure(float red, float green, float blue, boolean selfLit) {
        setColor(red, green, blue);
        this.selfLit = selfLit;
        configured = true;
    }

    @Override public ParticleRenderType getRenderType() { return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT; }
    @Override protected int getLightColor(float partialTick) {
        return selfLit ? LightTexture.FULL_BRIGHT : super.getLightColor(partialTick);
    }

    @Override public void tick() {
        xo = x; yo = y; zo = z;
        if (!configured || ++age >= lifetime || !MomentumParticles.activeIn(level)) {
            remove(); return;
        }
        Vec3 flow = MomentumParticles.currentAt(level, x, y, z);
        Vec3 v = WispMotion.velocity(flow, phase, age);
        double nx = x + v.x, ny = y + v.y, nz = z + v.z;
        if (!MomentumParticles.openPoint(level, nx, ny, nz)) { remove(); return; }
        setPos(nx, ny, nz);
        // Slow, subtle rotation is independent of the direction of drift.
        oRoll = roll;
        roll = .13f * (float)Math.sin(phase + age * .10);
        alpha = WispMotion.opacity(baseAlpha, age, lifetime);
    }
}
