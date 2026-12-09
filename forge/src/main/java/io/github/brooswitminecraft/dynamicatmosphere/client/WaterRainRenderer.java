package io.github.brooswitminecraft.dynamicatmosphere.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.brooswitminecraft.dynamicatmosphere.WaterRain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import java.util.ArrayList;

final class WaterRainRenderer extends RenderStateShard {
    private static final RenderType RAIN = RenderType.create("dynamicatmosphere_water_rain",
        DefaultVertexFormat.POSITION_TEX_COLOR,VertexFormat.Mode.QUADS,65536,false,true,
        RenderType.CompositeState.builder().setShaderState(new ShaderStateShard(net.minecraft.client.renderer.GameRenderer::getPositionTexColorShader))
            .setTextureState(new TextureStateShard(ResourceLocation.withDefaultNamespace("textures/environment/rain.png"),false,false))
            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
            .setWriteMaskState(COLOR_WRITE).setOutputState(WEATHER_TARGET).createCompositeState(false));

    private record Span(int x, int z, int bottom, int top) {}
    private static final ArrayList<Span> spans = new ArrayList<>();
    private static BlockPos lastCenter;
    private static long lastTick;

    static void clear() { spans.clear(); lastCenter = null; }

    private static void gather(ClientLevel level, BlockPos center, int radius) {
        spans.clear();
        var probe = new BlockPos.MutableBlockPos();
        int low = Math.max(level.getMinBuildHeight(),center.getY()-16);
        int high = Math.min(level.getMaxBuildHeight()-1,center.getY()+16);
        for (int x=center.getX()-radius; x<=center.getX()+radius; x++) {
            for (int z=center.getZ()-radius; z<=center.getZ()+radius; z++) {
                var chunk = level.getChunkSource().getChunkNow(x >> 4,z >> 4);
                if (chunk == null) continue;
                var layers = WaterRain.cloudLayers(chunk,x,z);
                int highestCloud = layers.length() == 0 ? level.getMinBuildHeight()-1
                    : level.getMinBuildHeight()+(layers.length()-1)*4;
                int top = Math.min(high,Math.max(highestCloud,chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x & 15,z & 15)));
                if (top < low) continue;
                boolean wet = WaterRain.at(chunk,probe.set(x,top,z));
                int ceiling = top+1;
                for (int y=top; y>=low; y--) {
                    var section = chunk.getSection(chunk.getSectionIndex(y));
                    boolean cloudBase = (y & 3) == 0 && layers.get((y-level.getMinBuildHeight()) >> 2);
                    var state = section.getBlockState(x & 15,y & 15,z & 15);
                    if (state.isAir()) {
                        if (cloudBase && !wet) {
                            wet = true;
                            ceiling = y;
                        }
                        continue;
                    }
                    if (wet && ceiling > y+1) spans.add(new Span(x,z,y+1,ceiling));
                    wet = state.is(Blocks.WATER);
                    ceiling = y;
                }
                if (wet && ceiling > low) spans.add(new Span(x,z,low,ceiling));
            }
        }
    }

    static void render(RenderLevelStageEvent event, ClientLevel level) {
        var eye = event.getCamera().getPosition();
        var center = event.getCamera().getBlockPosition();
        int radius = Minecraft.useFancyGraphics() ? 10 : 5;
        long tick = level.getGameTime();
        if (lastTick != tick || !center.equals(lastCenter)) {
            gather(level,center,radius);
            lastCenter = center.immutable();
            lastTick = tick;
        }
        if (spans.isEmpty()) return;
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        var out = buffers.getBuffer(RAIN);
        float time = (tick & 1023) + event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (var span : spans) {
            double x = span.x+.5-eye.x, z = span.z+.5-eye.z;
            double distance = Math.hypot(x,z);
            if (distance > radius+.5) continue;
            double sideX = distance < .001 ? .5 : -.5*z/distance;
            double sideZ = distance < .001 ? 0 : .5*x/distance;
            float alpha = (float)(.8*(1-distance*distance/((radius+1)*(radius+1))));
            float scroll = time*.125f + ((span.x*31 ^ span.z*17) & 127)/128f;
            edge(out,x,z,sideX,sideZ,span.bottom-eye.y,span.bottom*.25f+scroll,alpha,false);
            edge(out,x,z,sideX,sideZ,span.top-eye.y,span.top*.25f+scroll,alpha,true);
        }
        buffers.endBatch(RAIN);
    }

    private static void edge(VertexConsumer out,double x,double z,double sx,double sz,double y,float v,float a,boolean reverse) {
        float side = reverse ? -1 : 1;
        out.addVertex((float)(x+side*sx),(float)y,(float)(z+side*sz)).setUv(reverse?0:1,v).setColor(1f,1f,1f,a);
        out.addVertex((float)(x-side*sx),(float)y,(float)(z-side*sz)).setUv(reverse?1:0,v).setColor(1f,1f,1f,a);
    }

    private WaterRainRenderer() { super("dynamicatmosphere_water_rain", () -> {}, () -> {}); }
}
