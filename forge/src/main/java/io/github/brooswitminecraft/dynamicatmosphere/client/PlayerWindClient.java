package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import io.github.brooswitminecraft.dynamicatmosphere.EntityWindTargets;
import io.github.brooswitminecraft.dynamicatmosphere.PlayerWind;
import io.github.brooswitminecraft.dynamicatmosphere.PlayerWindPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.lang.ref.WeakReference;

/**
 * Applies the wind push to the local player, once per physics step, before the player's
 * own movement runs. The client is the only side that changes player velocity for wind,
 * so there is nothing for the server to correct.
 */
@EventBusSubscriber(modid = DynamicAtmosphereMod.MODID, value = Dist.CLIENT)
public final class PlayerWindClient {
    private static final PlayerWind.Follower FOLLOWER = new PlayerWind.Follower();
    private static WeakReference<LocalPlayer> following = new WeakReference<>(null);

    private PlayerWindClient() {}

    static void receive(PlayerWindPayload payload, Connection connection) {
        var listener = Minecraft.getInstance().getConnection();
        if (listener == null || listener.getConnection() != connection || !connection.isConnected()) return;
        FOLLOWER.receive(payload.x(), payload.z());
    }

    @SubscribeEvent
    public static void beforePlayerTick(PlayerTickEvent.Pre event) {
        if (!(event.getEntity() instanceof LocalPlayer player) || !player.level().isClientSide()
                || player != Minecraft.getInstance().player) return;
        if (following.get() != player) {
            // Respawn, dimension change or a new connection: start from still air.
            FOLLOWER.reset();
            following = new WeakReference<>(player);
        }
        var mode = PlayerWind.mode(player.isSpectator(), player.isPassenger(),
            player.getAbilities().flying, player.onGround());
        var velocity = player.getDeltaMovement();
        double[] push = FOLLOWER.step(velocity.x, velocity.z, PlayerWind.pushes(mode),
            EntityWindTargets.submerged(player));
        if (push[0] == 0 && push[1] == 0) return;
        player.setDeltaMovement(velocity.x + push[0], velocity.y, velocity.z + push[1]);
    }
}
