package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;

/**
 * Column heights the current skylight sections were built from. A block change reports only the
 * new height of its column; the remembered one tells which blocks gained or lost direct sky.
 */
final class SkylightColumns {
    /** The lowest direct-sky block of a column moved between these two heights. */
    record Moved(int x,int z,int from,int to) {}
    private static final class Heights { final int[] y=new int[256]; final BitSet known=new BitSet(256); }
    private final Long2ObjectOpenHashMap<Heights> chunks=new Long2ObjectOpenHashMap<>();
    private final List<Moved> moved=new ArrayList<>();
    private long lastKey; private Heights last;

    private static long key(int chunkX,int chunkZ) { return (chunkX&0xFFFFFFFFL)|((long)chunkZ<<32); }

    /** Records a height a section is being built from. One that moved without a block event is kept for {@link #drainMoved}. */
    int use(int x,int z,int height) {
        long key=key(x>>4,z>>4);
        if(last==null||lastKey!=key) { last=chunks.computeIfAbsent(key,ignored->new Heights());lastKey=key; }
        int i=(z&15)<<4|(x&15);
        if(!last.known.get(i)) last.known.set(i);
        else if(last.y[i]!=height) moved.add(new Moved(x,z,last.y[i],height));
        last.y[i]=height;
        return height;
    }
    /** Replaces the remembered height and returns it, or the new one if no section ever used the column. */
    int replace(int x,int z,int height) {
        Heights heights=chunks.get(key(x>>4,z>>4)); int i=(z&15)<<4|(x&15);
        if(heights==null||!heights.known.get(i)) return height;
        int previous=heights.y[i]; heights.y[i]=height;
        return previous;
    }
    /**
     * Visits the sections a light change at p can make stale. The column's actual height is compared
     * every time: a change in emission alone can still move it, through a neighbour whose own
     * occlusion depends on the block at p. Where such a neighbour is near, any change counts.
     */
    void changed(BlockPos p,int height,boolean occlusionChanged,boolean contextNear,int bottom,int top,Consumer<WorldLightField.Section> sink) {
        int previous=replace(p.getX(),p.getZ(),height);
        if(occlusionChanged||contextNear||previous!=height)
            WorldLightField.skyDependents(p,previous,height,contextNear?WorldLightField.CONTEXT_REACH:WorldLightField.SKY_REACH,bottom,top,sink);
    }
    List<Moved> drainMoved() {
        if(moved.isEmpty()) return List.of();
        List<Moved> result=List.copyOf(moved); moved.clear();
        return result;
    }
    void forget(int chunkX,int chunkZ) { chunks.remove(key(chunkX,chunkZ));last=null; }
    /** Sections read the chunks next to them, so callers keep one chunk beyond their own radius. */
    void retain(int centerX,int centerZ,int radius) {
        chunks.keySet().removeIf((long key)->Math.abs((int)key-centerX)>radius||Math.abs((int)(key>>32)-centerZ)>radius);
        last=null;
    }
    void clear() { chunks.clear();moved.clear();last=null; }
}
