package io.github.brooswitminecraft.dynamicatmosphere.clientmixin;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LevelRenderer.class)
public interface WorldLightViewAreaAccessor {
    @Accessor("viewArea") ViewArea atmosphere$viewArea();
}
