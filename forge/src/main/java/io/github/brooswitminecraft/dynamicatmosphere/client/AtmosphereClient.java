package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGridPayload;
import io.github.brooswitminecraft.dynamicatmosphere.SmokeGridPayload;
import io.github.brooswitminecraft.dynamicatmosphere.MaterialGridPayload;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereNetwork;
import io.github.brooswitminecraft.dynamicatmosphere.VaporRain;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import io.github.brooswitminecraft.dynamicatmosphere.MaterialPalettePayload;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.Connection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.lang.ref.WeakReference;


@EventBusSubscriber(modid = DynamicAtmosphereMod.MODID, value = Dist.CLIENT)
public final class AtmosphereClient {
    private static final AtmosphereClientSession SESSION = new AtmosphereClientSession();
    private static final java.util.LinkedHashMap<AtmosphereRenderMaterial, MaterialClientSession> MATERIALS = materialSessions();

    private static java.util.LinkedHashMap<AtmosphereRenderMaterial, MaterialClientSession> materialSessions() {
        var sessions = new java.util.LinkedHashMap<AtmosphereRenderMaterial, MaterialClientSession>();
        for (var material : AtmosphereRenderMaterial.values()) {
            if (material != AtmosphereRenderMaterial.VAPOR) sessions.put(material, new MaterialClientSession(material));
        }
        return sessions;
    }
    // Refresh only on a palette update, not on every particle sample. Sessions may swap caches
    // on world changes, so resolve the current cache at each bounded lookup.
    private static java.util.List<AtmosphereRenderMaterial> wispMaterials = wispMaterialOrder();
    private static java.util.List<AtmosphereRenderMaterial> wispMaterialOrder() {
        var order = new java.util.ArrayList<AtmosphereRenderMaterial>(MATERIALS.size() + 1);
        order.add(AtmosphereRenderMaterial.VAPOR);
        order.addAll(MATERIALS.keySet());
        return java.util.List.copyOf(order);
    }
    static java.util.List<AtmosphereRenderMaterial> wispMaterials() { return wispMaterials; }
    static int liveWispAmount(AtmosphereRenderMaterial material, AtmosphereClientCache.Cell cell) {
        if (material == AtmosphereRenderMaterial.VAPOR) return SESSION.cache().liveWispAmount(cell);
        var session = MATERIALS.get(material);
        return session == null ? 0 : session.cache().liveWispAmount(cell);
    }

    private static final java.util.Map<String, AtmosphereRenderMaterial> palette = new java.util.HashMap<>();

