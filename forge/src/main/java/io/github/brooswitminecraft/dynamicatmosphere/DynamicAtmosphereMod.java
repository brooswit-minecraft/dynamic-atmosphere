package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.logging.LogUtils;
import io.github.brooswitminecraft.dynamicatmosphere.engine.EngineInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.Optional;

/**
 * The mod's NeoForge entry point. The engine reference remains the packaging
 * proof; the Forge adapter owns the bounded server material grids and their
 * NeoForge event integration.
 */
@Mod(DynamicAtmosphereMod.MODID)
public class DynamicAtmosphereMod {

    public static final String MODID = "dynamicatmosphere";

    private static final Logger LOGGER = LogUtils.getLogger();
    private static volatile ForgeAtmospherePrototype prototype;

    public DynamicAtmosphereMod(IEventBus modEventBus, ModContainer modContainer) {
        // MINECRAFT-21: run the configVersion check BEFORE registerConfig, which is where
        // NeoForge's ConfigTracker actually reads the file from disk. See ConfigVersionGuard.
        ConfigVersionGuard.applyVersionInvalidation(FMLPaths.CONFIGDIR.get(),
            DynamicAtmosphereServerConfig.FILE_NAME, DynamicAtmosphereServerConfig.CURRENT_VERSION);
        ConfigVersionGuard.applyVersionInvalidation(FMLPaths.CONFIGDIR.get(),
            DynamicAtmosphereClientConfig.FILE_NAME, DynamicAtmosphereClientConfig.CURRENT_VERSION);
        modContainer.registerConfig(ModConfig.Type.SERVER, DynamicAtmosphereServerConfig.SPEC,
            DynamicAtmosphereServerConfig.FILE_NAME);
        modContainer.registerConfig(ModConfig.Type.CLIENT, DynamicAtmosphereClientConfig.SPEC,
            DynamicAtmosphereClientConfig.FILE_NAME);
        modContainer.registerConfig(ModConfig.Type.CLIENT, WorldIlluminationConfig.SPEC, "dynamicatmosphere-world-light-client.toml");
        modEventBus.addListener(DynamicAtmosphereServerConfig::onLoading);
        modEventBus.addListener(DynamicAtmosphereServerConfig::onReloading);
        modEventBus.addListener(DynamicAtmosphereServerConfig::onUnloading);
        modEventBus.addListener(DynamicAtmosphereClientConfig::onLoading);
        modEventBus.addListener(DynamicAtmosphereClientConfig::onReloading);
        modEventBus.addListener(DynamicAtmosphereClientConfig::onUnloading);
        LOGGER.info("[{}] engine module reachable: {}", MODID, EngineInfo.DESCRIPTION);
        // Deferred to FMLCommonSetupEvent: NeoForgeMod.LAVA_TYPE's registry is not yet
        // populated during mod construction, and FluidInteractionRegistry.addInteraction
        // resolves it eagerly (NeoForgeMod.LAVA_TYPE.value()), not lazily.
        modEventBus.addListener((FMLCommonSetupEvent event) -> LavaIceInteractions.register());
        modEventBus.addListener(AtmosphereNetwork::register);
        DynamicAtmosphereRegistry.register(modEventBus);
        ForgeAtmosphereStorage.register(modEventBus);
        ForgeThermalStorage.register(modEventBus);
        ForgeSmokeStorage.register(modEventBus);
        ForgeMaterialStorage.register(modEventBus);
        ForgeTerrainFacts.register(modEventBus);
        modEventBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(BucketThrow::registerDispensers));
        prototype = new ForgeAtmospherePrototype();
        NeoForge.EVENT_BUS.addListener(prototype::onServerTick);
        NeoForge.EVENT_BUS.addListener(prototype::onMomentumEntityTick);
        NeoForge.EVENT_BUS.addListener(prototype::onChunkLoad);
        NeoForge.EVENT_BUS.addListener(prototype::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(prototype::onChunkSave);
        NeoForge.EVENT_BUS.addListener(prototype::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(prototype::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(prototype::onPlayerRespawn);
        NeoForge.EVENT_BUS.addListener(prototype::onServerStopping);
        NeoForge.EVENT_BUS.addListener(prototype::onServerStopped);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, prototype.naturalSpawns::finalizeSpawn);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, prototype.naturalSpawns::joined);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.AddReloadListenerEvent event) ->
            event.addListener(new AtmospherePack(prototype)));
        NeoForge.EVENT_BUS.addListener(AtmospherePack::sync);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, prototype.packRules::onGameEvent);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, prototype.packRules::onDeath);
        NeoForge.EVENT_BUS.addListener(prototype.packRules::onLivingTick);
        NeoForge.EVENT_BUS.addListener(VaporOverheadTerrain::onTagsUpdated);
        NeoForge.EVENT_BUS.addListener(LavaWaterMagmaGameplay::onFluidPlaceBlock);
        // Last, and never for a use something else already refused.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, BucketThrow::onUse);
        DustGameplay dust = prototype.dustGameplay();
        NeoForge.EVENT_BUS.addListener(dust::onEntityTick);
        NeoForge.EVENT_BUS.addListener(dust::onLivingDamage);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, dust::onBlockBreak);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, dust::onBlockPlace);
        NeoForge.EVENT_BUS.addListener(dust::onEntityLeave);
        ObsidianPowderGameplay obsidianPowder = prototype.obsidianPowderGameplay();
        NeoForge.EVENT_BUS.addListener(obsidianPowder::onEntityTick);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, obsidianPowder::onEntityJoin);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, obsidianPowder::onProjectileImpact);
        NeoForge.EVENT_BUS.addListener(obsidianPowder::onEntityLeave);
        NeoForge.EVENT_BUS.addListener(prototype.voidGasGameplay()::onLivingDeath);
        NeoForge.EVENT_BUS.addListener(prototype.exhaustGameplay()::onEntityTick);
        NeoForge.EVENT_BUS.addListener(prototype.exhaustGameplay()::onLivingDamage);
        MagmaLavaGameplay magmaLava = MagmaLavaGameplay.create();
        NeoForge.EVENT_BUS.addListener(magmaLava::onChunkLoad);
        NeoForge.EVENT_BUS.addListener(magmaLava::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(magmaLava::onNeighborNotify);
        NeoForge.EVENT_BUS.addListener(magmaLava::onServerTick);
        NeoForge.EVENT_BUS.addListener(PhantomAttackGameplay.create()::onLivingDamagePre);
        // MINECRAFT-21: the mod-construction-time ConfigVersionGuard calls above only ever see
        // the global config/ directory. DynamicAtmosphereServerConfig is ModConfig.Type.SERVER,
        // which NeoForge re-reads per-world from <world>/serverconfig/ once that directory holds
        // an override. NOT a before-load hook (see ConfigVersionGuard's javadoc and
        // onServerAboutToStart below for why no event priority can make it one); this listener
        // only records the existing override's version and never creates one.
        NeoForge.EVENT_BUS.addListener(DynamicAtmosphereMod::onServerAboutToStart);
        LOGGER.info("[{}] bounded atmospheric grid enabled", MODID);
    }

    private static final LevelResource SERVERCONFIG = new LevelResource("serverconfig");

    /**
     * {@code ServerLifecycleHooks.handleServerAboutToStart} calls
     * {@code ConfigTracker.loadConfigs(SERVER, globalConfigDir, worldServerConfigDir)}
     * synchronously BEFORE constructing and posting this very event — confirmed by decompiling
     * NeoForge 21.1's {@code ServerLifecycleHooks.class}. So by the time this listener runs, a
     * per-world override has already been loaded and corrected for this session. The check here
     * only records the override's version (adopting an unversioned override as it is); it never
     * creates a per-world file, because an override seeded here would shadow the global config.
     */
    private static void onServerAboutToStart(ServerAboutToStartEvent event) {
        invalidateServerConfigAt(event.getServer().getWorldPath(SERVERCONFIG));
    }

    /** Package-visible for tests: proves the per-world wiring touches only the exact SERVER
     * file/version this mod owns, in the exact directory handed to it, and creates nothing there
     * when the world has no override. */
    static void invalidateServerConfigAt(Path worldServerConfigDir) {
        ConfigVersionGuard.applyVersionInvalidation(worldServerConfigDir,
            DynamicAtmosphereServerConfig.FILE_NAME, DynamicAtmosphereServerConfig.CURRENT_VERSION, false);
    }

    static void vaporRainCandidates(ServerLevel level, int x, int z, int minY, int height, java.util.BitSet target) {
        if (prototype != null) prototype.vaporRainCandidates(level, x, z, minY, height, target);
    }

    static boolean vaporRainAt(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos,
                               java.util.List<VaporRain.Rule> rules) {
        return prototype != null && prototype.vaporRainAt(level,pos,rules);
    }

    static AtmosphereRuleRunner packRules() { return prototype.packRules; }

    static void thermalGeometryChanged(net.minecraft.world.level.chunk.LevelChunk chunk, BlockPos pos) {
        ForgeAtmospherePrototype current=prototype;
        if (current!=null && chunk.getLevel() instanceof ServerLevel level && level.getServer().isSameThread())
            current.thermalGeometryChanged(level,pos);
    }

    static void thermalSourceChanged(net.minecraft.world.level.chunk.LevelChunk chunk, BlockPos pos) {
        ForgeAtmospherePrototype current=prototype;
        if (current!=null && chunk.getLevel() instanceof ServerLevel level && level.getServer().isSameThread())
            current.thermalSourceChanged(level,pos);
    }

    /** Server-thread local air temperature; empty for solid, unknown or unloaded cells. */
    public static java.util.OptionalDouble localTemperature(ServerLevel level, BlockPos pos) {
        ForgeAtmospherePrototype current = prototype;
        return current == null ? java.util.OptionalDouble.empty() : current.localTemperature(level,pos);
    }

    /** Loaded-only live query for gameplay policy; unknown cells are never treated as dense. */
    public static boolean isVaporMoreThanHalfFull(ServerLevel level, BlockPos pos) {
        ForgeAtmospherePrototype current = prototype;
        return current != null && current.isVaporMoreThanHalfFull(level, pos);
    }

    /** Loaded-only producer boundary for every shared-grid material. */
    public static boolean emitMaterial(ServerLevel level, AtmosphereMaterial material, BlockPos source, int amount) {
        ForgeAtmospherePrototype current = prototype;
        return current != null && current.emitMaterial(level, material, source, amount);
    }

    /** Registers bounded loaded-chunk production without introducing another world scan. */
    public static void registerMaterialProducer(
        AtmosphereMaterial material, AtmosphereMaterialProducer producer
    ) {
        ForgeAtmospherePrototype current = prototype;
        if (current == null) throw new IllegalStateException("Dynamic Atmosphere is not initialized");
        current.registerMaterialProducer(material, producer);
    }

    /** Loaded-only producer boundary for the existing Vapor grid. */
    public static boolean emitVapor(ServerLevel level, BlockPos source, int amount) {
        ForgeAtmospherePrototype current = prototype;
        return current != null && current.emitVapor(level, source, amount);
    }

    /** Hands material of an unfinished exchange back to the loaded cell at {@code pos}; how much of it the cell took. */
    static int returnMaterial(ServerLevel level, BlockPos pos, String material, int amount) {
        ForgeAtmospherePrototype current = prototype;
        return current != null && level.isInWorldBounds(pos) ? current.returnPack(level, pos, material, amount) : 0;
    }

    static boolean mayDepositLava(ServerLevel level, BlockPos landing) {
        ForgeAtmospherePrototype current = prototype;
        return current != null && current.mayDepositLava(level, landing);
    }

    static double vaporFullness(ServerLevel level, BlockPos pos) {
        ForgeAtmospherePrototype current = prototype;
        return current == null ? 0 : current.fullness(level, pos, "dynamicatmosphere:vapor");
    }

    /** Returns empty for unloaded, deferred, corrupt, or out-of-world material cells. */
    public static Optional<AtmosphereMaterialState> materialState(
        ServerLevel level, AtmosphereMaterial material, BlockPos source
    ) {
        ForgeAtmospherePrototype current = prototype;
        return current == null ? Optional.empty() : current.materialState(level, material, source);
    }

    /** Server-thread exact debit used after a gameplay transformation succeeds. */
    public static boolean consumeMaterial(
        ServerLevel level, AtmosphereMaterial material, BlockPos source, int amount
    ) {
        ForgeAtmospherePrototype current = prototype;
        return current != null && current.consumeMaterial(level, material, source, amount);
    }

    public static boolean isMaterialMoreThanHalfFull(
        ServerLevel level, AtmosphereMaterial material, BlockPos source
    ) {
        return materialState(level, material, source)
            .map(AtmosphereMaterialState::moreThanHalfFull).orElse(false);
    }
}
