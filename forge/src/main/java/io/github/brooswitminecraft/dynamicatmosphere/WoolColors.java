package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * Wool blocks and sheep that an atmosphere recolors, one link of the color graph at a time. The color
 * each one had before is saved with its chunk or with the sheep until it is back to that color, or
 * until something else changes the block or dyes the sheep.
 */
public final class WoolColors {
    /** Recolored blocks one restoring rule looks at each time it visits a chunk. */
    static final int PER_VISIT = 64;

    private static final DeferredRegister<AttachmentType<?>> TYPES =
        DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, DynamicAtmosphereMod.MODID);
    private static final Supplier<AttachmentType<WoolRecords>> CHUNK = TYPES.register("wool_colors", () ->
        AttachmentType.builder(WoolRecords::new).serialize(new IAttachmentSerializer<IntArrayTag, WoolRecords>() {
            @Override public WoolRecords read(IAttachmentHolder holder, IntArrayTag tag, HolderLookup.Provider registries) {
                return WoolRecords.load(tag.getAsIntArray());
            }
            @Override public IntArrayTag write(WoolRecords records, HolderLookup.Provider registries) {
                return records.isEmpty() ? null : new IntArrayTag(records.save());
            }
        }).build());
    private static final Supplier<AttachmentType<Integer>> SHEEP = TYPES.register("sheep_color", () ->
        AttachmentType.builder(() -> 0).serialize(com.mojang.serialization.Codec.INT).build());

    /**
     * The block we are recoloring. Other code can change it again while we do, even to the color we want,
     * so only the state we are writing counts as ours. The chunk tells apart the same coordinates in two dimensions.
     */
    static final class Change {
        private final Object chunk;
        private final BlockPos pos;
        private Object writing;
        /** Whether what stands there now is from us, or was never touched. */
        private boolean ours = true;

        Change(Object chunk, BlockPos pos) { this.chunk = chunk; this.pos = pos.immutable(); }
        void write(Object state) { writing = state; }
        boolean ours() { return ours; }

        /** Hears of every change of a block, and tells whether this one is our own. */
        boolean wrote(Object otherChunk, BlockPos otherPos, Object state) {
            if (chunk != otherChunk || !pos.equals(otherPos)) return false;
            ours = state == writing;
            writing = null;
            return ours;
        }
    }

    /** The block or sheep we are recoloring right now, so its own change doesn't clear its record. */
    private static Change ourBlock;
    private static Sheep ourSheep;

    private WoolColors() { }

    public static void register(IEventBus bus) { TYPES.register(bus); }

    private static final class Wool {
        static final Map<Block, DyeColor> COLORS = new IdentityHashMap<>();
        static { for (var color : DyeColor.values()) COLORS.put(block(color), color); }
        static Block block(DyeColor color) {
            return BuiltInRegistries.BLOCK.get(ResourceLocation.withDefaultNamespace(color.getName() + "_wool"));
        }
    }

    static DyeColor color(BlockState state) { return Wool.COLORS.get(state.getBlock()); }
    static WoolRecords records(LevelChunk chunk) { return chunk.getExistingDataOrNull(CHUNK.get()); }

    /** One link from {@code now} toward {@code toward}, or null when there is nothing to change. */
    static DyeColor next(ColorGraph graph, DyeColor now, String toward) {
        if (!graph.colors().contains(now.getName()) || !graph.colors().contains(toward)) return null;
        var step = DyeColor.byName(graph.step(now.getName(), toward), null);
        return step == now ? null : step;
    }

    /** Moves one wool block of the 4x4x4 cell one link toward the rule's color. */
    static boolean recolorOne(ServerLevel level, BlockPos origin, AtmospherePack.Rule rule) {
        // getChunkNow also gives out a chunk that is still being loaded.
        if (!LoadedWriteNeighborhood.readable(level, origin, 0)) return false;
        var chunk = level.getChunkSource().getChunkNow(origin.getX() >> 4, origin.getZ() >> 4);
        int section = chunk == null ? -1 : chunk.getSectionIndex(origin.getY());
        if (section < 0 || section >= chunk.getSectionsCount()
            || !chunk.getSection(section).maybeHas(state -> color(state) != null)) return false;
        int start = level.random.nextInt(64);
        for (int i = 0; i < 64; i++) {
            int index = (start + i) % 64;
            var pos = origin.offset(index % 4, index / 16, index / 4 % 4);
            var now = color(chunk.getBlockState(pos));
            var next = now == null ? null : next(AtmospherePack.current.colors(), now, rule.target().getPath());
            if (next != null && recolor(level, chunk, pos, now, next)) return true;
        }
        return false;
    }

    private static boolean recolor(ServerLevel level, LevelChunk chunk, BlockPos pos, DyeColor now, DyeColor next) {
        // The change notifies the blocks around it; leave wool at the edge of the loaded land alone.
        if (!level.hasChunksAt(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) return false;
        var records = records(chunk);
        var known = records == null ? null : records.original(pos, now);
        var original = known == null ? now : known;
        if (next != original && records != null && records.full() && !records.has(pos)) return false;
        var change = new Change(chunk, pos);
        boolean changed;
        ourBlock = change;
        try {
            changed = ExactChange.apply(level, (at, state, flags) -> {
                change.write(state);
                try { return level.setBlock(at, state, flags); } finally { change.write(null); }
            }, pos, Wool.block(next).defaultBlockState(), null);
        } finally {
            ourBlock = null;
        }
        // What something else put there has no color to go back to, even when it looks like what we wanted.
        var left = changed ? next : now;
        if (!change.ours() || left == original || color(chunk.getBlockState(pos)) != left) forget(chunk, pos);
        else {
            chunk.getData(CHUNK.get()).put(pos, original, left);
            chunk.setUnsaved(true);
        }
        return changed;
    }

    private static void forget(LevelChunk chunk, BlockPos pos) {
        var records = records(chunk);
        if (records == null || !records.remove(pos)) return;
        if (records.isEmpty()) chunk.removeData(CHUNK.get());
        chunk.setUnsaved(true);
    }

    /**
     * Any other change of a wool block, by hand or not, makes its next color the original one. Called
     * right after the block is written, before anything that hears of the change can write another one.
     */
    public static void blockChanged(LevelChunk chunk, BlockPos pos, BlockState previous, BlockState next) {
        if (previous == next || !(chunk.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        boolean ours = ourBlock != null && ourBlock.wrote(chunk, pos, next);
        if (!ours && color(previous) != null) forget(chunk, pos);
    }

    /**
     * Moves the chunk's recolored wool toward its original colors, with one try per 4x4x4 cell of gas.
     * Wool we never changed is not looked at.
     */
    static void restore(ForgeAtmospherePrototype runtime, ServerLevel level, LevelChunk chunk, AtmospherePack.Rule rule) {
        // What stands in a chunk that is still being loaded says nothing about its records yet.
        if (!LoadedWriteNeighborhood.readable(level, chunk.getPos().getWorldPosition(), 0)) return;
        var records = records(chunk);
        if (records == null || records.isEmpty()) return;
        var tried = new HashSet<BlockPos>();
        for (var pos : records.some(level.random.nextInt(records.size()), PER_VISIT, chunk.getPos().x, chunk.getPos().z)) {
            var now = color(chunk.getBlockState(pos));
            var original = records.original(pos, now);
            if (original == null) { forget(chunk, pos); continue; }
            var next = next(AtmospherePack.current.colors(), now, original.getName());
            if (next != null && firstInCell(tried, pos)) runtime.applyRuleAt(level, pos, rule, () -> recolor(level, chunk, pos, now, next));
        }
    }

    /** Whether {@code pos} is the first one given for its cell; {@code cells} remembers them. */
    static boolean firstInCell(Set<BlockPos> cells, BlockPos pos) {
        int size = AtmosphereGridLayout.CELL_SIZE;
        return cells.add(new BlockPos(Math.floorDiv(pos.getX(), size), Math.floorDiv(pos.getY(), size), Math.floorDiv(pos.getZ(), size)));
    }

    /** The color the sheep had before we changed it, or null when we didn't or it was dyed since. */
    static DyeColor original(Sheep sheep) {
        var packed = sheep.getExistingDataOrNull(SHEEP.get());
        return packed == null || WoolRecords.left(packed) != sheep.getColor() ? null : WoolRecords.original(packed);
    }

    /** At most one of the due rules recolors the sheep, by one link. */
    static void sheepTurn(ForgeAtmospherePrototype runtime, ServerLevel level, Sheep sheep, List<AtmospherePack.Rule> due) {
        int start = level.random.nextInt(due.size());
        for (int i = 0; i < due.size(); i++) {
            var rule = due.get((start + i) % due.size());
            var now = sheep.getColor();
            var known = original(sheep);
            var toward = rule.target() != null ? rule.target().getPath() : known == null ? null : known.getName();
            var next = toward == null ? null : next(AtmospherePack.current.colors(), now, toward);
            if (next != null && runtime.applyRuleAt(level, sheep.blockPosition(), rule,
                () -> recolor(sheep, known == null ? now : known, next))) return;
        }
    }

    private static boolean recolor(Sheep sheep, DyeColor original, DyeColor next) {
        ourSheep = sheep;
        try { sheep.setColor(next); } finally { ourSheep = null; }
        if (sheep.getColor() != next) return false;
        if (next == original) sheep.removeData(SHEEP.get());
        else sheep.setData(SHEEP.get(), WoolRecords.pack(original, next));
        return true;
    }

    /** Called before a sheep takes a color for any reason but loading its saved data. */
    public static void sheepColored(Sheep sheep, DyeColor color) {
        if (sheep == ourSheep || sheep.level().isClientSide || sheep.getColor() == color) return;
        if (sheep.hasData(SHEEP.get())) sheep.removeData(SHEEP.get());
    }

    /** Called after a sheep has read its saved data, which may have given it another color. */
    public static void sheepLoaded(Sheep sheep) {
        if (!sheep.level().isClientSide && sheep.hasData(SHEEP.get()) && original(sheep) == null) sheep.removeData(SHEEP.get());
    }
}
