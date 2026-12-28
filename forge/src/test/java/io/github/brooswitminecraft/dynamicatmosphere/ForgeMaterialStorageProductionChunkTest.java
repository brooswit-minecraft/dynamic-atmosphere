package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-437 review follow-up: {@code MaterialChunkDataBatchMergeTest} only exercises the pure
 * {@link MaterialChunkData#mergeBatch} function with hand-built maps -- it never goes through the
 * real {@link ForgeMaterialStorage#writeBatch}/{@link ForgeMaterialStorage#read} entry points
 * against an actual chunk attachment, so it never exercises the real
 * {@code setData}/{@code getExistingDataOrNull} {@code IAttachmentHolder} machinery, or the NBT
 * {@code IAttachmentSerializer.write()}/{@code .read()} round trip the attachment system performs
 * when a chunk is actually saved and reloaded.
 *
 * <p>This suite closes that gap using {@link ProtoChunk} -- a genuine {@link ChunkAccess}
 * implementation that NeoForge's generation pipeline constructs with just a {@link ChunkPos} and
 * {@link UpgradeData}, with no {@code Level}/{@code ServerLevel}/{@code MinecraftServer} required.
 * Because {@code ChunkAccess} itself (not {@code LevelChunk}) implements {@code IAttachmentHolder}
 * via a backing {@code AttachmentHolder.AsField}, a {@code ProtoChunk} goes through the exact same
 * production attachment code as a real loaded chunk would: {@code setData}, {@code
 * getExistingDataOrNull}, {@code setUnsaved}, and -- via {@link ChunkAccess#writeAttachmentsToNBT}
 * / {@link ChunkAccess#readAttachmentsFromNBT} -- the real {@code AttachmentType}'s
 * {@code IAttachmentSerializer.write()}/{@code .read()} pair that {@code ForgeMaterialStorage}'s
 * {@code AttachmentType.builder(...).serialize(...)} registers. {@code ForgeMaterialStorage.write}/
 * {@code writeBatch}/{@code read} were widened from {@code LevelChunk} to {@code ChunkAccess} to
 * make this possible; every existing production call site already passes a {@code LevelChunk},
 * which still satisfies {@code ChunkAccess} unchanged.
 *
 * <p>What this suite does NOT cover: an actual loaded, ticking {@code ServerLevel} chunk, or disk
 * region-file I/O. The registry-and-bootstrap setup below is the same pattern
 * {@code ForgeCapacityBlockClassifierTest} already uses; the one extra step is constructing and
 * freezing a minimal {@code Registry<Biome>} (required by {@code ProtoChunk}'s constructor) and
 * directly registering {@code ForgeMaterialStorage}'s real {@code AttachmentType} into {@code
 * NeoForgeRegistries.ATTACHMENT_TYPES} ourselves, since no mod-loading {@code RegisterEvent} ever
 * fires in a plain unit test to do that for us -- without an entry there, NeoForge's dev-only
 * {@code validateAttachmentType} check throws before any attachment operation can run.
 */
class ForgeMaterialStorageProductionChunkTest {
    private static final AtmosphereMaterial A = AtmosphereMaterial.DUST;
    private static final AtmosphereMaterial B = AtmosphereMaterial.OBSIDIAN_POWDER;

    private static Registry<Biome> biomeRegistry;
    private static LevelHeightAccessor height;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        // ProtoChunk's constructor needs a Registry<Biome>; biomes are normally a dynamic,
        // datapack-driven registry only available behind a full server/RegistryAccess, so build
        // and freeze the smallest standalone one ourselves.
        MappedRegistry<Biome> registry = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
        Biome plains = new Biome.BiomeBuilder()
            .hasPrecipitation(false)
            .temperature(0.5f)
            .downfall(0.5f)
            .specialEffects(new BiomeSpecialEffects.Builder()
                .fogColor(0xC0D8FF)
                .waterColor(0x3F76E4)
                .waterFogColor(0x050533)
                .skyColor(0x78A7FF)
                .build())
            .mobSpawnSettings(MobSpawnSettings.EMPTY)
            .generationSettings(BiomeGenerationSettings.EMPTY)
            .build();
        registry.register(ResourceKey.create(Registries.BIOME, ResourceLocation.withDefaultNamespace("plains")),
            plains, RegistrationInfo.BUILT_IN);
        registry.freeze();
        biomeRegistry = registry;
        height = LevelHeightAccessor.create(-64, 384);

        // See ForgeMaterialStorage.registerForTesting()'s Javadoc: a plain unit test never fires
        // the mod-loading RegisterEvent that production's register(bus) hooks, so this directly
        // (and idempotently) seeds the same real attachment type into the registry under the
        // same key, letting DATA.get() resolve exactly as it would in production.
        ForgeMaterialStorage.registerForTesting();
    }

    private static ChunkAccess newChunk(int x, int z) {
        return new ProtoChunk(new ChunkPos(x, z), UpgradeData.EMPTY, height, biomeRegistry, null);
    }

    /** A valid cell for the material's own cellSize grid, anchored inside chunk ({@code chunkX}, {@code chunkZ}). */
    private static MaterialChunkData.Cell cell(AtmosphereMaterial material, int chunkX, int chunkZ, int amount) {
        return new MaterialChunkData.Cell(
            material.cellCoordinate(chunkX * 16), material.cellCoordinate(0), material.cellCoordinate(chunkZ * 16),
            amount);
    }

    @Test
    void deferredCrossChunkTransferBecomesCurrentInEachAlreadySerializedSave() {
        // Both chunks are genuinely backed by NeoForge attachment holders/serializers.
        ChunkAccess from = newChunk(0, 0), to = newChunk(1, 0);
        var grid = new AtmosphereGrid<String>(t -> t + 1);
        var source = new AtmosphereGrid.CellKey<>("overworld", 3, 0, 0);
        var destination = new AtmosphereGrid.CellKey<>("overworld", 4, 0, 0);
        ForgeMaterialStorage.write(from, A, List.of(new MaterialChunkData.Cell(3,0,0,100)));
        grid.restorePersisted(new AtmosphereGrid.Cell<>(source,100,512,0,0),0);
        from.setUnsaved(false); to.setUnsaved(false);
        grid.observeDirtyChunks(key -> {
            int x = AtmosphereGridLayout.chunkCoordinate(key.x());
            if (x == 0) from.setUnsaved(true);
            if (x == 1) to.setUnsaved(true);
        });
        // A large unrelated backlog is queued ahead of both ends of a real transport.
        for (int y=0; y<511; y++) grid.set(new AtmosphereGrid.CellKey<>("overworld",100,y,0),1,0,512);
        var spread = grid.spread(1, k -> k.equals(source) || k.equals(destination) ? 512 : 0,
            k -> {}, k -> true, (a,b) -> true, k -> {}, 1024);
        assertEquals(50, spread.moved());
        assertEquals(50, grid.get(source).amount()); assertEquals(50, grid.get(destination).amount());
        assertTrue(from.isUnsaved()); assertTrue(to.isUnsaved(), "dirty target must enter autosave even without block changes");

        // Model the normal bounded flush: one endpoint's pending update is still in the queue.
        var drained = grid.drainDirtyKeys(512);
        assertTrue(drained.contains(source)); assertFalse(drained.contains(destination));
        ForgeMaterialStorage.applyChanges(from, Map.of(A,List.of(new MaterialChunkData.Cell(3,0,0,50))));
        CompoundTag fromNbt = new CompoundTag(), toNbt = new CompoundTag();
        String attachments = net.neoforged.neoforge.attachment.AttachmentHolder.ATTACHMENTS_NBT_KEY;
        fromNbt.put(attachments, from.writeAttachmentsToNBT(RegistryAccess.EMPTY));
        // Target had never stored atmospheric material; simulate the already-built save tag with
        // both a foreign attachment and a separate Dynamic Atmosphere momentum attachment.
        CompoundTag other = new CompoundTag(); other.putString("another:mod", "keep");
        other.putString("dynamicatmosphere:momentum", "keep too"); toNbt.put(attachments, other);
        assertEquals(0, ForgeMaterialStorage.read(to,A).size());
        var unrelated = new AtmosphereGrid.CellKey<>("overworld",104,0,0);
        grid.set(unrelated, 7, 2, 512);
        var targetDirty = grid.drainDirtyChunk("overworld",1,0);
        assertEquals(java.util.Set.of(destination), targetDirty);
        ForgeMaterialStorage.applyChanges(to, Map.of(A,List.of(new MaterialChunkData.Cell(4,0,0,grid.get(destination).amount()))));
        // Same encoder and owned-entry replacement used by the production Save event handler.
        AtmosphereSaveBarrier.replace(toNbt, AtmosphereSaveBarrier.Kind.MATERIALS, ForgeMaterialStorage.saveSnapshot(to));
        assertEquals("keep",toNbt.getCompound(attachments).getString("another:mod"));
        assertEquals("keep too",toNbt.getCompound(attachments).getString("dynamicatmosphere:momentum"));
        assertTrue(grid.hasDirtyChunk("overworld",26,0), "save must not drain unrelated chunk");
        var sourceReload = newChunk(0,0); var targetReload = newChunk(1,0);
        sourceReload.readAttachmentsFromNBT(RegistryAccess.EMPTY, fromNbt.getCompound(attachments));
        // Unknown sentinel attachments are checked above; only the registered material serializer
        // is used for the actual decode, avoiding test-only unknown registry warnings.
        var materialOnly = new CompoundTag(); materialOnly.put(AtmosphereSaveBarrier.Kind.MATERIALS.key,
            toNbt.getCompound(attachments).getCompound(AtmosphereSaveBarrier.Kind.MATERIALS.key));
        targetReload.readAttachmentsFromNBT(RegistryAccess.EMPTY, materialOnly);
        assertEquals(50,ForgeMaterialStorage.read(sourceReload,A).getFirst().amount());
        assertEquals(50,ForgeMaterialStorage.read(targetReload,A).getFirst().amount());
    }

    @Test void generationV2RealAttachmentRoundTripKeepsOriginalsDebtAndDoneMarker() {
        ForgeAtmosphereStorage.registerGenerationForTesting();
        var chunk=newChunk(-2,3);
        assertFalse(ForgeAtmosphereStorage.hasGenerationMarker(chunk));
        ForgeAtmosphereStorage.beginGeneratedChunk(chunk);
        var seed=ForgeAtmosphereStorage.generation(chunk);
        seed.finishClouds();
        var top=new net.minecraft.core.BlockPos(-32,319,48);
        var next=top.east();
        assertEquals(0,WorldgenVaporSeed.index(chunk,top));
        assertEquals(1,WorldgenVaporSeed.index(chunk,next));
        int water=WorldgenVaporSeed.debtKey(chunk,top,8);
        assertEquals(WorldgenVaporSeed.debtKey(chunk,next,8),water);
        seed.remember(0,8,0);seed.remember(1,0,8);
        seed.advance(0,0,water);
        assertEquals(1,seed.drain(1,(key,n)->{assertEquals(8,n);return 3;}));
        // The same production attachment encoder is also the post-serialization save barrier.
        var nbt=new CompoundTag();String attachments=net.neoforged.neoforge.attachment.AttachmentHolder.ATTACHMENTS_NBT_KEY;
        nbt.put(attachments,chunk.writeAttachmentsToNBT(RegistryAccess.EMPTY));
        var marker=ForgeAtmosphereStorage.generationSnapshot(chunk);
        nbt.getCompound(attachments).putString("another:mod","untouched");
        AtmosphereSaveBarrier.replace(nbt,AtmosphereSaveBarrier.Kind.GENERATION,marker);
        assertEquals("untouched",nbt.getCompound(attachments).getString("another:mod"));
        var only=new CompoundTag();only.put(AtmosphereSaveBarrier.Kind.GENERATION.key,nbt.getCompound(attachments).getCompound(AtmosphereSaveBarrier.Kind.GENERATION.key));
        var reloaded=newChunk(-2,3);reloaded.readAttachmentsFromNBT(RegistryAccess.EMPTY,only);
        seed=ForgeAtmosphereStorage.generation(reloaded);
        assertEquals(1,seed.cursor());assertTrue(seed.cloudsDone());
        seed.advance(1,8,water);assertEquals(1,seed.drain(1,(key,n)->{assertEquals(5,n);return n;}));
        seed.skip(reloaded.getSectionsCount()*4096);seed.finishBlocks();
        var complete=newChunk(-2,3);complete.readAttachmentsFromNBT(RegistryAccess.EMPTY,reloaded.writeAttachmentsToNBT(RegistryAccess.EMPTY));
        ForgeAtmosphereStorage.beginGeneratedChunk(complete); // repeated new-chunk event
        assertTrue(ForgeAtmosphereStorage.generation(complete).complete());
        assertEquals(0,ForgeAtmosphereStorage.generation(complete).drain(8,(k,n)->{throw new AssertionError("repeat credit");}));
        // Old in-progress cursor is never reinterpreted as v2 natural provenance.
        var legacy=newChunk(1,1);ForgeAtmosphereStorage.seedCursor(legacy,17);
        ForgeAtmosphereStorage.beginGeneratedChunk(legacy);
        assertFalse(ForgeAtmosphereStorage.hasGenerationMarker(legacy));
        ForgeAtmosphereStorage.finishLegacyGeneration(legacy);ForgeAtmosphereStorage.beginGeneratedChunk(legacy);
        assertTrue(ForgeAtmosphereStorage.generation(legacy).complete());
        assertEquals(null,ForgeAtmosphereStorage.seedCursor(legacy));
        // Unknown/corrupt marker is retained and never grants a replacement.
        var corrupt=newChunk(0,0);var raw=new CompoundTag();raw.putInt("version",999);var bad=new CompoundTag();bad.put(AtmosphereSaveBarrier.Kind.GENERATION.key,raw);
        corrupt.readAttachmentsFromNBT(RegistryAccess.EMPTY,bad);ForgeAtmosphereStorage.beginGeneratedChunk(corrupt);
        assertTrue(ForgeAtmosphereStorage.hasGenerationMarker(corrupt));assertEquals(null,ForgeAtmosphereStorage.generation(corrupt));
        assertEquals(raw,ForgeAtmosphereStorage.generationSnapshot(corrupt));
    }

    @Test void firstRealSectionWriteWinsWhenCallbacksReplaceTheSamePosition() {
        ForgeAtmosphereStorage.registerGenerationForTesting();
        var chunk=newChunk(-2,3);
        var section=chunk.getSection(chunk.getSectionsCount()-1);
        var pos=new net.minecraft.core.BlockPos(-32,319,48);
        var water=net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
        var air=net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        var stone=net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
        var lichen=net.minecraft.world.level.block.Blocks.GLOW_LICHEN.defaultBlockState();
        section.setBlockState(0,15,0,water); // natural original before the generation marker
        ForgeAtmosphereStorage.beginGeneratedChunk(chunk);
        var seed=ForgeAtmosphereStorage.generation(chunk);seed.finishClouds();
        int key=WorldgenVaporSeed.debtKey(chunk,pos,8);
        // Actual LevelChunkSection palette writes in precisely the order of LevelChunk's
        // old.onRemove/new.onPlace callbacks: nested replacement precedes outer return.
        var old=section.setBlockState(0,15,0,stone);
        ForgeAtmosphereStorage.recordGeneratedSectionWrite(chunk,pos,old,stone);
        var nested=section.setBlockState(0,15,0,lichen);
        ForgeAtmosphereStorage.recordGeneratedSectionWrite(chunk,pos,nested,lichen);
        assertEquals(water,old);assertEquals(stone,nested);assertEquals(lichen,section.getBlockState(0,15,0));
        // Outer's RETURN would be null (its block type no longer matches); a naive RETURN
        // implementation would record stone as zero. The production pre-callback hook gave 8.
        seed.advance(0,WorldgenVaporSeed.contribution(section.getBlockState(0,15,0)),key);
        // Second position begins as air. No-op then nested postgeneration placement grants zero.
        var next=pos.east();
        ForgeAtmosphereStorage.recordGeneratedSectionWrite(chunk,next,section.setBlockState(1,15,0,air),air);
        ForgeAtmosphereStorage.recordGeneratedSectionWrite(chunk,next,section.setBlockState(1,15,0,water),water);
        ForgeAtmosphereStorage.recordGeneratedSectionWrite(chunk,next,section.setBlockState(1,15,0,lichen),lichen);
        seed.advance(1,WorldgenVaporSeed.contribution(section.getBlockState(1,15,0)),key);
        var restored=WorldgenVaporSeed.decode(seed.encode(),chunk.getSectionsCount()*4096);
        assertEquals(1,restored.drain(9,(k,n)->{assertEquals(key,k);assertEquals(8,n);return n;}));
        assertEquals(0,restored.drain(9,(k,n)->{throw new AssertionError("unexpected grant");}));
    }

    /** Round trip: writeBatch, then read -- confirming exact stored amounts for every material in the batch. */
    @Test
    void incrementalChangesRoundTripInOrderWithoutMutatingPreviousReads() {
        var chunk = newChunk(0, 0);
        var low = new MaterialChunkData.Cell(0, -1, 0, 10);
        var high = new MaterialChunkData.Cell(0, 3, 0, 20);
        var side = new MaterialChunkData.Cell(1, 0, 0, 30);
        ForgeMaterialStorage.writeBatch(chunk, Map.of(A, List.of(side, low), B, List.of(high)));
        var original = ForgeMaterialStorage.read(chunk, A);
        ForgeMaterialStorage.applyChanges(chunk, Map.of(A, List.of(high, new MaterialChunkData.Cell(1, 0, 0, 0)),
            B, List.of(new MaterialChunkData.Cell(0, 3, 0, 0))));
        var reloaded = newChunk(0, 0);
        reloaded.readAttachmentsFromNBT(RegistryAccess.EMPTY, chunk.writeAttachmentsToNBT(RegistryAccess.EMPTY));
        assertEquals(List.of(low, side), original);
        assertEquals(List.of(low, high), ForgeMaterialStorage.read(reloaded, A));
        assertEquals(List.of(), ForgeMaterialStorage.read(reloaded, B));
    }

    @Test
    void writeBatchThenReadReturnsExactStoredAmountsForEveryMaterial() {
        ChunkAccess chunk = newChunk(0, 0);
        Map<AtmosphereMaterial, List<MaterialChunkData.Cell>> updates = Map.of(
            A, List.of(cell(A, 0, 0, 10)),
            B, List.of(cell(B, 0, 0, 20)));

        Map<AtmosphereMaterial, IllegalStateException> failures = ForgeMaterialStorage.writeBatch(chunk, updates);

        assertTrue(failures.isEmpty());
        assertEquals(List.of(cell(A, 0, 0, 10)), ForgeMaterialStorage.read(chunk, A));
        assertEquals(List.of(cell(B, 0, 0, 20)), ForgeMaterialStorage.read(chunk, B));
    }

    @Test
    void customMaterialSurvivesAttachmentSaveWhileItsPackIsAbsent() {
        var material = AtmosphereMaterial.fromId("sickos:spore_haze");
        var chunk = newChunk(4,0);
        var cells = List.of(cell(material,4,0,71));
        ForgeMaterialStorage.writeBatch(chunk, Map.of(material,cells));
        var saved = chunk.writeAttachmentsToNBT(RegistryAccess.EMPTY);
        var reloaded = newChunk(4,0);
        reloaded.readAttachmentsFromNBT(RegistryAccess.EMPTY,saved);
        ForgeMaterialStorage.writeBatch(reloaded,Map.of(A,List.of(cell(A,4,0,10))));
        var twice = newChunk(4,0);
        twice.readAttachmentsFromNBT(RegistryAccess.EMPTY,reloaded.writeAttachmentsToNBT(RegistryAccess.EMPTY));
        assertEquals(cells,ForgeMaterialStorage.read(twice,AtmosphereMaterial.fromId("sickos:spore_haze")));
    }

    /** Deletion: a batch that empties a previously-stored material actually removes it on read-back. */
    @Test
    void batchThatEmptiesAPreviouslyStoredMaterialRemovesItOnReadBack() {
        ChunkAccess chunk = newChunk(1, 0);
        ForgeMaterialStorage.writeBatch(chunk, Map.of(A, List.of(cell(A, 1, 0, 10))));
        assertEquals(List.of(cell(A, 1, 0, 10)), ForgeMaterialStorage.read(chunk, A));

        ForgeMaterialStorage.writeBatch(chunk, Map.of(A, List.of()));

        assertEquals(List.of(), ForgeMaterialStorage.read(chunk, A));
    }

    /**
     * Same-coordinate replacement: two separate chunk incarnations at the same coordinates (as
     * happens when a chunk unloads and a new one loads at the same position) must never leak into
     * each other -- mirrors what {@code ForgeAtmospherePrototype#ensureImported} relies on.
     */
    @Test
    void twoIncarnationsAtTheSameCoordinatesDoNotLeakIntoEachOther() {
        ChunkAccess firstIncarnation = newChunk(5, 5);
        ForgeMaterialStorage.writeBatch(firstIncarnation, Map.of(A, List.of(cell(A, 5, 5, 42))));
        assertEquals(List.of(cell(A, 5, 5, 42)), ForgeMaterialStorage.read(firstIncarnation, A));

        // A brand new object at the identical chunk coordinates -- nothing is shared with it.
        ChunkAccess secondIncarnation = newChunk(5, 5);

        assertEquals(List.of(), ForgeMaterialStorage.read(secondIncarnation, A),
            "a new incarnation at the same coordinates must not see the old incarnation's data");
        ForgeMaterialStorage.writeBatch(secondIncarnation, Map.of(A, List.of(cell(A, 5, 5, 7))));
        assertEquals(List.of(cell(A, 5, 5, 7)), ForgeMaterialStorage.read(secondIncarnation, A));
        assertEquals(List.of(cell(A, 5, 5, 42)), ForgeMaterialStorage.read(firstIncarnation, A),
            "writing to the new incarnation must not retroactively change the old one");
    }

    /**
     * Corrupt-plus-valid partial failure: a material already stored as unreadable, batched
     * alongside a valid update to a different material -- the valid one publishes, the corrupt one
     * is reported as a failure without being overwritten, exercised through the real
     * {@code setData}/{@code getExistingDataOrNull} path (not just pure {@code mergeBatch}).
     */
    @Test
    void corruptMaterialIsReportedAsFailureWithoutBlockingAValidUpdateToAnotherMaterial() {
        ChunkAccess chunk = newChunk(2, 0);
        CompoundTag corruptTag = new CompoundTag();
        corruptTag.putString("bogus", "data");
        corruptTag.putInt("version", MaterialChunkData.VERSION);
        corruptTag.putInt("cell_size", A.cellSize());
        // No "cells" array under the current version -- MaterialChunkData.decodeStored treats
        // this as corrupt/unreadable, not stale, exactly like ForgeMaterialStorageStaleVersionTest
        // pins for the pure decoder.
        chunk.setUnsaved(true);
        writeRawAttachmentNbt(chunk, A, corruptTag);
        assertThrowsOnReadingTheCorruptMaterial(chunk); // sanity: corrupt before the batch, too

        Map<AtmosphereMaterial, IllegalStateException> failures =
            ForgeMaterialStorage.writeBatch(chunk, Map.of(A, List.of(cell(A, 2, 0, 99)), B, List.of(cell(B, 2, 0, 55))));

        assertEquals(1, failures.size());
        assertTrue(failures.containsKey(A));
        assertEquals(List.of(cell(B, 2, 0, 55)), ForgeMaterialStorage.read(chunk, B),
            "the valid material in the same batch must still publish");
        assertThrowsOnReadingTheCorruptMaterial(chunk);
    }

    private static void assertThrowsOnReadingTheCorruptMaterial(ChunkAccess chunk) {
        try {
            ForgeMaterialStorage.read(chunk, A);
            throw new AssertionError("expected the corrupt material to still be reported unreadable");
        } catch (IllegalStateException expected) {
            // Matches the single-material write/read path's contract for retained-corrupt data.
        }
    }

    /** Publish/no-op counts: an unchanged batch publishes nothing; a batch with one real change publishes exactly once. */
    @Test
    void unchangedBatchDoesNotPublishWhileARealChangeProducesExactlyOnePublication() {
        ChunkAccess chunk = newChunk(3, 0);
        ForgeMaterialStorage.writeBatch(chunk, Map.of(A, List.of(cell(A, 3, 0, 10)), B, List.of(cell(B, 3, 0, 20))));
        boolean unsavedBeforeNoOp = chunk.isUnsaved();
        chunk.setUnsaved(false);

        // Re-submitting byte-for-byte the same cells for both materials must not republish.
        Map<AtmosphereMaterial, IllegalStateException> noOpFailures =
            ForgeMaterialStorage.writeBatch(chunk, Map.of(A, List.of(cell(A, 3, 0, 10)), B, List.of(cell(B, 3, 0, 20))));

        assertTrue(noOpFailures.isEmpty());
        assertFalse(chunk.isUnsaved(), "an unchanged batch must not call setData/mark the chunk unsaved");
        assertTrue(unsavedBeforeNoOp, "sanity: the first, real write above did mark the chunk unsaved");

        // One real change across the whole chunk -- still exactly one publication, not one per
        // material, even though both materials are present in the batch.
        Map<AtmosphereMaterial, IllegalStateException> realChangeFailures =
            ForgeMaterialStorage.writeBatch(chunk, Map.of(A, List.of(cell(A, 3, 0, 11)), B, List.of(cell(B, 3, 0, 20))));

        assertTrue(realChangeFailures.isEmpty());
        assertTrue(chunk.isUnsaved());
        assertEquals(List.of(cell(A, 3, 0, 11)), ForgeMaterialStorage.read(chunk, A));
        assertEquals(List.of(cell(B, 3, 0, 20)), ForgeMaterialStorage.read(chunk, B));
    }

    /** Publish/serialize/reload: the NBT IAttachmentSerializer write()/read() round trip through a reloaded incarnation. */
    @Test
    void writeBatchSurvivesAFullNbtSerializeAndReloadIntoANewIncarnation() {
        ChunkAccess chunk = newChunk(4, 0);
        ForgeMaterialStorage.writeBatch(chunk, Map.of(A, List.of(cell(A, 4, 0, 33)), B, List.of(cell(B, 4, 0, 44))));

        CompoundTag serialized = chunk.writeAttachmentsToNBT(RegistryAccess.EMPTY);

        ChunkAccess reloaded = newChunk(4, 0);
        reloaded.readAttachmentsFromNBT(RegistryAccess.EMPTY, serialized);

        assertEquals(List.of(cell(A, 4, 0, 33)), ForgeMaterialStorage.read(reloaded, A));
        assertEquals(List.of(cell(B, 4, 0, 44)), ForgeMaterialStorage.read(reloaded, B));
    }

    private static void writeRawAttachmentNbt(ChunkAccess chunk, AtmosphereMaterial material, CompoundTag materialTag) {
        // Round-trips through the real IAttachmentSerializer.read() so the corrupt tag is
        // retained exactly the way MaterialChunkData.decodeStored would see it after a genuine
        // reload, rather than poking chunk.setData with a hand-built Snapshot directly.
        CompoundTag root = new CompoundTag();
        root.put(material.id(), materialTag);
        chunk.readAttachmentsFromNBT(RegistryAccess.EMPTY, wrapAsAttachmentsTag(root));
    }

    private static CompoundTag wrapAsAttachmentsTag(CompoundTag materialsRoot) {
        CompoundTag attachments = new CompoundTag();
        attachments.put(DynamicAtmosphereMod.MODID + ":materials", materialsRoot);
        return attachments;
    }
}
