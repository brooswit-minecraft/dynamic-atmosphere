package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.attachment.AttachmentHolder;

/** Update only the mod's persisted atmosphere snapshots after NeoForge's ordinary serialization. */
final class AtmosphereSaveBarrier {
    enum Kind {
        VAPOR("atmosphere"), SMOKE("smoke"), MATERIALS("materials"), GENERATION("generation_vapor_v2");
        final String key;
        Kind(String path) { key = DynamicAtmosphereMod.MODID + ":" + path; }
    }

    private AtmosphereSaveBarrier() { }

    static void replace(CompoundTag chunkData, Kind kind, CompoundTag snapshot) {
        String name = AttachmentHolder.ATTACHMENTS_NBT_KEY;
        CompoundTag attachments = chunkData.getCompound(name);
        if (snapshot == null) {
            if (chunkData.contains(name, Tag.TAG_COMPOUND)) attachments.remove(kind.key);
            return;
        }
        attachments.put(kind.key, snapshot);
        chunkData.put(name, attachments);
    }
}
