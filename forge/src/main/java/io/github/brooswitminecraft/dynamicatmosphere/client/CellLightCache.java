package io.github.brooswitminecraft.dynamicatmosphere.client;

import it.unimi.dsi.fastutil.longs.Long2ByteLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.function.LongToIntFunction;

/** Render-thread cache shared by overlapping materials. Reprobe visible positions in rotation. */
final class CellLightCache {
    static final int PROBES_PER_FRAME = 32;
    private static final int CAPACITY = 65536;
    private final Long2ByteLinkedOpenHashMap samples = new Long2ByteLinkedOpenHashMap();
    private final LongOpenHashSet seen = new LongOpenHashSet();
    private final LongArrayList visible = new LongArrayList();
    private int cursor;

    CellLightCache() {
        samples.defaultReturnValue((byte)-1);
    }

    void beginFrame() {
        visible.clear();
        seen.clear();
    }

    int visibility(long key) {
        if (seen.add(key)) visible.add(key);
        return samples.getAndMoveToLast(key);
    }

    void remember(long key, int sample) {
        samples.putAndMoveToLast(key,(byte)sample);
        if (samples.size() > CAPACITY) samples.removeFirstByte();
    }

    void refresh(LongToIntFunction sample) {
        if (visible.isEmpty()) return;
        cursor %= visible.size();
        int count = Math.min(PROBES_PER_FRAME,visible.size());
        for (int i=0; i<count; i++) {
            long key = visible.getLong(cursor);
            remember(key,sample.applyAsInt(key));
            if (++cursor == visible.size()) cursor = 0;
        }
    }
}
