package io.github.brooswitminecraft.dynamicatmosphere.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import com.mojang.logging.LogUtils;

/** Experimental GPU ray integration of a bounded CPU-generated density atlas, after opaque depth. */
final class WorldFogRayMarchRenderer extends RenderStateShard {
    private static final Logger LOG=LogUtils.getLogger();
    private static ShaderInstance shader;
    private static DynamicTexture density;
    private static TextureTarget depthCopy;
    private static RayMarchGrid grid;
    private static final RayMarchGrid.AtlasState atlasState=new RayMarchGrid.AtlasState();
    private static net.minecraft.client.multiplayer.ClientLevel gridLevel;
    private static io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.Snapshot gridConfig;
    private static long gridTick=Long.MIN_VALUE;
    private static boolean failed, reportedDraw, gridDirty=true;
    record Frame(RayMarchGrid grid, boolean rebuild) {}
    private static final RenderType DISPLAY=RenderType.create("dynamicatmosphere_ray_march",DefaultVertexFormat.POSITION,VertexFormat.Mode.QUADS,256,false,false,
        RenderType.CompositeState.builder().setShaderState(new ShaderStateShard(()->shader))
            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setDepthTestState(NO_DEPTH_TEST)
            .setWriteMaskState(COLOR_WRITE).setCullState(NO_CULL).setOutputState(MAIN_TARGET).createCompositeState(false));
    private WorldFogRayMarchRenderer(){super("dynamicatmosphere_ray_march",()->{},()->{});}
    static void register(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath("dynamicatmosphere","fog_ray_march"),DefaultVertexFormat.POSITION), loaded -> {shader=loaded;failed=false;reportedDraw=false;});
        }catch(java.io.IOException|RuntimeException|LinkageError error){shader=null;failed=true;LOG.warn("Experimental atmospheric ray-march shader unavailable; using slices",error);}
    }
    static boolean ready() {
        if(shader==null||failed||Minecraft.useShaderTransparency())return false;
        var target=Minecraft.getInstance().getMainRenderTarget();
        return target!=null&&target.width>0&&target.height>0&&target.getDepthTextureId()>0;
    }
    static Frame begin(net.minecraft.client.multiplayer.ClientLevel level,DynamicAtmosphereClientConfig.Snapshot config,double reach,AtmosphereVolumeGeometry.Point camera) {
        if(!ready())return null;
        int resolution=config.fogQuality().grid();long tick=level.getGameTime();
        boolean replace=grid==null||grid.n!=Math.clamp(resolution,32,96);
        boolean reposition=replace||!grid.samePlacement(resolution,reach,camera.x(),camera.y(),camera.z());
        // Snapshot the world-aligned field at game-tick rate, not render-frame rate.
        // Rotating the camera alone neither resamples nor uploads the density texture.
        boolean rebuild=gridDirty||replace||reposition||gridLevel!=level||!config.equals(gridConfig)||gridTick!=tick;
        if(rebuild){
            if(replace)grid=new RayMarchGrid(resolution,reach,camera.x(),camera.y(),camera.z());
            else {if(reposition)grid.reposition(reach,camera.x(),camera.y(),camera.z());grid.clear();}
            gridLevel=level;gridConfig=config;gridTick=tick;gridDirty=true;
        }
        return new Frame(grid,rebuild);
    }
    static void invalidateGrid(){gridDirty=true;}
    static boolean draw(RenderLevelStageEvent event,Frame frame,AtmosphereVolumeGeometry.Point camera,int steps,double reach) {
        RayMarchGrid volume=frame==null?null:frame.grid();
        if(!ready()||volume==null)return false;
        RenderTarget target=Minecraft.getInstance().getMainRenderTarget();
        ShaderInstance previous=RenderSystem.getShader();
        try {
            if(target.width<=0||target.height<=0||target.getDepthTextureId()<=0)return false;
            if(density==null||density.getPixels().getWidth()!=volume.atlasWidth||density.getPixels().getHeight()!=volume.atlasHeight) {
                if(density!=null)density.close();density=new DynamicTexture(volume.atlasWidth,volume.atlasHeight,true);
                atlasState.reset();gridDirty=true;
            }
            if(gridDirty) {
                var pixels=density.getPixels();
                // Sparse CPU atlas refresh: clear cells left behind and encode current contributions.
                // The GPU upload is still the whole texture, only on a world-field refresh.
                atlasState.refresh(volume,pixels::setPixelRGBA,density::upload);gridDirty=false;
            }
            if(depthCopy==null||depthCopy.width!=target.width||depthCopy.height!=target.height){
                if(depthCopy!=null)depthCopy.destroyBuffers();depthCopy=new TextureTarget(target.width,target.height,true,Minecraft.ON_OSX);
            }
            depthCopy.copyDepthFrom(target);target.bindWrite(false);
            shader.setSampler("DensitySampler",density.getId());shader.setSampler("SceneDepth",depthCopy.getDepthTextureId());
            shader.getUniform("InverseProjection").set(new Matrix4f(event.getProjectionMatrix()).invert());
            shader.getUniform("InverseModelView").set(new Matrix4f(event.getModelViewMatrix()).invert());
            shader.getUniform("GridOrigin").set((float)(volume.originX-camera.x()),(float)(volume.originY-camera.y()),(float)(volume.originZ-camera.z()));
            shader.getUniform("GridSize").set((float)volume.n);shader.getUniform("CellSize").set((float)volume.spacing);
            shader.getUniform("TilesAcross").set((float)volume.tilesAcross);shader.getUniform("MaxSteps").set(steps);shader.getUniform("Reach").set((float)reach);
            var vertices=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION);
            vertices.addVertex(-1,-1,0);vertices.addVertex(1,-1,0);vertices.addVertex(1,1,0);vertices.addVertex(-1,1,0);
            DISPLAY.draw(vertices.buildOrThrow());
            if(!reportedDraw){reportedDraw=true;LOG.info("Experimental atmospheric ray march active: grid {}^3, cell width {}, ray traversal cap {}",volume.n,volume.spacing,steps);}
            return true;
        }catch(RuntimeException|LinkageError error){atlasState.reset();gridDirty=true;failed=true;DynamicAtmosphereClientConfig.reportFogRayMarchReady(false);LOG.warn("Experimental ray-march failed; using slices",error);return false;}
        finally {target.bindWrite(false);DISPLAY.clearRenderState();RenderSystem.setShader(()->previous);}
    }
    static void close(){if(density!=null){density.close();density=null;}if(depthCopy!=null){depthCopy.destroyBuffers();depthCopy=null;}grid=null;atlasState.reset();gridLevel=null;gridConfig=null;gridDirty=true;gridTick=Long.MIN_VALUE;DynamicAtmosphereClientConfig.reportFogRayMarchReady(false);}
}
