package io.github.brooswitminecraft.dynamicatmosphere;

import it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.DyeColor;

/**
 * The original color of every wool block in one chunk that an atmosphere recolored. Each entry also
 * holds the color we left the block in, so an entry whose block has another color is known to be stale.
 */
final class WoolRecords {
    /** Wool past this many recolored blocks in a chunk keeps its color. */
    static final int LIMIT = 4096;

    private final Int2ByteOpenHashMap colors = new Int2ByteOpenHashMap();

    /** Original color in the high four bits, the color we left in the low four. */
    static int pack(DyeColor original, DyeColor left) { return original.getId() << 4 | left.getId(); }
    static DyeColor original(int packed) { return DyeColor.byId(packed >> 4 & 15); }
    static DyeColor left(int packed) { return DyeColor.byId(packed & 15); }

    /** 12 bits of height from -2048 upward, then 4 bits each of z and x within the chunk. */
    private static int key(BlockPos pos) { return (pos.getY() + 2048) << 8 | (pos.getZ() & 15) << 4 | pos.getX() & 15; }

    synchronized boolean has(BlockPos pos) { return colors.containsKey(key(pos)); }
    synchronized boolean full() { return colors.size() >= LIMIT; }
    synchronized boolean isEmpty() { return colors.isEmpty(); }
    synchronized int size() { return colors.size(); }
    synchronized boolean remove(BlockPos pos) {
        int key = key(pos);
        if (!colors.containsKey(key)) return false;
        colors.remove(key);
        return true;
    }
    synchronized void put(BlockPos pos, DyeColor original, DyeColor left) { colors.put(key(pos), (byte)pack(original, left)); }

    /** The original color of the block at {@code pos}, or null without an entry that fits its color now. */
    synchronized DyeColor original(BlockPos pos, DyeColor now) {
        int key = key(pos);
        if (now == null || !colors.containsKey(key)) return null;
        int packed = colors.get(key);
        return left(packed) == now ? original(packed) : null;
    }

    /** Up to {@code count} positions, going round from entry {@code start}. */
    synchronized BlockPos[] some(int start, int count, int chunkX, int chunkZ) {
        var keys = colors.keySet().toIntArray();
        var result = new BlockPos[Math.min(count, keys.length)];
        for (int i = 0; i < result.length; i++) {
            int key = keys[(start + i) % keys.length];
            result[i] = new BlockPos(chunkX * 16 + (key & 15), (key >> 8) - 2048, chunkZ * 16 + (key >> 4 & 15));
        }
        return result;
    }

    /** One int per block: its key, then its two colors in the low eight bits. */
    synchronized int[] save() {
        return colors.int2ByteEntrySet().stream().mapToInt(e -> e.getIntKey() << 8 | e.getByteValue() & 255).toArray();
    }

    static WoolRecords load(int[] saved) {
        var records = new WoolRecords();
        for (int i = 0; i < Math.min(saved.length, LIMIT); i++) records.colors.put(saved[i] >>> 8, (byte)saved[i]);
        return records;
    }
}
