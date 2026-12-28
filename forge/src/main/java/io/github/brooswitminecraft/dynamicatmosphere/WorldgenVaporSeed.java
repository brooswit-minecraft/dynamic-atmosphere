package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.util.LinkedHashMap;
import java.util.TreeMap;
import java.util.function.IntBinaryOperator;

/** Chunk-owned, resumable initial vapor grant. Positive contribution means water; negative means a luminous plant. */
final class WorldgenVaporSeed {
    static final int VERSION = 2;
    static final int PLANT = 4 * AtmosphereGridLayout.UNITS_PER_BLOCK;
    static final String MATERIAL = "dynamicatmosphere:vapor";
    private int cursor;
    private boolean cloudsDone;
    private boolean finished;
    private long retryAt; // non-persistent backoff, not part of the credit ledger
    private final TreeMap<Integer,Integer> originals = new TreeMap<>();
    private final LinkedHashMap<Integer,Integer> debt = new LinkedHashMap<>();

    int cursor() { return cursor; }
    synchronized void skip(int next) { cursor = next; }
    boolean cloudsDone() { return cloudsDone; }
    synchronized void finishClouds() { cloudsDone = true; }
    boolean finished() { return finished; }
    synchronized void finishBlocks() { finished = true; originals.clear(); }
    synchronized void cancel(int end) { cursor=end; cloudsDone=true; finishBlocks(); debt.clear(); }
    boolean active() { return !finished || !debt.isEmpty(); }
    boolean complete() { return finished && debt.isEmpty(); }
    boolean mayRetry(long tick) { return !finished || tick >= retryAt; }
    void backoff(long tick) { if (finished && !debt.isEmpty()) retryAt = tick + 20; }

    static boolean isSource(BlockState state) { return contribution(state) != 0; }

    static int contribution(BlockState state) {
        // Water-bearing solid hosts are not water blocks; bubble columns do occupy water volume.
        if (state.is(Blocks.WATER) || state.is(Blocks.BUBBLE_COLUMN)) {
            var fluid = state.getFluidState();
            if (fluid.getType() == Fluids.WATER || fluid.getType() == Fluids.FLOWING_WATER) return fluid.getAmount();
        }
        if (state.is(Blocks.GLOW_LICHEN)) return -PLANT;
        if ((state.is(Blocks.CAVE_VINES) || state.is(Blocks.CAVE_VINES_PLANT))
            && state.hasProperty(BlockStateProperties.BERRIES) && state.getValue(BlockStateProperties.BERRIES)) return -PLANT;
        return 0;
    }

    /** Same top-down order as the existing generation cursor. */
    static int index(ChunkAccess chunk, BlockPos pos) {
        return (chunk.getMaxBuildHeight() - 1 - pos.getY()) * 256 + ((pos.getZ() & 15) << 4) + (pos.getX() & 15);
    }

    /** Record the value at generation, not what a later player/flow has put here. */
    synchronized void remember(int index, int before, int after) {
        if (!finished && index >= cursor && before != after) originals.putIfAbsent(index, before);
    }

    synchronized boolean hasOriginalsIn(int start, int end) {
        Integer next = originals.ceilingKey(start);
        return next != null && next < end;
    }

    /** Apply the one source contribution and advance the cursor together for serialization. */
    synchronized void advance(int index, int current, int waterKey) {
        if (index != cursor || (waterKey & 1) != 0) throw new IllegalArgumentException("Generation cursor out of order");
        Integer was = originals.remove(index);
        int contribution = was == null ? current : was;
        grant(waterKey + (contribution < 0 ? 1 : 0), contribution);
        cursor++;
    }

    // One key per 4^3 cell per source kind. A water grant never moves from its cell;
    // a plant can use an open neighbouring cell in the same chunk if its own cell is sealed.
    static int debtKey(ChunkAccess chunk, BlockPos pos, int contribution) {
        int y = (pos.getY() - chunk.getMinBuildHeight()) / 4;
        int x = (pos.getX() & 15) / 4, z = (pos.getZ() & 15) / 4;
        return ((y * 16 + z * 4 + x) * 2) + (contribution < 0 ? 1 : 0);
    }

    static BlockPos debtPosition(ChunkAccess chunk, int key) {
        int cell = key / 2;
        return new BlockPos(chunk.getPos().getMinBlockX() + (cell % 4) * 4 + 2,
            chunk.getMinBuildHeight() + (cell / 16) * 4 + 2,
            chunk.getPos().getMinBlockZ() + ((cell / 4) % 4) * 4 + 2);
    }

    private void grant(int key, int contribution) {
        if (contribution != 0) debt.merge(key, Math.abs(contribution), Math::addExact);
    }

