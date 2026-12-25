package io.github.brooswitminecraft.dynamicatmosphere.clientmixin;

import io.github.brooswitminecraft.dynamicatmosphere.WorldIlluminationConfig.Mode;
import io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldIlluminationClient;
import io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldLightField;
import io.github.brooswitminecraft.dynamicatmosphere.client.lighting.TerrainColorSamples;
import io.github.brooswitminecraft.dynamicatmosphere.client.DynamicIlluminationClient;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

/** Standard terrain model path: preserve model tint/AO, alter only the light/color inputs. */
@Mixin(ModelBlockRenderer.class)
public abstract class WorldTerrainLightingMixin {
    @ModifyArgs(method="putQuadData",at=@At(value="INVOKE",target="Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;[FFFFF[IIZ)V"))
    private void atmosphere$worldLighting(Args args, BlockAndTintGetter level,BlockState state,BlockPos pos,
            VertexConsumer consumer,PoseStack.Pose pose,BakedQuad quad,float b0,float b1,float b2,float b3,int l0,int l1,int l2,int l3,int overlay) {
        var first=WorldIlluminationClient.sample(level,pos);
        if(first.mode()==Mode.VANILLA) return;
        boolean replace=first.mode()==Mode.REPLACEMENT;
        if(replace&&!first.complete()) return;
        int[] original=quad.getVertices();
        if(original.length==0||original.length%8!=0) return;
        var face=new TerrainColorSamples.Face(pos,quad.getDirection(),p->{
            var sample=WorldIlluminationClient.sample(level,p);
            int block=sample.blockColors()?sample.blockRgb():WorldLightField.neutral(sample.blockRgb());
            int sky=sample.skyComplete()?(sample.skyColors()?sample.skyRgb():WorldLightField.neutral(sample.skyRgb())):0;
            int dynamic=DynamicIlluminationClient.terrainColor(level,p);
            if(!sample.dynamicColors())dynamic=WorldLightField.neutral(dynamic);
            int base=sample.blockColors()?sample.baseBlockRgb():WorldLightField.neutral(sample.baseBlockRgb());
            return new TerrainColorSamples.Lighting(WorldLightField.max(WorldLightField.max(block,sky),dynamic),WorldLightField.max(WorldLightField.max(base,sky),dynamic),sample.complete());
        });
        int[] colored=null;
        for(int i=0;i<original.length;i+=8) {
            var at=face.vertex(Float.intBitsToFloat(original[i]),Float.intBitsToFloat(original[i+1]),Float.intBitsToFloat(original[i+2]));
            if(replace&&!at.complete()) return; // all four vertices need complete custom coverage
            int strength=WorldLightField.intensity(at.baseRgb());
            float modulation=replace||!at.complete()||strength==0?1:Math.min(1,WorldLightField.intensity(at.rgb())/(float)strength);
            int tint=TerrainColorSamples.multiplyRgba(original[i+3],at.rgb(),replace,modulation);
            if(tint!=original[i+3]) { if(colored==null)colored=original.clone();colored[i+3]=tint; }
        }
        if(colored!=null) args.set(1,new BakedQuad(colored,quad.getTintIndex(),quad.getDirection(),quad.getSprite(),quad.isShade(),quad.hasAmbientOcclusion()));
        if(replace) { int full=LightTexture.pack(15,15); args.set(7,new int[]{full,full,full,full}); }
    }
}
