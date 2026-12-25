package io.github.brooswitminecraft.dynamicatmosphere.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.material.FogType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.slf4j.Logger;

/**
 * Client glue for built-in pitch-black darkness: decides whether it is active this frame, edits
 * the lightmap (called from {@code LightTextureDarknessMixin}), darkens atmosphere volumes and
 * fades the fog colour while the camera stands in pitch darkness. Render thread only.
 * Server lighting, mob spawning and world data are never touched.
 */
@EventBusSubscriber(modid = DynamicAtmosphereMod.MODID, value = Dist.CLIENT)
public final class PitchDarknessClient {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final float FOG_SECONDS = 0.35f;
    private static final int[] PIXELS = new int[PitchDarkness.LIGHTMAP_PIXELS];
    private static String yieldConfig;
    private static String yieldingTo;
    private static ClientLevel fogLevel;
    private static float fogFactor = 1f;
    private static long fogNanos;

    /**
     * Strength of the darkness for this frame, 0..1: 0 when the toggle is off, a listed lightmap
     * mod is loaded, the dimension forces a bright lightmap (the End), or there is no player;
     * reduced by Night Vision (or Conduit Power underwater) exactly as vanilla brightens.
     */
    public static float strength(float partialTick) {
        var minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        var player = minecraft.player;
        if (level == null || player == null || !active()) return 0f;
        if (level.effects().forceBrightLightmap()) return 0f;
        float vision = 0f;
        if (player.hasEffect(MobEffects.NIGHT_VISION)) {
            vision = GameRenderer.getNightVisionScale(player, partialTick);
        } else if (player.hasEffect(MobEffects.CONDUIT_POWER)) {
            vision = player.getWaterVision();
        }
        return 1f - Math.max(0f, Math.min(1f, vision));
    }

    /** Toggle on and no listed lightmap mod loaded. */
    public static boolean active() {
        return DynamicAtmosphereClientConfig.pitchBlackDarkness() && yieldingTo() == null;
    }

    /** First loaded mod id from {@code darkness.yieldToMods}, or null. Logged once per config value. */
    static String yieldingTo() {
        String configured = DynamicAtmosphereClientConfig.pitchBlackYieldToMods();
        if (!configured.equals(yieldConfig)) {
            yieldConfig = configured;
            yieldingTo = null;
            var mods = ModList.get();
            if (mods != null) {
                for (String id : PitchDarkness.modIds(configured)) {
                    if (mods.isLoaded(id)) {
                        yieldingTo = id;
                        break;
                    }
                }
            }
            if (yieldingTo != null) {
                LOGGER.info("[Dynamic Atmosphere] Built-in pitch-black darkness is off because '{}' is loaded (darkness.yieldToMods)", yieldingTo);
            }
        }
        return yieldingTo;
    }

    /** Called by the lightmap mixin after vanilla filled the pixels and before they are uploaded. */
    public static void darkenLightmap(NativeImage image, float partialTick) {
        float strength = strength(partialTick);
        if (strength <= 0f || image.getWidth() != PitchDarkness.LEVELS || image.getHeight() != PitchDarkness.LEVELS) return;
        for (int sky = 0; sky < PitchDarkness.LEVELS; sky++) {
            for (int block = 0; block < PitchDarkness.LEVELS; block++) {
                PIXELS[sky * PitchDarkness.LEVELS + block] = image.getPixelRGBA(block, sky);
            }
        }
        PitchDarkness.darkenLightmap(PIXELS, strength);
        for (int sky = 0; sky < PitchDarkness.LEVELS; sky++) {
            for (int block = 0; block < PitchDarkness.LEVELS; block++) {
                image.setPixelRGBA(block, sky, PIXELS[sky * PitchDarkness.LEVELS + block]);
            }
        }
    }

    /** Packed (block << 4 | sky) light at a position, or -1 when its chunk is not loaded. */
    static int sample(ClientLevel level, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos) || !level.isLoaded(pos)) return -1;
        int vanilla=sampleVanilla(level,pos);
        if(vanilla<0 || DynamicAtmosphereClientConfig.dynamicAtmosphereIllumination()==DynamicAtmosphereClientConfig.AtmosphereIllumination.OFF)return vanilla;
        return Math.max(vanilla>>4,DynamicIlluminationClient.light(level,pos))<<4 | (vanilla&15);
    }

    static int sampleVanilla(ClientLevel level,BlockPos pos) {
        if(level.isOutsideBuildHeight(pos)||!level.isLoaded(pos))return -1;
        return level.getBrightness(LightLayer.BLOCK,pos)<<4 | level.getBrightness(LightLayer.SKY,pos);
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void fogColor(ViewportEvent.ComputeFogColor event) {
        var minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        long now = System.nanoTime();
        float elapsed = fogNanos == 0 ? 0f : (now - fogNanos) / 1.0e9f;
        fogNanos = now;
        float target = 1f;
        if (level != null && DynamicAtmosphereClientConfig.pitchBlackFog()
            && event.getCamera().getFluidInCamera() == FogType.NONE) {
            float strength = strength((float) event.getPartialTick());
            int light = strength > 0f ? sample(level, event.getCamera().getBlockPosition()) : -1;
            if (light >= 0) target = PitchDarkness.lightFactor(light >> 4, light & 15, strength);
        }
        if (level != fogLevel) {
            fogLevel = level;
            fogFactor = target;
        } else {
            fogFactor = PitchDarkness.approach(fogFactor, target, elapsed, FOG_SECONDS);
        }
        float red=event.getRed()*fogFactor,green=event.getGreen()*fogFactor,blue=event.getBlue()*fogFactor;
        if(level!=null && event.getCamera().getFluidInCamera()==FogType.NONE) {
            int incident=WorldFogIllumination.camera(level,event.getCamera().getBlockPosition()).rgb();
            if(incident!=0) {
                int color=FogLightColor.apply(Math.round(red*255)<<16|Math.round(green*255)<<8|Math.round(blue*255),
                    incident,DynamicAtmosphereClientConfig.fogColorAbsorption());
                red=((color>>16)&255)/255f;green=((color>>8)&255)/255f;blue=(color&255)/255f;
            }
        }
        if(fogFactor<0.999f || red!=event.getRed() || green!=event.getGreen() || blue!=event.getBlue()) {
            event.setRed(red);event.setGreen(green);event.setBlue(blue);
        }
    }

    private PitchDarknessClient() { }
}