    /** Bounded, fair retry. The callback returns the exact credit (possibly zero or partial). */
    synchronized int drain(int budget, IntBinaryOperator credit) {
        int checks = Math.min(debt.size(), budget);
        for (int i = 0; i < checks; i++) {
            var entry = debt.pollFirstEntry();
            int n;
            try { n = credit.applyAsInt(entry.getKey(), entry.getValue()); }
            catch (RuntimeException failure) { debt.put(entry.getKey(),entry.getValue()); throw failure; }
            if (n < 0 || n > entry.getValue()) {
                debt.put(entry.getKey(),entry.getValue());
                throw new IllegalStateException("Invalid generation vapor credit");
            }
            if (n < entry.getValue()) debt.put(entry.getKey(), entry.getValue() - n);
        }
        return checks;
    }

    synchronized CompoundTag encode() {
        var tag = new CompoundTag();
        tag.putInt("version", VERSION);
        tag.putInt("cursor", cursor);
        tag.putBoolean("clouds_done", cloudsDone);
        tag.putBoolean("finished", finished);
        int[] before = new int[originals.size()*2], pending = new int[debt.size()*2];
        int i = 0;
        for (var e : originals.entrySet()) { before[i++] = e.getKey(); before[i++] = e.getValue(); }
        i = 0;
        for (var e : debt.entrySet()) { pending[i++] = e.getKey(); pending[i++] = e.getValue(); }
        tag.putIntArray("originals", before);
        tag.putIntArray("debt", pending);
        return tag;
    }

    static WorldgenVaporSeed decode(CompoundTag tag, int blocks) {
        if (!tag.contains("version", Tag.TAG_INT) || tag.getInt("version") != VERSION
            || !tag.contains("cursor", Tag.TAG_INT) || !tag.contains("clouds_done", Tag.TAG_BYTE)
            || !tag.contains("finished", Tag.TAG_BYTE) || !tag.contains("originals", Tag.TAG_INT_ARRAY)
            || !tag.contains("debt", Tag.TAG_INT_ARRAY)) throw new IllegalArgumentException("Invalid generation vapor version");
        var result = new WorldgenVaporSeed();
        result.cursor = tag.getInt("cursor");
        result.cloudsDone = tag.getBoolean("clouds_done");
        result.finished = tag.getBoolean("finished");
        int[] before = tag.getIntArray("originals"), pending = tag.getIntArray("debt");
        if (result.cursor < 0 || result.cursor > blocks || result.finished && result.cursor != blocks
            || (result.cursor > 0 || pending.length != 0) && !result.cloudsDone || result.finished && before.length != 0
            || before.length % 2 != 0 || before.length > blocks*2 || pending.length % 2 != 0 || pending.length > blocks/16)
            throw new IllegalArgumentException("Invalid generation vapor cursor");
        for (int i=0; i<before.length; i+=2) {
            int key = before[i], n = before[i+1];
            if (key < result.cursor || key >= blocks || n != -PLANT && (n < 0 || n > 8)
                || result.originals.putIfAbsent(key,n) != null) throw new IllegalArgumentException("Invalid generation vapor provenance");
        }
        // For every cell, debt must come only from blocks already passed by the top-down
        // cursor. Water and luminous plants are disjoint sources, including partial credit.
        var sourceCounts = new int[blocks/64];
        for (int i=0; i<pending.length; i+=2) {
            int key = pending[i], n = pending[i+1];
            int bound = (key & 1) == 0 ? 64*8 : 64*PLANT;
            if (key < 0 || key >= blocks/32 || n <= 0 || n > bound || result.debt.putIfAbsent(key,n) != null)
                throw new IllegalArgumentException("Invalid generation vapor debt");
            int perBlock = (key & 1) == 0 ? 8 : PLANT;
            int used = (n+perBlock-1)/perBlock;
            int cell = key/2;
            sourceCounts[cell] += used;
            if (sourceCounts[cell] > scannedBlocks(blocks,result.cursor,cell))
                throw new IllegalArgumentException("Generation vapor debt precedes source scan");
        }
        return result;
    }

    /** The exact intersection of one bottom-indexed 4^3 cell with the top-down scan prefix. */
    static int scannedBlocks(int blocks, int cursor, int cell) {
        int firstX=(cell%4)*4, firstZ=((cell/4)%4)*4;
        int topY=(cell/16)*4+3;
        int startY=blocks/256-1-topY;
        int count=0;
        for (int y=0;y<4;y++) for (int z=0;z<4;z++) {
            int row=(startY+y)*256+(firstZ+z)*16+firstX;
            count+=Math.clamp(cursor-row,0,4);
        }
        return count;
    }
}
