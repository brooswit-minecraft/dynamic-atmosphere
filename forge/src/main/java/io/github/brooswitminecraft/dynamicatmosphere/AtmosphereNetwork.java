package io.github.brooswitminecraft.dynamicatmosphere;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.minecraft.network.Connection;

import java.util.Objects;
import java.util.function.BiConsumer;

public final class AtmosphereNetwork {

    private static volatile BiConsumer<AtmosphereGridPayload, Connection> clientReceiver = (payload, connection) -> {
    };
    private static volatile BiConsumer<SmokeGridPayload, Connection> smokeClientReceiver = (payload, connection) -> {
    };
    private static volatile BiConsumer<MaterialGridPayload, Connection> materialClientReceiver = (payload, connection) -> {
    };

    private static BiConsumer<MaterialPalettePayload, Connection> paletteReceiver = (p, c) -> {};
    public static void setPaletteReceiver(BiConsumer<MaterialPalettePayload, Connection> receiver) {
        paletteReceiver = Objects.requireNonNull(receiver);
    }

    private static volatile BiConsumer<MomentumTracers, Connection> momentumReceiver = (payload, connection) -> {};
    public static void setMomentumReceiver(BiConsumer<MomentumTracers, Connection> receiver) {
        momentumReceiver = Objects.requireNonNull(receiver);
    }

    private static volatile BiConsumer<PlayerWindPayload, Connection> playerWindReceiver = (payload, connection) -> {};
    public static void setPlayerWindReceiver(BiConsumer<PlayerWindPayload, Connection> receiver) {
        playerWindReceiver = Objects.requireNonNull(receiver);
    }

    private AtmosphereNetwork() {
    }

    static void register(RegisterPayloadHandlersEvent event) {
        // MINECRAFT-1 (B2) bumped 10 -> 11 for Glow Gas; MINECRAFT-51 (Zombie Fog) and
        // MINECRAFT-1 (B3, Nether Fog) each independently bumped 11 -> 12 on their own branch,
        // for two DIFFERENT 9-material layouts, so this was bumped straight to 13 to combine
        // them. MINECRAFT-52 (Nether Gas, merged separately) added an 11th material ordinal
        // WITHOUT its own bump -- main's own protocol stayed at 12 even after Nether Gas
        // landed, so a naive merge would have silently under-counted this ordinal too. Bumped
        // to 14 for the combined 11-material layout (AtmosphereMaterial adds an ordinal; a
        // client/server running different protocol versions must not connect).
        // 20: adds the player_wind payload (client-applied player push).
        // 21: accepts cold effective capacity above the unchanged 512 physical units.
        var registrar = event.registrar("21");
        registrar.playToClient(PlayerWindPayload.TYPE, PlayerWindPayload.CODEC,
            (payload, context) -> playerWindReceiver.accept(payload, context.connection()));
        registrar.playToClient(MomentumTracers.TYPE, MomentumTracers.CODEC,
            (payload, context) -> momentumReceiver.accept(payload, context.connection()));
        registrar.playToClient(MaterialPalettePayload.TYPE, MaterialPalettePayload.CODEC,
            (payload, context) -> paletteReceiver.accept(payload, context.connection()));
        registrar.playToClient(AtmosphereGridPayload.TYPE, AtmosphereGridPayload.STREAM_CODEC,
            (payload, context) -> clientReceiver.accept(payload, context.connection()));
        registrar.playToClient(SmokeGridPayload.TYPE, SmokeGridPayload.STREAM_CODEC,
            (payload, context) -> smokeClientReceiver.accept(payload, context.connection()));
        registrar.playToClient(MaterialGridPayload.TYPE, MaterialGridPayload.STREAM_CODEC,
            (payload, context) -> materialClientReceiver.accept(payload, context.connection()));
    }

    public static void setClientReceiver(BiConsumer<AtmosphereGridPayload, Connection> receiver) {
        clientReceiver = Objects.requireNonNull(receiver, "receiver");
    }

    public static void setSmokeClientReceiver(BiConsumer<SmokeGridPayload, Connection> receiver) {
        smokeClientReceiver = Objects.requireNonNull(receiver, "receiver");
    }

    public static void setMaterialClientReceiver(BiConsumer<MaterialGridPayload, Connection> receiver) {
        materialClientReceiver = Objects.requireNonNull(receiver, "receiver");
    }
}
