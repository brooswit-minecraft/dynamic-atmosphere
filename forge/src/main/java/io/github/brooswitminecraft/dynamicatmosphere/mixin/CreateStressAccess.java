package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Optional target. The fields hold the network totals synchronized to each kinetic block entity. */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.kinetics.base.KineticBlockEntity", remap = false)
public interface CreateStressAccess {
    @Accessor(value = "stress", remap = false)
    float dynamicatmosphere$currentStress();

    @Accessor(value = "capacity", remap = false)
    float dynamicatmosphere$stressCapacity();
}
