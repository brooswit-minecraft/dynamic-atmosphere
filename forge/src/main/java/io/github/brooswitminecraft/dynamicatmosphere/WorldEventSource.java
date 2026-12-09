package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.gameevent.GameEvent;

record WorldEventSource(ResourceKey<GameEvent> event, ResourceKey<Level> dimension, Block nearBlock) {
    static WorldEventSource parse(JsonObject json, String trigger) {
        ResourceKey<GameEvent> event = null;
        if (trigger.equals("game_event")) {
            event = ResourceKey.create(Registries.GAME_EVENT, ResourceLocation.parse(GsonHelper.getAsString(json, "game_event")));
        } else if (json.has("game_event")) {
            throw new IllegalArgumentException("game_event requires the game_event trigger");
        }
        var dimension = json.has("dimension") ? ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.parse(GsonHelper.getAsString(json, "dimension"))) : null;
        Block block = null;
        if (json.has("near_block")) {
            var id = ResourceLocation.parse(GsonHelper.getAsString(json, "near_block"));
            block = BuiltInRegistries.BLOCK.getOptional(id).orElseThrow(() -> new IllegalArgumentException("Unknown near_block " + id));
        }
        return new WorldEventSource(event, dimension, block);
    }

    boolean matches(ServerLevel level, BlockPos pos) {
        if (dimension != null && !dimension.equals(level.dimension())) return false;
        return nearBlock == null || level.hasChunkAt(pos) && (level.getBlockState(pos).is(nearBlock)
            || level.getBlockState(pos.below()).is(nearBlock));
    }
}