    private static void receivePalette(MaterialPalettePayload packet, Connection connection) {
        var listener = Minecraft.getInstance().getConnection();
        if (listener == null || listener.getConnection() != connection || !connection.isConnected()) return;
        for (var m : AtmosphereRenderMaterial.values()) m.override = null;
        VaporRain.clientRules(packet.rainRules());
        var previous = new java.util.HashMap<>(palette);
        palette.clear();
        for (var entry : packet.entries()) {
            AtmosphereRenderMaterial visual = null;
            for (var builtin : AtmosphereRenderMaterial.values()) {
                if (entry.id().equals("dynamicatmosphere:" + builtin.name().toLowerCase(java.util.Locale.ROOT))) visual = builtin;
            }
            if (visual == null) visual = previous.get(entry.id());
            if (visual == null) visual = new AtmosphereRenderMaterial(entry.id(), 2, entry.color(), entry.density());
            visual.override = new DynamicAtmosphereClientConfig.Material(entry.density(), entry.color());
            palette.put(entry.id(), visual);
            if (visual != AtmosphereRenderMaterial.VAPOR) MATERIALS.computeIfAbsent(visual, MaterialClientSession::new);
        }
        previous.forEach((id, visual) -> {
            if (!palette.containsKey(id) && visual.ordinal() < 0) MATERIALS.remove(visual);
        });
        wispMaterials = wispMaterialOrder();
        MomentumParticles.clear();
        AtmosphereVolumeRenderer.close();
        WaterRainRenderer.clear();
    }
    private static ClientLevel observedLevel;
    private static ClientLevel unloadedLevel;
    private static WeakReference<Connection> disconnectedConnection = new WeakReference<>(null);
    private static final AtmosphereDiskCache DISK = new AtmosphereDiskCache(
        Minecraft.getInstance().gameDirectory.toPath().resolve("dynamicatmosphere-cache"));
    private static final AtmosphereCacheWriter SAVER = new AtmosphereCacheWriter(DISK);
    /** Bounded, incrementally-applied historical restore; guarded against stale namespace/dimension. */
    private static final AtmosphereRestoreCoordinator RESTORE = new AtmosphereRestoreCoordinator(SAVER);
    private static String cacheNamespace;
    private static String cacheDimension;
    private static int saveTicks;

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(SAVER::shutdown, "Atmosphere cache shutdown"));
    }

    @EventBusSubscriber(modid = DynamicAtmosphereMod.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void registerReloadListeners(net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener)
                resources -> {
                    AtmosphereVolumeRenderer.clearBiomeFog();
                    // Vanilla clears particle collections on atlas reload without marking their
                    // old particles removed. Drop our matching local references/budget as well.
                    MomentumParticles.clear();
                });
        }

        @SubscribeEvent
        public static void registerRenderers(net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers event) {
            event.registerEntityRenderer(io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereRegistry.FALLING_CONDENSATION.get(),
                FallingCondensationRenderer::new);
        }

        @SubscribeEvent
        public static void registerParticleProviders(net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent event) {
            event.registerSpriteSet(io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereRegistry.MATERIAL_WISP.get(),
                sprites -> (type, level, x, y, z, vx, vy, vz) -> new MaterialWispParticle(level, x, y, z, sprites));
        }

        @SubscribeEvent
        public static void initialize(FMLClientSetupEvent event) {
            event.enqueueWork(() -> {
                VaporRain.clientCandidates((level, cellX, cellZ, minBlockY, height, target) -> {
                    if (level == observedLevel) SESSION.cache().collectRainCandidates(cellX, cellZ, minBlockY, height, target);
                });
                VaporRain.clientSource((level,center,rules) -> level == observedLevel && SESSION.cache().rains(level,center,rules));
                AtmosphereNetwork.setMomentumReceiver(MomentumParticles::receive);
                AtmosphereNetwork.setPlayerWindReceiver(PlayerWindClient::receive);
                AtmosphereNetwork.setClientReceiver(AtmosphereClient::receive);
                AtmosphereNetwork.setSmokeClientReceiver(AtmosphereClient::receiveSmoke);
                AtmosphereNetwork.setPaletteReceiver(AtmosphereClient::receivePalette);
                AtmosphereNetwork.setMaterialClientReceiver(AtmosphereClient::receiveMaterial);
            });
        }
    }

    public static void receiveMaterial(MaterialGridPayload payload, Connection connection) {
        var listener = Minecraft.getInstance().getConnection();
        if (connection == disconnectedConnection.get() || listener == null
            || listener.getConnection() != connection || !connection.isConnected()) return;
        syncWorld();
        if (observedLevel != null && !observedLevel.dimension().location().equals(payload.dimension())) return;
        AtmosphereRenderMaterial visual = palette.get(payload.material().key());
        if (visual == null) {
            if (payload.material().id().contains(":")) return;
            visual = AtmosphereRenderMaterial.valueOf(payload.material().name());
        }
        MaterialClientSession session = MATERIALS.get(visual);
        session.receive(payload.worldId(), payload.dimension().toString(), payload.reset(), payload.snapshotEnd(),
            payload.authoritativeChunks().stream().map(chunk -> new AtmosphereClientCache.Chunk(chunk.x(), chunk.z())).toList(),
            payload.cells().stream().map(cell -> new AtmosphereClientCache.Update(
                new AtmosphereClientCache.Cell(cell.x(), cell.y(), cell.z()), cell.amount(), cell.capacity())).toList());
    }

    public static void receiveSmoke(SmokeGridPayload payload, Connection connection) {
        var listener = Minecraft.getInstance().getConnection();
        if (connection == disconnectedConnection.get() || listener == null
            || listener.getConnection() != connection || !connection.isConnected()) return;
        syncWorld();
        if (observedLevel != null && !observedLevel.dimension().location().equals(payload.dimension())) return;
        MATERIALS.get(AtmosphereRenderMaterial.SMOKE).receive(payload.worldId(), payload.dimension().toString(), payload.reset(), payload.snapshotEnd(),
            payload.authoritativeChunks().stream().map(chunk -> new AtmosphereClientCache.Chunk(chunk.x(), chunk.z())).toList(),
            payload.cells().stream().map(cell -> new AtmosphereClientCache.Update(
                new AtmosphereClientCache.Cell(cell.x(), cell.y(), cell.z()), cell.amount(), cell.capacity())).toList());
    }

    /** Called only by the common protocol's main-thread client-bound handler. */
    public static void receive(AtmosphereGridPayload payload, Connection connection) {
        var listener = Minecraft.getInstance().getConnection();
        if (connection == disconnectedConnection.get() || listener == null
            || listener.getConnection() != connection || !connection.isConnected()) {
            return;
        }
        syncWorld();
        if (observedLevel != null && !observedLevel.dimension().location().equals(payload.dimension())) return;
        String server = Minecraft.getInstance().getCurrentServer() == null ? "local"
            : Minecraft.getInstance().getCurrentServer().ip;
        String namespace = DISK.namespace(server, payload.worldId(), payload.dimension().toString());
        if (!namespace.equals(cacheNamespace)) {
            checkpoint();
            SESSION.clear();
            AtmosphereVolumeRenderer.close();
            if (observedLevel != null) SESSION.world(payload.dimension().toString());
            cacheNamespace = namespace;
            cacheDimension = payload.dimension().toString();
            RESTORE.beginRestore(namespace, cacheDimension);
        }
        SESSION.receive(payload.dimension().toString(), payload.reset(), payload.snapshotEnd(), payload.authoritativeChunks().stream()
            .map(chunk -> new AtmosphereClientCache.Chunk(chunk.x(), chunk.z())).toList(), payload.cells().stream()
            .map(cell -> new AtmosphereClientCache.Update(
                new AtmosphereClientCache.Cell(cell.x(), cell.y(), cell.z()), cell.amount(), cell.capacity()))
            .toList());
    }

    /** Applies at most one bounded batch per tick, on the client thread, like every other cache mutation. */
    private static void drainRestoreBatch() {
        var drained = RESTORE.drainBatch(cacheNamespace);
        if (drained != null) SESSION.restore(drained.dimension(), drained.updates());
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        syncWorld();
        if (observedLevel != null && !Minecraft.getInstance().isPaused()) {
            drainRestoreBatch();
            SESSION.cache().advance();
            MATERIALS.values().forEach(session -> session.cache().advance());
            MomentumParticles.tick(observedLevel);
            if (++saveTicks >= DynamicAtmosphereClientConfig.cacheSaveIntervalTicks()) {
                saveTicks = 0;
                checkpoint();
                SAVER.retry();
            }
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_WEATHER) {
            syncWorld();
            if (observedLevel != null) WaterRainRenderer.render(event, observedLevel);
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        syncWorld();
        if (observedLevel != null) {
            AtmosphereVolumeRenderer.render(event, observedLevel, SESSION.cache(), MATERIALS);
        }
    }

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        disconnectedConnection = new WeakReference<>(event.getConnection());
        VaporRain.clientRules(java.util.List.of());
        palette.clear();
        MATERIALS.keySet().removeIf(material -> material.ordinal() < 0);
        wispMaterials = wispMaterialOrder();
        for (var material : AtmosphereRenderMaterial.values()) material.override = null;
        clear();
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() == observedLevel) {
            ClientLevel previous = observedLevel;
            clear();
            unloadedLevel = previous;
        }
    }

    private static void syncWorld() {
        ClientLevel current = Minecraft.getInstance().level;
        if (current == unloadedLevel) {
            current = null;
        } else {
            unloadedLevel = null;
        }
        if (current != observedLevel) {
            String currentDimension = current == null ? null : current.dimension().location().toString();
            var change = RESTORE.syncLevel(observedLevel, current, currentDimension, cacheNamespace, cacheDimension);
            if (change == AtmosphereRestoreCoordinator.LevelChange.NAMESPACE_RESET) {
                checkpoint();
                cacheNamespace = null;
                cacheDimension = null;
            }
            if (observedLevel != null && current != null) {
                SESSION.clear();
                MATERIALS.values().forEach(MaterialClientSession::clear);
            }
            MomentumParticles.clear();
            AtmosphereVolumeRenderer.close();
            observedLevel = current;
            SESSION.world(currentDimension);
            MATERIALS.values().forEach(session -> session.world(currentDimension));
        }
    }

    private static void clear() {
        checkpoint();
        cacheNamespace = null;
        cacheDimension = null;
        RESTORE.cancelRestore();
        observedLevel = null;
        unloadedLevel = null;
        SESSION.clear();
        MATERIALS.values().forEach(MaterialClientSession::clear);
        MomentumParticles.clear();
        AtmosphereVolumeRenderer.close();
    }

    private static void checkpoint() {
        if (cacheNamespace == null) return;
        var deltas = SESSION.cache().exportDirty();
        if (!deltas.isEmpty()) SAVER.submit(cacheNamespace, deltas);
    }

    public static int cachedCellCount() {
        return SESSION.cache().size();
    }

    private AtmosphereClient() { }
}
