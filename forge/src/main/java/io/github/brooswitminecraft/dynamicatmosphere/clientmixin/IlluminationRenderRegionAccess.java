package io.github.brooswitminecraft.dynamicatmosphere.clientmixin;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
@Mixin(RenderChunkRegion.class)
public interface IlluminationRenderRegionAccess {
    @Accessor("level") Level dynamicAtmosphere$level();
}
