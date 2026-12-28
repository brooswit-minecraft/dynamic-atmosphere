package io.github.brooswitminecraft.dynamicatmosphere.client;

import net.minecraft.world.phys.Vec3;

/** A tiny transverse ripple, never an invented buoyancy or extra simulation force. */
final class WispMotion {
    private WispMotion() {}

    static Vec3 velocity(Vec3 flow, double phase, int age) {
        double magnitude = flow.length();
        double angle = phase + age * 0.22;
        if (magnitude < 1.0e-5) {
            // Just a local oscillation when there is no sampled current.
            return new Vec3(Math.sin(angle) * .006, Math.cos(angle) * .003, Math.cos(angle + phase) * .006);
        }
        Vec3 direction = flow.scale(1 / magnitude);
        Vec3 lateral = Math.abs(direction.y) < .9 ? direction.cross(new Vec3(0, 1, 0))
            : direction.cross(new Vec3(1, 0, 0));
        lateral = lateral.normalize();
        double speed = .015 + .055 * Math.sqrt(Math.min(1, magnitude));
        return direction.scale(speed).add(lateral.scale(.010 * Math.sin(angle)));
    }

    static float opacity(float baseAlpha, int age, int lifetime) {
        if (lifetime <= 0) return 0;
        return baseAlpha * Math.clamp(Math.min(age / 5f, (lifetime - age) / 8f), 0, 1);
    }
}
