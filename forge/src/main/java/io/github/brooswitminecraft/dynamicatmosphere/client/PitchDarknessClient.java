package io.github.brooswitminecraft.dynamicatmosphere.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGridLayout;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.material.FogType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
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
        return level.getBrightness(LightLayer.BLOCK, pos) << 4 | level.getBrightness(LightLayer.SKY, pos);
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
        if (fogFactor >= 0.999f) return;
        event.setRed(event.getRed() * fogFactor);
        event.setGreen(event.getGreen() * fogFactor);
        event.setBlue(event.getBlue() * fogFactor);
    }

    private static final int PROBE_LINES = 16;

    /**
     * {@code /dynamicatmosphereclient probe [radius]}: client-only, read-only. Lists every
     * atmosphere material the client holds in the 4-block cells around the player's eyes
     * (radius 1 = 3x3x3 cells), each marked self-lit (Glow Gas, left as is) or non-emissive
     * (darkened by the light at that cell), so a faint volume left in a pitch-black scene can be
     * identified. Near the camera volumes draw at this base cell size; coarse distant volumes
     * take the brightest of several points instead.
     */
    @SubscribeEvent
    public static void registerCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("dynamicatmosphereclient")
            .then(Commands.literal("probe")
                .executes(context -> probe(context.getSource(), 1))
                .then(Commands.argument("radius", IntegerArgumentType.integer(0, 4))
                    .executes(context -> probe(context.getSource(),
                        IntegerArgumentType.getInteger(context, "radius"))))));
    }

    private static int probe(CommandSourceStack source, int radius) {
        var minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        var player = minecraft.player;
        if (level == null || player == null) return 0;
        float strength = strength(1f);
        BlockPos eyes = BlockPos.containing(player.getEyePosition());
        String state = !DynamicAtmosphereClientConfig.pitchBlackDarkness() ? "toggle off"
            : yieldingTo() != null ? "off, yielding to " + yieldingTo()
            : level.effects().forceBrightLightmap() ? "off in this dimension"
            : "on";
        source.sendSuccess(() -> Component.literal("Pitch-black probe at " + eyes.toShortString()
            + ": darkness " + state + ", strength " + Math.round(strength * 100f) + "%"), false);
        int cx = AtmosphereGridLayout.cellCoordinate(eyes.getX());
        int cy = AtmosphereGridLayout.cellCoordinate(eyes.getY());
        int cz = AtmosphereGridLayout.cellCoordinate(eyes.getZ());
        int size = AtmosphereGridLayout.CELL_SIZE;
        var lines = new java.util.ArrayList<String>();
        AtmosphereClient.forEachCache((material, cache) -> {
            for (int dx = -radius; dx <= radius; dx++) for (int dy = -radius; dy <= radius; dy++) for (int dz = -radius; dz <= radius; dz++) {
                var cell = new AtmosphereClientCache.Cell(cx + dx, cy + dy, cz + dz);
                int amount = cache.storedAmount(cell);
                if (amount <= 0) continue;
                var centre = new BlockPos(cell.x() * size + size / 2, cell.y() * size + size / 2, cell.z() * size + size / 2);
                lines.add(PitchDarkness.describe(material.name(), material.selfLit(), amount,
                    sample(level, centre), strength) + ", cell centre " + centre.toShortString());
            }
        });
        if (lines.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No atmosphere material within " + radius + " cell(s)."), false);
        }
        for (int i = 0; i < Math.min(PROBE_LINES, lines.size()); i++) {
            String line = lines.get(i);
            source.sendSuccess(() -> Component.literal(line), false);
        }
        if (lines.size() > PROBE_LINES) {
            int more = lines.size() - PROBE_LINES;
            source.sendSuccess(() -> Component.literal("... and " + more + " more"), false);
        }
        return lines.size();
    }

    private PitchDarknessClient() { }
}
