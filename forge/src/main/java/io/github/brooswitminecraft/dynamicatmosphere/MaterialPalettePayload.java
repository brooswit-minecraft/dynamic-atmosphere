package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record MaterialPalettePayload(List<Entry> entries, List<VaporRain.Rule> rainRules) implements CustomPacketPayload {
    public record Entry(String id, int color, double density) {
        static final StreamCodec<RegistryFriendlyByteBuf, Entry> CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, Entry::id, ByteBufCodecs.INT, Entry::color,
            ByteBufCodecs.DOUBLE, Entry::density, Entry::new);
    }
    public static final Type<MaterialPalettePayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(DynamicAtmosphereMod.MODID, "material_palette"));
    static final StreamCodec<RegistryFriendlyByteBuf, MaterialPalettePayload> CODEC =
        StreamCodec.composite(Entry.CODEC.apply(ByteBufCodecs.list(4096)),MaterialPalettePayload::entries,
            VaporRain.Rule.CODEC.apply(ByteBufCodecs.list(4096)),MaterialPalettePayload::rainRules,MaterialPalettePayload::new);
    @Override public Type<MaterialPalettePayload> type() { return TYPE; }
}
