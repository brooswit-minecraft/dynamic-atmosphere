package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

/** Chunk-owned, exact water units still awaiting a lower vapor cell. */
record WaterRecycleDebt(List<Entry> entries) {
    static final WaterRecycleDebt EMPTY = new WaterRecycleDebt(List.of());
    record Entry(int x, int y, int z, long units) {
        Entry {
            if (units <= 0) throw new IllegalArgumentException("recycle debt must be positive");
        }
        static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("x").forGetter(Entry::x),
            Codec.INT.fieldOf("y").forGetter(Entry::y),
            Codec.INT.fieldOf("z").forGetter(Entry::z),
            Codec.LONG.fieldOf("units").forGetter(Entry::units)
        ).apply(i, Entry::new));
        boolean sameCell(int cx, int cy, int cz) { return x == cx && y == cy && z == cz; }
    }
    static final Codec<WaterRecycleDebt> CODEC = Entry.CODEC.listOf().xmap(WaterRecycleDebt::new, WaterRecycleDebt::entries);

    WaterRecycleDebt {
        entries = List.copyOf(entries);
    }

    WaterRecycleDebt add(int x, int y, int z, int units) {
        if (units <= 0) return this;
        var copy = new ArrayList<>(entries);
        for (int i = 0; i < copy.size(); i++) {
            Entry e = copy.get(i);
            if (e.sameCell(x,y,z)) {
                copy.set(i, new Entry(x,y,z,Math.addExact(e.units(),units)));
                return new WaterRecycleDebt(copy);
            }
        }
        copy.add(new Entry(x,y,z,units));
        return new WaterRecycleDebt(copy);
    }

    WaterRecycleDebt credited(int index) {
        var copy = new ArrayList<>(entries);
        Entry e = copy.get(index);
        if (e.units() == 1) copy.remove(index);
        else copy.set(index, new Entry(e.x(),e.y(),e.z(),e.units()-1));
        return new WaterRecycleDebt(copy);
    }

    /** Reservoir sampling gives each currently eligible lower cell equal odds. */
    static OptionalInt chooseY(int bottomY, int sourceY, IntPredicate eligible, IntUnaryOperator randomBelow) {
        int seen = 0, chosen = 0;
        for (int y = bottomY; y < sourceY; y++) {
            if (!eligible.test(y)) continue;
            if (randomBelow.applyAsInt(++seen) == 0) chosen = y;
        }
        return seen == 0 ? OptionalInt.empty() : OptionalInt.of(chosen);
    }
}
