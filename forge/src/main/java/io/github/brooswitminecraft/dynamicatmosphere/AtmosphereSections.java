package io.github.brooswitminecraft.dynamicatmosphere;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid.Cell;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid.CellKey;

/** Per-material live storage. Chunk coordinates contain 4x4x4-cell sections. */
final class AtmosphereSections<D> {
    private static final class Entry<D> {
        Cell<D> value;
        Entry<D> previous, next;
        Entry(Cell<D> value) { this.value = value; }
    }

    private static final class Section<D> {
        @SuppressWarnings("unchecked")
        final Entry<D>[] slots = (Entry<D>[]) new Entry<?>[64];
        int count;
    }

    private static final class Chunk<D> {
        final Int2ObjectOpenHashMap<Section<D>> sections = new Int2ObjectOpenHashMap<>();
    }

    private final Map<D, Long2ObjectOpenHashMap<Chunk<D>>> dimensions = new HashMap<>();
    // Last successful lookup: nearby accesses normally stay in this section.
    private D cachedDimension;
    private int cachedX, cachedY, cachedZ;
    private Section<D> cached;
    private Entry<D> first, last;
    private int size;

    private static long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private static int slot(CellKey<?> key) {
        return (key.x() & 3) | ((key.y() & 3) << 2) | ((key.z() & 3) << 4);
    }

    private Section<D> section(CellKey<D> key, boolean create) {
        int x = key.x() >> 2, y = key.y() >> 2, z = key.z() >> 2;
        if (cached != null && cachedX == x && cachedY == y && cachedZ == z
            && Objects.equals(cachedDimension, key.dimension())) return cached;
        var chunks = dimensions.get(key.dimension());
        if (chunks == null) {
            if (!create) return null;
            chunks = new Long2ObjectOpenHashMap<>();
            dimensions.put(key.dimension(), chunks);
        }
        long pos = chunkKey(x, z);
        var chunk = chunks.get(pos);
        if (chunk == null) {
            if (!create) return null;
            chunk = new Chunk<>();
            chunks.put(pos, chunk);
        }
        var page = chunk.sections.get(y);
        if (page == null) {
            if (!create) return null;
            page = new Section<>();
            chunk.sections.put(y, page);
        }
        cachedDimension = key.dimension();
        cachedX = x;
        cachedY = y;
        cachedZ = z;
        cached = page;
        return page;
    }

    Cell<D> get(CellKey<D> key) {
        var page = section(key, false);
        var entry = page == null ? null : page.slots[slot(key)];
        return entry == null ? null : entry.value;
    }

    boolean containsKey(CellKey<D> key) { return get(key) != null; }
    int size() { return size; }

    Cell<D> put(CellKey<D> key, Cell<D> value) {
        var page = section(key, true);
        int slot = slot(key);
        var entry = page.slots[slot];
        if (entry != null) {
            var previous = entry.value;
            entry.value = value;
            return previous;
        }
        entry = new Entry<>(value);
        page.slots[slot] = entry;
        page.count++;
        size++;
        // Preserve the public grid's insertion order across updates and chunk boundaries.
        entry.previous = last;
        if (last == null) first = entry;
        else last.next = entry;
        last = entry;
        return null;
    }

    Cell<D> remove(CellKey<D> key) {
        var page = section(key, false);
        if (page == null) return null;
        int slot = slot(key);
        var entry = page.slots[slot];
        if (entry == null) return null;
        page.slots[slot] = null;
        if (entry.previous == null) first = entry.next;
        else entry.previous.next = entry.next;
        if (entry.next == null) last = entry.previous;
        else entry.next.previous = entry.previous;
        size--;
        if (--page.count == 0) {
            var chunks = dimensions.get(key.dimension());
            long pos = chunkKey(cachedX, cachedZ);
            var chunk = chunks.get(pos);
            chunk.sections.remove(cachedY);
            if (chunk.sections.isEmpty()) chunks.remove(pos);
            if (chunks.isEmpty()) dimensions.remove(key.dimension());
            cached = null;
            cachedDimension = null;
        }
        return entry.value;
    }

    List<Cell<D>> values() {
        var result = new ArrayList<Cell<D>>(size);
        for (var entry = first; entry != null; entry = entry.next) result.add(entry.value);
        return result;
    }

    void clear() {
        dimensions.clear();
        cached = null;
        cachedDimension = null;
        first = last = null;
        size = 0;
    }
}
