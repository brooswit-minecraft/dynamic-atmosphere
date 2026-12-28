package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** Immutable chunk-owned attachment; unsupported or corrupt payloads are retained verbatim. */
final class ForgeThermalStorage {
    private record Snapshot(List<ThermalChunkData.Cell> cells,CompoundTag unreadable) {}
    private static final DeferredRegister<AttachmentType<?>> TYPES=DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES,DynamicAtmosphereMod.MODID);
    private static final Supplier<AttachmentType<Snapshot>> DATA=TYPES.register("thermal",ForgeThermalStorage::attachmentType);
    private static AttachmentType<Snapshot> attachmentType(){
        return AttachmentType.builder(()->new Snapshot(List.of(),null)).serialize(new IAttachmentSerializer<CompoundTag,Snapshot>(){
            @Override public Snapshot read(IAttachmentHolder holder,CompoundTag tag,HolderLookup.Provider provider){
                if(!(holder instanceof ChunkAccess chunk))throw new IllegalArgumentException("thermal storage requires a chunk");
                return decode(chunk,tag);
            }
            @Override public CompoundTag write(Snapshot data,HolderLookup.Provider provider){return encode(data);}
        }).build();
    }
    private static Snapshot decode(ChunkAccess chunk,CompoundTag tag){
        try {
            if(!tag.contains("version",Tag.TAG_INT)||tag.getInt("version")!=ThermalChunkData.VERSION
                ||!tag.contains("cell_size",Tag.TAG_INT)||tag.getInt("cell_size")!=AtmosphereGridLayout.CELL_SIZE
                ||!tag.contains("cells",Tag.TAG_LONG_ARRAY))throw new IllegalArgumentException("unsupported thermal format");
            return new Snapshot(ThermalChunkData.decode(chunk.getPos().x,chunk.getPos().z,chunk.getMinBuildHeight(),
                chunk.getMaxBuildHeight(),tag.getLongArray("cells")),null);
        }catch(IllegalArgumentException e){return new Snapshot(List.of(),tag.copy());}
    }
    private static CompoundTag encode(Snapshot data){
        if(data.unreadable()!=null)return data.unreadable().copy();
        var tag=new CompoundTag();tag.putInt("version",ThermalChunkData.VERSION);
        tag.putInt("cell_size",AtmosphereGridLayout.CELL_SIZE);tag.putLongArray("cells",ThermalChunkData.encode(data.cells()));return tag;
    }
    static void register(IEventBus bus){TYPES.register(bus);}
    /** Test fixture registration mirrors the material attachment's plain-JUnit bootstrap seam. */
    static void registerForTesting(){
        ForgeMaterialStorage.registerForTesting();
        var id=net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(DynamicAtmosphereMod.MODID,"thermal");
        if(NeoForgeRegistries.ATTACHMENT_TYPES.containsKey(id))return;
        var key=net.minecraft.resources.ResourceKey.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,id);
        @SuppressWarnings("unchecked")
        var registry=(net.minecraft.core.WritableRegistry<AttachmentType<?>>)(net.minecraft.core.Registry<?>)NeoForgeRegistries.ATTACHMENT_TYPES;
        registry.register(key,attachmentType(),net.minecraft.core.RegistrationInfo.BUILT_IN);
    }
    static List<ThermalChunkData.Cell> read(ChunkAccess chunk){
        var snapshot=chunk.getExistingDataOrNull(DATA.get());requireReadable(snapshot);
        return snapshot==null?List.of():snapshot.cells();
    }
    static void write(ChunkAccess chunk,List<ThermalChunkData.Cell> cells){
        var previous=chunk.getExistingDataOrNull(DATA.get());requireReadable(previous);
        var next=ThermalChunkData.validate(chunk.getPos().x,chunk.getPos().z,chunk.getMinBuildHeight(),chunk.getMaxBuildHeight(),cells);
        if(previous==null&&next.isEmpty()||previous!=null&&previous.cells().equals(next))return;
        if(next.isEmpty())chunk.removeData(DATA.get());else chunk.setData(DATA.get(),new Snapshot(next,null));
        chunk.setUnsaved(true);
    }
    static CompoundTag saveSnapshot(ChunkAccess chunk){var snapshot=chunk.getExistingDataOrNull(DATA.get());return snapshot==null?null:encode(snapshot);}
    private static void requireReadable(Snapshot data){if(data!=null&&data.unreadable()!=null)
        throw new IllegalStateException("Unsupported/corrupt thermal chunk data retained; thermal simulation disabled for this chunk");}
    private ForgeThermalStorage(){}
}
