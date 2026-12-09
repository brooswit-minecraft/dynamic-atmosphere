package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/** A short-lived visual sample of the player's surrounding 3x3x3 momentum cells. */
public record MomentumTracers(ResourceLocation dimension, BlockPos center, List<Flow> flows)
        implements CustomPacketPayload {
    static final Type<MomentumTracers> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(DynamicAtmosphereMod.MODID, "momentum_tracers"));
    static final StreamCodec<RegistryFriendlyByteBuf, MomentumTracers> CODEC = StreamCodec.composite(
        ResourceLocation.STREAM_CODEC, MomentumTracers::dimension,
        BlockPos.STREAM_CODEC, MomentumTracers::center,
        Flow.CODEC.apply(ByteBufCodecs.list(27)), MomentumTracers::flows, MomentumTracers::new);

    public MomentumTracers {
        flows = List.copyOf(flows);
        if (flows.size() > 27) throw new IllegalArgumentException("Too many momentum cells");
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public record Flow(byte slot, float x, float y, float z) {
        static final StreamCodec<RegistryFriendlyByteBuf, Flow> CODEC = StreamCodec.composite(
            ByteBufCodecs.BYTE, Flow::slot, ByteBufCodecs.FLOAT, Flow::x,
            ByteBufCodecs.FLOAT, Flow::y, ByteBufCodecs.FLOAT, Flow::z, Flow::new);

        public Flow {
            if (slot < 0 || slot >= 27 || !Float.isFinite(x*x + y*y + z*z) || x*x + y*y + z*z > 1.00001f)
                throw new IllegalArgumentException("Invalid momentum sample");
        }

        public int dx() { return slot % 3 - 1; }
        public int dy() { return slot / 3 % 3 - 1; }
        public int dz() { return slot / 9 - 1; }
    }

    static byte slot(int dx, int dy, int dz) {
        return (byte) ((dz + 1) * 9 + (dy + 1) * 3 + dx + 1);
    }

    public static BlockPos cell(BlockPos block) {
        return new BlockPos(block.getX() >> 2, block.getY() >> 2, block.getZ() >> 2);
    }

    static void sample(ServerPlayer player, ServerLevel level) {
        int interval = DynamicAtmosphereServerConfig.momentumTracerInterval();
        if (interval == 0 || Math.floorMod(level.getGameTime() + player.getId(), interval) != 0) return;
        BlockPos center = cell(player.blockPosition());
        List<Flow> flows = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int x = (center.getX() + dx) * 4, z = (center.getZ() + dz) * 4;
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null) continue;
                for (int dy = -1; dy <= 1; dy++) {
                    int y = (center.getY() + dy) * 4;
                    if (level.isOutsideBuildHeight(y)) continue;
                    var v = AtmosphereMomentum.current(chunk, AtmosphereMomentum.index(x, y, z));
                    if (v.lengthSqr() < 1.0e-8) continue;
                    if (flows == null) flows = new ArrayList<>(27);
                    flows.add(new Flow(slot(dx, dy, dz), (float)v.x, (float)v.y, (float)v.z));
                }
            }
        }
        if (flows != null) PacketDistributor.sendToPlayer(player,
            new MomentumTracers(level.dimension().location(), center, flows));
    }
}
