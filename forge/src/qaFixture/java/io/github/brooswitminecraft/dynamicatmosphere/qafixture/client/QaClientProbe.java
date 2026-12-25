package io.github.brooswitminecraft.dynamicatmosphere.qafixture.client;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGridLayout;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.client.AtmosphereClientCache;
import io.github.brooswitminecraft.dynamicatmosphere.client.PitchDarknessClient;
import io.github.brooswitminecraft.dynamicatmosphere.client.AtmosphereClientSession;
import io.github.brooswitminecraft.dynamicatmosphere.qafixture.Hidden;
import io.github.brooswitminecraft.dynamicatmosphere.qafixture.ProbeLine;
import io.github.brooswitminecraft.dynamicatmosphere.qafixture.QaFixtureMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code /qafixtureclient probe [radius]}: client-only, read-only. Lists every atmosphere material
 * the client holds in the 4-block cells around the player's eyes (radius 1 = 3x3x3 cells), each
 * marked self-lit (Glow Gas, left as is) or non-emissive (darkened by the light at that cell), so a
 * faint volume left in a pitch-black scene can be identified. Near the camera volumes draw at this
 * base cell size; coarse distant volumes take the brightest of several points instead.
 */
@EventBusSubscriber(modid = QaFixtureMod.MOD_ID, value = Dist.CLIENT)
public final class QaClientProbe {
    public static final String ROOT = "qafixtureclient";
    private static final int MAX_LINES = 16;
    private static long automaticTick,automaticFrame;
    @SubscribeEvent public static void automaticLightFrame(net.neoforged.neoforge.client.event.RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("dynamicatmosphere.qa.lightTimeline"))return;
        var mc=Minecraft.getInstance();var level=mc.level;
        if(level==null||mc.player==null||!mc.gameRenderer.getMainCamera().isInitialized()||++automaticFrame%3!=0)return;
        var pos=mc.gameRenderer.getMainCamera().getBlockPosition();
        var block=io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldIlluminationClient.sample(level,pos);
        System.out.printf(java.util.Locale.ROOT,"ILLUMINATION TIMELINE interpolation=%s fraction=%.4f flicker=%s propagation=%s dynamic=%06x static=%06x/%06x complete=%s pos=%s%n",DynamicAtmosphereClientConfig.dynamicLightInterpolation(),io.github.brooswitminecraft.dynamicatmosphere.client.DynamicIlluminationClient.interpolationFraction(),DynamicAtmosphereClientConfig.lightFlicker(),DynamicAtmosphereClientConfig.dynamicLightPropagation(),io.github.brooswitminecraft.dynamicatmosphere.client.DynamicIlluminationClient.color(level,pos),block.blockRgb(),block.baseBlockRgb(),block.complete(),pos.toShortString());
    }
    /** Test-only opt-in for software-rendered clients where keyboard chat input may be delayed.
     * Samples the actual joined world's renderer state, not a synthetic field or screenshot. */
    @SubscribeEvent public static void automaticProbe(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        if(!Boolean.getBoolean("dynamicatmosphere.qa.autoLightProbe"))return;
        var mc=Minecraft.getInstance();var level=mc.level;
        if(level==null||mc.player==null||!mc.gameRenderer.getMainCamera().isInitialized()||++automaticTick%20!=0)return;
        System.out.println(illuminationReport(mc,level));
        var eyes=mc.gameRenderer.getMainCamera().getBlockPosition();
        var lines=new ArrayList<String>();float strength=PitchDarknessClient.strength(1f);
        AtmosphereClientSession vapor=Hidden.VAPOR_SESSION.read();
        list(lines,level,eyes,0,strength,"VAPOR",false,vapor.cache());
        Map<?,?> materials=Hidden.MATERIAL_SESSIONS.read();
        for(var entry:materials.entrySet()) {
            String name=Hidden.MATERIAL_NAME.readFrom(entry.getKey());
            boolean selfLit=Hidden.MATERIAL_SELF_LIT.<Boolean>readFrom(entry.getKey());
            list(lines,level,eyes,0,strength,name,selfLit,Hidden.MATERIAL_CACHE.readFrom(entry.getValue()));
        }
        for(String line:lines)System.out.println("ILLUMINATION MATERIAL "+line);
    }

    @SubscribeEvent
    public static void registerCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(ROOT)
            .then(Commands.literal("illumination").executes(context -> illumination(context.getSource())))
            .then(Commands.literal("probe")
                .executes(context -> probe(context.getSource(), 1))
                .then(Commands.argument("radius", IntegerArgumentType.integer(0, 4))
                    .executes(context -> probe(context.getSource(),
                        IntegerArgumentType.getInteger(context, "radius"))))));
    }

    private static int illumination(CommandSourceStack source) {
        var mc=Minecraft.getInstance();
        var level=mc.level;if(level==null||mc.player==null)return 0;
        send(source,illuminationReport(mc,level));return 1;
    }

    private static String illuminationReport(Minecraft mc,ClientLevel level) {
        var p=mc.gameRenderer.getMainCamera().getBlockPosition();
        var staticLight=io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldIlluminationClient.sample(level,p);
        int d=io.github.brooswitminecraft.dynamicatmosphere.client.DynamicIlluminationClient.light(level,p);
        int rgb=io.github.brooswitminecraft.dynamicatmosphere.client.DynamicIlluminationClient.color(level,p);
        var fog=io.github.brooswitminecraft.dynamicatmosphere.client.WorldFogIllumination.camera(level,p);
        int nativePacked=net.minecraft.client.renderer.LightTexture.pack(level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK,p),level.getBrightness(net.minecraft.world.level.LightLayer.SKY,p));
        int terrainPacked=io.github.brooswitminecraft.dynamicatmosphere.client.DynamicIlluminationClient.packed(level,p,nativePacked);
        return String.format("ILLUMINATION VISUAL mode=%s block=%06x/%s sky=%06x/%s dynamic=%d/%06x fog=%d/%06x native=%x terrain=%x fps=%d",
            staticLight.mode(),staticLight.blockRgb(),staticLight.blockComplete(),staticLight.skyRgb(),staticLight.skyComplete(),d,rgb,
            fog.dynamicBrightness(),fog.rgb(),nativePacked,terrainPacked,mc.getFps());
    }

    private static int probe(CommandSourceStack source, int radius) {
        var minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        var player = minecraft.player;
        if (level == null || player == null) return 0;
        float strength = PitchDarknessClient.strength(1f);
        String yieldingTo = Hidden.DARKNESS_YIELDING_TO.read();
        BlockPos eyes = BlockPos.containing(player.getEyePosition());
        String state = !DynamicAtmosphereClientConfig.pitchBlackDarkness() ? "toggle off"
            : yieldingTo != null ? "off, yielding to " + yieldingTo
            : level.effects().forceBrightLightmap() ? "off in this dimension"
            : "on";
        send(source, "Pitch-black probe at " + eyes.toShortString()
            + ": darkness " + state + ", strength " + Math.round(strength * 100f) + "%");
        var lines = new ArrayList<String>();
        AtmosphereClientSession vapor = Hidden.VAPOR_SESSION.read();
        list(lines, level, eyes, radius, strength, "VAPOR", false, vapor.cache());
        Map<?, ?> materials = Hidden.MATERIAL_SESSIONS.read();
        for (var entry : materials.entrySet()) {
            String name = Hidden.MATERIAL_NAME.readFrom(entry.getKey());
            boolean selfLit = Hidden.MATERIAL_SELF_LIT.<Boolean>readFrom(entry.getKey());
            AtmosphereClientCache cache = Hidden.MATERIAL_CACHE.readFrom(entry.getValue());
            list(lines, level, eyes, radius, strength, name, selfLit, cache);
        }
        if (lines.isEmpty()) send(source, "No atmosphere material within " + radius + " cell(s).");
        for (int i = 0; i < Math.min(MAX_LINES, lines.size()); i++) send(source, lines.get(i));
        if (lines.size() > MAX_LINES) send(source, "... and " + (lines.size() - MAX_LINES) + " more");
        return lines.size();
    }

    private static void list(List<String> lines, ClientLevel level, BlockPos eyes, int radius, float strength,
                             String material, boolean selfLit, AtmosphereClientCache cache) {
        int cx = AtmosphereGridLayout.cellCoordinate(eyes.getX());
        int cy = AtmosphereGridLayout.cellCoordinate(eyes.getY());
        int cz = AtmosphereGridLayout.cellCoordinate(eyes.getZ());
        int size = AtmosphereGridLayout.CELL_SIZE;
        for (int dx = -radius; dx <= radius; dx++) for (int dy = -radius; dy <= radius; dy++) for (int dz = -radius; dz <= radius; dz++) {
            var cell = new AtmosphereClientCache.Cell(cx + dx, cy + dy, cz + dz);
            int amount = Hidden.STORED_AMOUNT.<Integer>readFrom(cache, cell);
            if (amount <= 0) continue;
            var centre = new BlockPos(cell.x() * size + size / 2, cell.y() * size + size / 2, cell.z() * size + size / 2);
            int light = Hidden.LIGHT_SAMPLE.<Integer>read(level, centre);
            lines.add(ProbeLine.describe(material, selfLit, amount, light, strength,
                QaClientProbe::lightFactor) + ", cell centre " + centre.toShortString());
        }
    }

    private static float lightFactor(int blockLevel, int skyLevel, float strength) {
        return Hidden.LIGHT_FACTOR.<Float>read(blockLevel, skyLevel, strength);
    }

    private static void send(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
    }

    private QaClientProbe() { }
}
