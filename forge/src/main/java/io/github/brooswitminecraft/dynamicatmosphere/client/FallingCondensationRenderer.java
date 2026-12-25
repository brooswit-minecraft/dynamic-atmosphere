package io.github.brooswitminecraft.dynamicatmosphere.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.brooswitminecraft.dynamicatmosphere.FallingCondensation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;

/** A falling drop as a small cube of its own liquid's still texture. */
final class FallingCondensationRenderer extends EntityRenderer<FallingCondensation> {
    private static final float HALF = 0.125F;

    FallingCondensationRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public ResourceLocation getTextureLocation(FallingCondensation drop) {
        return TextureAtlas.LOCATION_BLOCKS;
    }

    @Override
    public void render(FallingCondensation drop, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light) {
        var fluid = drop.liquidState().getFluidState();
        if (fluid.isEmpty()) return;
        var look = IClientFluidTypeExtensions.of(fluid);
        var sprite = Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(look.getStillTexture());
        int color = look.getTintColor(fluid, drop.level(), drop.blockPosition());
        int shine = fluid.getFluidType().getLightLevel() > 0 ? LightTexture.FULL_BRIGHT : light;
        var out = buffers.getBuffer(RenderType.entityTranslucentCull(TextureAtlas.LOCATION_BLOCKS));
        for (var face : Direction.values()) side(out, pose.last(), face, sprite, color, shine);
        super.render(drop, yaw, partialTick, pose, buffers, light);
    }

    private static void side(VertexConsumer out, PoseStack.Pose pose, Direction face, TextureAtlasSprite sprite, int color, int light) {
        // Two axes across the face, ordered so that every side is wound outwards.
        var normal = face.step();
        var right = (face.getAxis().isVertical() ? Direction.EAST : face.getCounterClockWise()).step();
        var up = new org.joml.Vector3f(normal).cross(right);
        for (int corner = 0; corner < 4; corner++) {
            int a = corner == 1 || corner == 2 ? 1 : -1, b = corner >= 2 ? 1 : -1;
            out.addVertex(pose, HALF * (normal.x + a * right.x + b * up.x), HALF * (1 + normal.y + a * right.y + b * up.y),
                    HALF * (normal.z + a * right.z + b * up.z))
                .setColor(color)
                .setUv(sprite.getU(a > 0 ? 0.625F : 0.375F), sprite.getV(b > 0 ? 0.375F : 0.625F))
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(pose, normal.x, normal.y, normal.z);
        }
    }
}
