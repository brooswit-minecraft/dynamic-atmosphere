package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Chunk-owned, exact water units still awaiting a lower vapor cell. */
record WaterRecycleDebt(List<Entry> entries) {
    static final WaterRecycleDebt EMPTY = new WaterRecycleDebt(List.of());
    private static final int VERSION=1;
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
    private record Source(int x,int y,int z) {}
    static final Codec<WaterRecycleDebt> CODEC = Entry.CODEC.listOf().xmap(WaterRecycleDebt::new, WaterRecycleDebt::entries);

    /** Null debt is unreadable and quarantined; the original tag survives save/reload verbatim. */
    record Stored(WaterRecycleDebt debt, Tag unreadable) {
        static Stored readable(WaterRecycleDebt debt) { return new Stored(debt,null); }
        static Stored quarantine(Tag tag) { return new Stored(null,tag.copy()); }
    }

    WaterRecycleDebt { entries=List.copyOf(entries); }

    WaterRecycleDebt validate(int chunkX,int chunkZ,int minBlockY,int maxBlockY) {
        int bottom=AtmosphereGridLayout.cellCoordinate(minBlockY);
        int top=AtmosphereGridLayout.cellCoordinate(maxBlockY-1);
        Set<Source> unique=new HashSet<>();
        for (Entry e:entries) {
            if (AtmosphereGridLayout.chunkCoordinate(e.x()) != chunkX
                || AtmosphereGridLayout.chunkCoordinate(e.z()) != chunkZ
                || e.y() < bottom || e.y() > top || !unique.add(new Source(e.x(),e.y(),e.z()))) {
                throw new IllegalArgumentException("invalid or duplicate recycled water source");
            }
        }
        return this;
    }

    static Stored decode(Tag raw,int chunkX,int chunkZ,int minBlockY,int maxBlockY) {
        try {
            if (!(raw instanceof CompoundTag tag) || !tag.contains("version",Tag.TAG_INT) || tag.getInt("version")!=VERSION
                || !tag.contains("entries",Tag.TAG_LIST)
                || !tag.getAllKeys().equals(Set.of("version","entries"))) throw new IllegalArgumentException("invalid debt format");
            int bottom=AtmosphereGridLayout.cellCoordinate(minBlockY), top=AtmosphereGridLayout.cellCoordinate(maxBlockY-1);
            ListTag entries=(ListTag)tag.get("entries");
            if (entries.size()>16L*(top-bottom+1L)) throw new IllegalArgumentException("too many recycle source cells");
            // NbtOps numeric codecs coerce other numeric tag kinds, potentially narrowing corrupt
            // long coordinates or fractional units. Require our exact persisted representation.
            for (Tag rawEntry:entries) {
                if (!(rawEntry instanceof CompoundTag e) || !e.getAllKeys().equals(Set.of("x","y","z","units"))
                    || !e.contains("x",Tag.TAG_INT) || !e.contains("y",Tag.TAG_INT)
                    || !e.contains("z",Tag.TAG_INT) || !e.contains("units",Tag.TAG_LONG)) {
                    throw new IllegalArgumentException("invalid recycle source fields");
                }
            }
            var debt=CODEC.parse(NbtOps.INSTANCE,tag.get("entries")).getOrThrow();
            return Stored.readable(debt.validate(chunkX,chunkZ,minBlockY,maxBlockY));
        } catch (RuntimeException malformed) {
            return Stored.quarantine(raw);
        }
    }

    static Tag encode(Stored stored) {
        if (stored.unreadable()!=null) return stored.unreadable().copy();
        CompoundTag tag=new CompoundTag();
        tag.putInt("version",VERSION);
        tag.put("entries",CODEC.encodeStart(NbtOps.INSTANCE,stored.debt()).getOrThrow());
        return tag;
    }

    boolean canAdd(int x,int y,int z,long units) {
        if (units<0) return false;
        for (Entry e:entries) if (e.sameCell(x,y,z)) return e.units()<=Long.MAX_VALUE-units;
        return true;
    }

    WaterRecycleDebt add(int x, int y, int z, int units) {
        if (units <= 0) return this;
        var copy=new ArrayList<>(entries);
        for (int i=0;i<copy.size();i++) {
            Entry e=copy.get(i);
            if (e.sameCell(x,y,z)) {
                copy.set(i,new Entry(x,y,z,Math.addExact(e.units(),units)));
                return new WaterRecycleDebt(copy);
            }
        }
        copy.add(new Entry(x,y,z,units));
        return new WaterRecycleDebt(copy);
    }

    WaterRecycleDebt credited(int index) {
        var copy=new ArrayList<>(entries);
        Entry e=copy.get(index);
        if (e.units()==1) copy.remove(index);
        else copy.set(index,new Entry(e.x(),e.y(),e.z(),e.units()-1));
        return new WaterRecycleDebt(copy);
    }

    enum Probe { ELIGIBLE, INELIGIBLE, DEFER }
    record Selection(boolean complete, OptionalInt chosen) {}

    /** One global per-tick work budget. Cold facts may require all 4³ real block reads. */
    static final class ProbeBudget {
        private static final int COLD_COST=1+AtmosphereGridLayout.CELL_SIZE*AtmosphereGridLayout.CELL_SIZE*AtmosphereGridLayout.CELL_SIZE;
        private int remaining;
        ProbeBudget(int limit) { remaining=limit; }
        int remaining() { return remaining; }
        boolean charge(boolean cold) {
            int cost=cold?COLD_COST:1;
            if (remaining<cost) return false;
            remaining-=cost; return true;
        }
    }

    /**
     * A complete same-tick reservoir sample gives each currently eligible cell equal odds.
     * A partial column is never used: its warmed terrain facts remain cached, then the next
     * visit samples again from the bottom against that tick's current capacities and amounts.
     */
    static Selection sampleY(int bottomY,int sourceY,IntFunction<Probe> probe,IntUnaryOperator randomBelow) {
        int seen=0,chosen=0;
        for (int y=bottomY;y<sourceY;y++) {
            Probe result=probe.apply(y);
            if (result==Probe.DEFER) return new Selection(false,OptionalInt.empty());
            if (result==Probe.ELIGIBLE && randomBelow.applyAsInt(++seen)==0) chosen=y;
        }
        return new Selection(true,seen==0?OptionalInt.empty():OptionalInt.of(chosen));
    }
}
