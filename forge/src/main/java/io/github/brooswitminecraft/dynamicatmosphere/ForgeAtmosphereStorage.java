package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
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

/** Chunk-owned persistence; never retains unloaded chunks in a level/global map. */
public final class ForgeAtmosphereStorage {
    private record Snapshot(ChunkCellIndex<AtmosphereChunkData.Cell> index, CompoundTag unreadable) {
        Snapshot(List<AtmosphereChunkData.Cell> sorted, CompoundTag unreadable) {
            this(new ChunkCellIndex<>(sorted), unreadable);
        }

        List<AtmosphereChunkData.Cell> cells() { return index.cells(); }
    }

    private static final DeferredRegister<AttachmentType<?>> TYPES =
        DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, DynamicAtmosphereMod.MODID);
    private static final Supplier<AttachmentType<Snapshot>> DATA = TYPES.register("atmosphere", () ->
        AttachmentType.builder(() -> new Snapshot(List.of(), null))
            .serialize(new IAttachmentSerializer<CompoundTag, Snapshot>() {
                @Override
                public Snapshot read(IAttachmentHolder holder, CompoundTag tag, HolderLookup.Provider provider) {
                    if (!(holder instanceof ChunkAccess chunk)) {
                        throw new IllegalArgumentException("atmospheric storage requires a chunk");
                    }
                    try {
                        if (!tag.contains("version", Tag.TAG_INT) || (tag.getInt("version") != AtmosphereChunkData.VERSION && tag.getInt("version") != 1)
                            || !tag.contains("cell_size", Tag.TAG_INT)
                            || tag.getInt("cell_size") != AtmosphereGridLayout.CELL_SIZE
                            || !tag.contains("cells", Tag.TAG_INT_ARRAY)) {
                            throw new IllegalArgumentException("unsupported atmospheric chunk format");
                        }
                        return new Snapshot(AtmosphereChunkData.decode(chunk.getPos().x, chunk.getPos().z,
                            chunk.getMinBuildHeight(), chunk.getMaxBuildHeight(), tag.getInt("version") == 1 ? AtmosphereGridLayout.fromThousandUnitCells(tag.getIntArray("cells"))
                                : tag.getIntArray("cells")), null);
                    } catch (IllegalArgumentException exception) {
                        // Preserve unknown/corrupt data verbatim, and refuse to simulate or overwrite it.
                        return new Snapshot(List.of(), tag.copy());
                    }
                }

                @Override
                public CompoundTag write(Snapshot snapshot, HolderLookup.Provider provider) {
                    return encodeSnapshot(snapshot);
                }
            }).build());

    static final Supplier<AttachmentType<AtmosphereMomentum>> MOMENTUM = TYPES.register("momentum", () ->
        AttachmentType.builder(AtmosphereMomentum::new).serialize(AtmosphereMomentum.CODEC).build());

    // Present only while a newly generated chunk has unfinished initialization work.
    private static final Supplier<AttachmentType<Integer>> SEED_CURSOR = TYPES.register("generation_cursor", ForgeAtmosphereStorage::buildSeedCursor);
    private static AttachmentType<Integer> buildSeedCursor() {
        return AttachmentType.builder(() -> 0).serialize(com.mojang.serialization.Codec.INT).build();
    }

    private static final Supplier<AttachmentType<WaterRecycleDebt.Stored>> RECYCLED_WATER =
        TYPES.register("recycled_water_debt", () -> AttachmentType.builder(() -> WaterRecycleDebt.Stored.readable(WaterRecycleDebt.EMPTY))
            .serialize(new IAttachmentSerializer<Tag,WaterRecycleDebt.Stored>() {
                @Override
                public WaterRecycleDebt.Stored read(IAttachmentHolder holder,Tag tag,HolderLookup.Provider provider) {
                    if (!(holder instanceof ChunkAccess chunk)) return WaterRecycleDebt.Stored.quarantine(tag);
                    return WaterRecycleDebt.decode(tag,chunk.getPos().x,chunk.getPos().z,
                        chunk.getMinBuildHeight(),chunk.getMaxBuildHeight());
                }
                @Override
                public Tag write(WaterRecycleDebt.Stored stored,HolderLookup.Provider provider) {
                    return WaterRecycleDebt.encode(stored);
                }
            }).build());

    /** Null means corrupt/unknown debt: preserve it and never spend or overwrite it. */
    static WaterRecycleDebt waterDebt(LevelChunk chunk) {
        WaterRecycleDebt.Stored stored=chunk.getExistingDataOrNull(RECYCLED_WATER.get());
        return stored==null?WaterRecycleDebt.EMPTY:stored.debt();
    }

    static void waterDebt(LevelChunk chunk, WaterRecycleDebt debt) {
        if (waterDebt(chunk)==null) throw new IllegalStateException("quarantined recycled water debt");
        debt.validate(chunk.getPos().x,chunk.getPos().z,chunk.getMinBuildHeight(),chunk.getMaxBuildHeight());
        if (debt.entries().isEmpty()) chunk.removeData(RECYCLED_WATER.get());
        else chunk.setData(RECYCLED_WATER.get(),WaterRecycleDebt.Stored.readable(debt));
        chunk.setUnsaved(true);
    }

    static Integer seedCursor(ChunkAccess chunk) {
        return chunk.getExistingDataOrNull(SEED_CURSOR.get());
    }

    static void seedCursor(ChunkAccess chunk, int next) {
        if (next < 0) chunk.removeData(SEED_CURSOR.get());
        else chunk.setData(SEED_CURSOR.get(), next);
        chunk.setUnsaved(true);
    }

    private record Generation(WorldgenVaporSeed seed, CompoundTag unreadable) { }
    private static final Supplier<AttachmentType<Generation>> GENERATION = TYPES.register("generation_vapor_v2", ForgeAtmosphereStorage::buildGeneration);
    private static AttachmentType<Generation> buildGeneration() {
        return AttachmentType.builder(() -> new Generation(new WorldgenVaporSeed(), null))
            .serialize(new IAttachmentSerializer<CompoundTag, Generation>() {
                @Override public Generation read(IAttachmentHolder holder, CompoundTag tag, HolderLookup.Provider provider) {
                    if (!(holder instanceof ChunkAccess chunk)) throw new IllegalArgumentException("generation vapor requires a chunk");
                    try { return new Generation(WorldgenVaporSeed.decode(tag, chunk.getSectionsCount()*4096), null); }
                    catch (IllegalArgumentException bad) { return new Generation(null, tag.copy()); }
                }
                @Override public CompoundTag write(Generation state, HolderLookup.Provider provider) {
                    return state.seed() == null ? state.unreadable().copy() : state.seed().encode();
                }
            }).build();
    }

    /** Real serializers for the standalone ProtoChunk attachment test, without a mod-loading event. */
    static void registerGenerationForTesting() {
        ForgeMaterialStorage.registerForTesting();
        registerTestType("generation_cursor",buildSeedCursor());
        registerTestType("generation_vapor_v2",buildGeneration());
    }

    @SuppressWarnings("unchecked")
    private static void registerTestType(String name, AttachmentType<?> type) {
        var id = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(DynamicAtmosphereMod.MODID,name);
        if (NeoForgeRegistries.ATTACHMENT_TYPES.containsKey(id)) return;
        var registry = (net.minecraft.core.WritableRegistry<AttachmentType<?>>) (net.minecraft.core.Registry<?>) NeoForgeRegistries.ATTACHMENT_TYPES;
        registry.register(net.minecraft.resources.ResourceKey.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,id),type,net.minecraft.core.RegistrationInfo.BUILT_IN);
    }

    /** At the new-chunk event, before queueing onto the server. No terrain reads. */
    static void beginGeneratedChunk(ChunkAccess chunk) {
        synchronized (chunk) {
            // A completed v2 marker also prevents a duplicate new-chunk event from granting twice.
            // An unfinished old cursor is a legacy scan, not evidence of v2 natural provenance.
            if (chunk.getExistingDataOrNull(GENERATION.get()) != null || seedCursor(chunk) != null) return;
            chunk.setData(GENERATION.get(), new Generation(new WorldgenVaporSeed(), null));
            chunk.setUnsaved(true);
        }
    }

    static void finishLegacyGeneration(ChunkAccess chunk) {
        if (chunk.getExistingDataOrNull(GENERATION.get()) == null) {
            var done = new WorldgenVaporSeed();
            done.cancel(chunk.getSectionsCount()*4096);
            chunk.setData(GENERATION.get(),new Generation(done,null));
            chunk.setUnsaved(true);
        }
        seedCursor(chunk,-1);
    }

    static WorldgenVaporSeed generation(ChunkAccess chunk) {
        var state = chunk.getExistingDataOrNull(GENERATION.get());
        return state == null ? null : state.seed();
    }

    static boolean hasGenerationMarker(ChunkAccess chunk) { return chunk.getExistingDataOrNull(GENERATION.get()) != null; }

    /** Successful section writes before block callbacks: capture the first original source amount, including zero. */
    public static void rememberGeneratedVapor(LevelChunk chunk, BlockPos pos, BlockState before, BlockState after) {
        if (before == null || !(chunk.getLevel() instanceof net.minecraft.server.level.ServerLevel level)
            || !level.getServer().isSameThread()) return;
        recordGeneratedSectionWrite(chunk,pos,before,after);
    }

    // Shared with the real section/attachment regression; caller supplies the old state
    // returned by a completed palette write, never a speculative or failed mutation.
    static void recordGeneratedSectionWrite(ChunkAccess chunk, BlockPos pos, BlockState before, BlockState after) {
        if (before == null || before == after) return;
        var seed = generation(chunk);
        if (seed == null || seed.finished()) return;
        int index = WorldgenVaporSeed.index(chunk,pos);
        if (index < seed.cursor() || index >= chunk.getSectionsCount()*4096) return;
        int was = WorldgenVaporSeed.contribution(before), next = WorldgenVaporSeed.contribution(after);
        if (was != next) { seed.remember(index,was,next); chunk.setUnsaved(true); }
    }

    static CompoundTag generationSnapshot(ChunkAccess chunk) {
        var state = chunk.getExistingDataOrNull(GENERATION.get());
        return state == null ? null : state.seed() == null ? state.unreadable().copy() : state.seed().encode();
    }

    /** Reuse the ordinary attachment encoder when the chunk save event follows serialization. */
    static CompoundTag saveSnapshot(ChunkAccess chunk) {
        Snapshot snapshot = chunk.getExistingDataOrNull(DATA.get());
        return snapshot == null ? null : encodeSnapshot(snapshot);
    }

    private static CompoundTag encodeSnapshot(Snapshot snapshot) {
        if (snapshot.unreadable() != null) {
            return snapshot.unreadable().copy();
        }
        CompoundTag tag = new CompoundTag();
        tag.putInt("version", AtmosphereChunkData.VERSION);
        tag.putInt("cell_size", AtmosphereGridLayout.CELL_SIZE);
        tag.putIntArray("cells", AtmosphereChunkData.encode(snapshot.cells()));
        return tag;
    }

    public static void register(IEventBus modBus) {
        TYPES.register(modBus);
    }

    /** Safe for already-loaded chunks too; import once before simulation, never add twice. */
    public static List<AtmosphereChunkData.Cell> read(LevelChunk chunk) {
        Snapshot snapshot = chunk.getExistingDataOrNull(DATA.get());
        requireReadable(snapshot);
        return snapshot == null ? List.of() : snapshot.cells();
    }

    /** Server-thread only. Call after every mutation batch, not first during unload. */
    public static void write(LevelChunk chunk, List<AtmosphereChunkData.Cell> cells) {
        Snapshot previous = chunk.getExistingDataOrNull(DATA.get());
        requireReadable(previous);
        List<AtmosphereChunkData.Cell> snapshot = AtmosphereChunkData.validate(chunk.getPos().x, chunk.getPos().z,
            chunk.getMinBuildHeight(), chunk.getMaxBuildHeight(), cells);
        if ((previous == null && snapshot.isEmpty()) || (previous != null && previous.cells().equals(snapshot))) {
            return;
        }
        chunk.setData(DATA.get(), new Snapshot(snapshot, null));
        chunk.setUnsaved(true);
    }

    static void applyChanges(LevelChunk chunk, List<AtmosphereChunkData.Cell> changes) {
        if (changes.isEmpty()) return;
        Snapshot snapshot = chunk.getExistingDataOrNull(DATA.get());
        requireReadable(snapshot);
        ChunkCellIndex.checkChanges(changes, chunk.getPos().x, chunk.getPos().z,
            chunk.getMinBuildHeight(), chunk.getMaxBuildHeight(), AtmosphereGridLayout.CELL_SIZE);
        if (snapshot == null) {
            snapshot = new Snapshot(List.of(), null);
            snapshot.index().apply(changes);
            chunk.setData(DATA.get(), snapshot);
        } else {
            snapshot.index().apply(changes);
        }
        chunk.setUnsaved(true);
    }

    private static void requireReadable(Snapshot snapshot) {
        if (snapshot != null && snapshot.unreadable() != null) {
            throw new IllegalStateException("Unsupported/corrupt atmospheric chunk data retained; skip this chunk without overwriting it");
        }
    }

    private ForgeAtmosphereStorage() { }
}
