package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.List;
import java.util.function.Supplier;

/** Independent chunk-owned smoke persistence. */
public final class ForgeSmokeStorage {
    private record Snapshot(ChunkCellIndex<SmokeChunkData.Cell> index, CompoundTag unreadable, boolean migrated) {
        Snapshot(List<SmokeChunkData.Cell> sorted, CompoundTag unreadable, boolean migrated) {
            this(new ChunkCellIndex<>(sorted), unreadable, migrated);
        }

        List<SmokeChunkData.Cell> cells() { return index.cells(); }
    }

    private static final DeferredRegister<AttachmentType<?>> TYPES =
        DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, DynamicAtmosphereMod.MODID);
    private static final Supplier<AttachmentType<Snapshot>> DATA = TYPES.register("smoke", () ->
        AttachmentType.builder(() -> new Snapshot(List.of(), null, false))
            .serialize(new IAttachmentSerializer<CompoundTag, Snapshot>() {
                @Override
                public Snapshot read(IAttachmentHolder holder, CompoundTag tag, HolderLookup.Provider provider) {
                    if (!(holder instanceof ChunkAccess chunk)) {
                        throw new IllegalArgumentException("smoke storage requires a chunk");
                    }
                    try {
                        if (tag.getInt("version") == 1 && tag.getInt("cell_size") == 8
                            && tag.contains("cells", Tag.TAG_INT_ARRAY)) {
                            return new Snapshot(SmokeChunkData.migrateLegacy(chunk.getPos().x, chunk.getPos().z,
                                chunk.getMinBuildHeight(), chunk.getMaxBuildHeight(), AtmosphereGridLayout.fromThousandUnitCells(tag.getIntArray("cells"))), null, true);
                        }
                        if (!tag.contains("version", Tag.TAG_INT) || (tag.getInt("version") != SmokeChunkData.VERSION && tag.getInt("version") != 2)
                            || !tag.contains("cell_size", Tag.TAG_INT)
                            || tag.getInt("cell_size") != SmokeGridLayout.CELL_SIZE
                            || !tag.contains("cells", Tag.TAG_INT_ARRAY)) {
                            throw new IllegalArgumentException("unsupported smoke chunk format");
                        }
                        return new Snapshot(SmokeChunkData.decode(chunk.getPos().x, chunk.getPos().z,
                            chunk.getMinBuildHeight(), chunk.getMaxBuildHeight(), tag.getInt("version") == 2 ? AtmosphereGridLayout.fromThousandUnitCells(tag.getIntArray("cells"))
                                : tag.getIntArray("cells")), null, tag.getInt("version") == 2);
                    } catch (IllegalArgumentException exception) {
                        return new Snapshot(List.of(), tag.copy(), false);
                    }
                }

                @Override
                public CompoundTag write(Snapshot snapshot, HolderLookup.Provider provider) {
                    return encodeSnapshot(snapshot);
                }
            }).build());

    /** Reuse the ordinary attachment encoder when the chunk save event follows serialization. */
    static CompoundTag saveSnapshot(ChunkAccess chunk) {
        Snapshot snapshot = chunk.getExistingDataOrNull(DATA.get());
        return snapshot == null ? null : encodeSnapshot(snapshot);
    }

    private static CompoundTag encodeSnapshot(Snapshot snapshot) {
        if (snapshot.unreadable() != null) return snapshot.unreadable().copy();
        CompoundTag tag = new CompoundTag();
        tag.putInt("version", SmokeChunkData.VERSION);
        tag.putInt("cell_size", SmokeGridLayout.CELL_SIZE);
        tag.putIntArray("cells", SmokeChunkData.encode(snapshot.cells()));
        return tag;
    }

    public static void register(IEventBus bus) { TYPES.register(bus); }

    public static List<SmokeChunkData.Cell> read(LevelChunk chunk) {
        Snapshot snapshot = chunk.getExistingDataOrNull(DATA.get());
        requireReadable(snapshot);
        if (snapshot != null && snapshot.migrated()) chunk.setUnsaved(true);
        return snapshot == null ? List.of() : snapshot.cells();
    }

    public static void write(LevelChunk chunk, List<SmokeChunkData.Cell> cells) {
        Snapshot previous = chunk.getExistingDataOrNull(DATA.get());
        requireReadable(previous);
        List<SmokeChunkData.Cell> snapshot = SmokeChunkData.validate(chunk.getPos().x, chunk.getPos().z,
            chunk.getMinBuildHeight(), chunk.getMaxBuildHeight(), cells);
        if ((previous == null && snapshot.isEmpty()) || (previous != null && previous.cells().equals(snapshot))) return;
        chunk.setData(DATA.get(), new Snapshot(snapshot, null, false));
        chunk.setUnsaved(true);
    }

    static void applyChanges(LevelChunk chunk, List<SmokeChunkData.Cell> changes) {
        if (changes.isEmpty()) return;
        Snapshot snapshot = chunk.getExistingDataOrNull(DATA.get());
        requireReadable(snapshot);
        ChunkCellIndex.checkChanges(changes, chunk.getPos().x, chunk.getPos().z,
            chunk.getMinBuildHeight(), chunk.getMaxBuildHeight(), SmokeGridLayout.CELL_SIZE);
        if (snapshot == null) {
            snapshot = new Snapshot(List.of(), null, false);
            snapshot.index().apply(changes);
            chunk.setData(DATA.get(), snapshot);
        } else {
            snapshot.index().apply(changes);
        }
        chunk.setUnsaved(true);
    }

    private static void requireReadable(Snapshot snapshot) {
        if (snapshot != null && snapshot.unreadable() != null) {
            throw new IllegalStateException("Unsupported/corrupt smoke data retained; skip this chunk without overwriting it");
        }
    }

    private ForgeSmokeStorage() { }
}
