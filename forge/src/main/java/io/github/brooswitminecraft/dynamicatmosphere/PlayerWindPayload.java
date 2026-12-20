package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** The horizontal air current at the receiving player, for their client to apply as a gentle push. */
public record PlayerWindPayload(float x, float z) implements CustomPacketPayload {
    static final Type<PlayerWindPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(DynamicAtmosphereMod.MODID, "player_wind"));
    static final StreamCodec<RegistryFriendlyByteBuf, PlayerWindPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.FLOAT, PlayerWindPayload::x, ByteBufCodecs.FLOAT, PlayerWindPayload::z, PlayerWindPayload::new);

    public PlayerWindPayload {
        if (!Float.isFinite(x * x + z * z) || x * x + z * z > 1.00001f)
            throw new IllegalArgumentException("Invalid player wind");
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
