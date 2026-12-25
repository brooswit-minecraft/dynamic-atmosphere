package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import java.util.function.IntBinaryOperator;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Client-only static RGB field. A source contributes light to connected transparent voxels. */
public final class WorldLightField {
    private WorldLightField() {}
    public record Section(int x, int y, int z) {
        public static Section at(BlockPos p) { return new Section(p.getX() >> 4, p.getY() >> 4, p.getZ() >> 4); }
        public Section offset(int dx, int dy, int dz) { return new Section(x+dx,y+dy,z+dz); }
        public long distance(Section other) {
            long dx=x-other.x,dy=y-other.y,dz=z-other.z; return dx*dx+dy*dy+dz*dz;
        }
    }
    public record Source(BlockPos pos, int light, int rgb,boolean flame) {
        public Source(BlockPos pos,int light,int rgb) {this(pos,light,rgb,false);}
        public Source { pos=pos.immutable(); if(light<1 || light>15) throw new IllegalArgumentException("light"); }
    }
    public static int index(int x,int y,int z) { return ((y & 15)<<8)|((z & 15)<<4)|(x & 15); }
    public static int index(BlockPos p) { return index(p.getX(),p.getY(),p.getZ()); }
    public static List<Section> nearest(Section center,int radius,int bottom,int top) {
        ArrayList<Section> result=new ArrayList<>();
        for(int dx=-radius;dx<=radius;dx++) for(int dz=-radius;dz<=radius;dz++)
            for(int y=Math.max(bottom,center.y-radius);y<=Math.min(top,center.y+radius);y++) {
                Section s=new Section(center.x+dx,y,center.z+dz);
                if(s.distance(center)<=radius*radius) result.add(s);
            }
        result.sort(Comparator.comparingLong((Section s)->s.distance(center)).thenComparingInt(Section::y).thenComparingInt(Section::x).thenComparingInt(Section::z));
        return result;
    }
    private static final Direction[] DIRECTIONS=Direction.values();
    @FunctionalInterface public interface EdgeOpacity { int cost(BlockPos from, BlockPos to, Direction direction); }
    /** 15=opaque/unloaded; translucent blocks attenuate by at least one light unit. */
    public static Map<Section,byte[]> propagate(Source source,ToIntFunction<BlockPos> opacity) {
        return propagate(source,(from,to,dir)->opacity.applyAsInt(to));
    }
    public static Map<Section,byte[]> propagate(Source source,EdgeOpacity opacity) {
        Long2ByteOpenHashMap levels=new Long2ByteOpenHashMap(4096);
        LongArrayFIFOQueue queue=new LongArrayFIFOQueue();
        long start=source.pos.asLong(); levels.put(start,(byte)source.light); queue.enqueue(start);
        while(!queue.isEmpty()) {
            long key=queue.dequeueLong(); int level=levels.get(key); if(level<=1) continue;
            BlockPos p=BlockPos.of(key);
            for(Direction dir:DIRECTIONS) {
                BlockPos q=p.relative(dir); long qk=q.asLong(); if(levels.get(qk)>=level-1)continue;
                int next=level-Math.max(1,opacity.cost(p,q,dir));
                if(next<=levels.get(qk)) continue;
                levels.put(qk,(byte)next); queue.enqueue(qk);
            }
        }
        Map<Section,byte[]> result=new HashMap<>();
        for(var entry:levels.long2ByteEntrySet()) {
            BlockPos p=BlockPos.of(entry.getLongKey());
            result.computeIfAbsent(Section.at(p),ignored->new byte[4096])[index(p)]=entry.getByteValue();
        }
        return result;
    }
    /**
     * Independent skylight from actual unobstructed column heights, not the propagated vanilla
     * lightmap. The 16-block halo bounds all attenuating paths that could reach the target section.
     * Direct sky is level 15; an indirect step costs >=1 and respects block/face occlusion.
     */
    public static byte[] sky(Section section,IntBinaryOperator lowestDirectY,EdgeOpacity opacity) {
        final int side=48, plane=side*side, volume=plane*side;
        int bx=section.x*16-16, by=section.y*16-16, bz=section.z*16-16;
        int[] heights=new int[plane]; boolean targetDirect=true, anyDirect=false;
        for(int z=0;z<side;z++) for(int x=0;x<side;x++) {
            int h=lowestDirectY.applyAsInt(bx+x,bz+z); heights[z*side+x]=h;
            if(h<=by+side-1) anyDirect=true;
            if(x>=16&&x<32&&z>=16&&z<32&&h>by+16) targetDirect=false;
        }
        byte[] result=new byte[4096];
        if(!anyDirect) return result;
        if(targetDirect) { Arrays.fill(result,(byte)15); return result; }
        byte[] values=new byte[volume]; IntArrayFIFOQueue queue=new IntArrayFIFOQueue();
        for(int z=0;z<side;z++) for(int x=0;x<side;x++) {
            int h=heights[z*side+x]; int y0=h<=by?0:h>=by+side?side:h-by;
            for(int y=y0;y<side;y++) {
                int i=y*plane+z*side+x; values[i]=15;
                int wy=by+y;
                // Seed only the direct-to-indirect boundary, rather than queueing all open sky.
                if((y>0 && y==y0) || (x>0&&heights[z*side+x-1]>wy) ||
                   (x<side-1&&heights[z*side+x+1]>wy) || (z>0&&heights[(z-1)*side+x]>wy) ||
                   (z<side-1&&heights[(z+1)*side+x]>wy)) queue.enqueue(i);
            }
        }
        while(!queue.isEmpty()) {
            int i=queue.dequeueInt(), strength=values[i]; if(strength<=1) continue;
            int y=i/plane,z=i%plane/side,x=i%side;
            BlockPos from=new BlockPos(bx+x,by+y,bz+z);
            for(Direction dir:DIRECTIONS) {
                int nx=x+dir.getStepX(),ny=y+dir.getStepY(),nz=z+dir.getStepZ();
                if(nx<0||nx>=side||ny<0||ny>=side||nz<0||nz>=side) continue;
                int j=ny*plane+nz*side+nx;
                if(values[j]>=strength-1) continue;
                int next=strength-Math.max(1,opacity.cost(from,from.relative(dir),dir));
                if(next<=values[j]) continue;
                values[j]=(byte)next;queue.enqueue(j);
            }
        }
        for(int y=0;y<16;y++) for(int z=0;z<16;z++)
            System.arraycopy(values,(y+16)*plane+(z+16)*side+16,result,index(0,y,z),16);
        return result;
    }
    /** Skylight steps cost >=1 from 15, so 14 blocks bound every path. */
    static final int SKY_REACH=14;
    /** The same from an occluder whose shape reads any block touching it: up to one step along each axis. */
    static final int CONTEXT_REACH=SKY_REACH+3;
    /** Whether any of the 26 blocks touching p, corners included, evaluates its occlusion in place and so may read p. */
    static boolean contextNear(BlockPos p,Predicate<BlockPos> evaluatedInPlace) {
        for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++)
            if((dx|dy|dz)!=0&&evaluatedInPlace.test(p.offset(dx,dy,dz)))return true;
        return false;
    }
    /**
     * Sections whose {@link #sky} result can depend on the block at p, or on its column's lowest
     * direct-sky block having moved between the two heights, within the given reach. Everything
     * else would recompute to exactly the bytes it already has.
     */
    static void skyDependents(BlockPos p,int previousDirectY,int directY,int reach,int bottom,int top,Consumer<Section> sink) {
        int floor=bottom*16,ceiling=top*16-1;
        // Blocks in [low,high] switched between direct and indirect sky. Heights can be the int extremes.
        boolean moved=previousDirectY!=directY;
        int low=Math.max(Math.min(previousDirectY,directY),floor-reach);
        int high=moved?Math.min(Math.max(previousDirectY,directY)-1,ceiling+reach):Integer.MIN_VALUE;
        if(low>high) moved=false;
        int first=moved?Math.min(p.getY(),low):p.getY(),last=moved?Math.max(p.getY(),high):p.getY();
        for(int sx=(p.getX()-reach)>>4;sx<=(p.getX()+reach)>>4;sx++) for(int sz=(p.getZ()-reach)>>4;sz<=(p.getZ()+reach)>>4;sz++) {
            int left=reach-gap(p.getX(),p.getX(),sx)-gap(p.getZ(),p.getZ(),sz);
            if(left<0) continue;
            for(int sy=Math.max(bottom,(first-left)>>4);sy<=Math.min(top-1,(last+left)>>4);sy++)
                if(gap(p.getY(),p.getY(),sy)<=left||(moved&&gap(low,high,sy)<=left)) sink.accept(new Section(sx,sy,sz));
        }
    }
    /** Blocks between the range [low,high] and the section's 16 blocks along one axis. */
    private static int gap(int low,int high,int section) { return Math.max(0,Math.max(section*16-high,low-(section*16+15))); }
    public static int scale(int rgb,int light) {
        return (((rgb>>16&255)*light/15)<<16)|(((rgb>>8&255)*light/15)<<8)|((rgb&255)*light/15);
    }
    public static int max(int a,int b) {
        return (Math.max(a>>16&255,b>>16&255)<<16)|(Math.max(a>>8&255,b>>8&255)<<8)|Math.max(a&255,b&255);
    }
    /** Nonzero source channels at their attenuated strength; independent of vanilla block light. */
    public static void add(int[] target,byte[] contribution,int sourceColor) {
        for(int i=0;i<4096;i++) if(contribution[i]>0) target[i]=max(target[i],scale(sourceColor,contribution[i]));
    }
    public static void add(int[] target,byte[] contribution,int sourceColor,double factor) {
        if(factor>=1){add(target,contribution,sourceColor);return;}
        for(int i=0;i<4096;i++)if(contribution[i]>0)target[i]=max(target[i],io.github.brooswitminecraft.dynamicatmosphere.illumination.VisualLightMath.scale(scale(sourceColor,contribution[i]),factor));
    }
    public static int neutral(int rgb) { return intensity(rgb)*0x010101; }
    public static int intensity(int rgb) { return Math.max(rgb>>16&255,Math.max(rgb>>8&255,rgb&255)); }
    public static int skyColor(int sky,int dayStrength,int sun,int moon) {
        float day=dayStrength/15f;
        int r=Math.round((moon>>16&255)*(1-day)+(sun>>16&255)*day);
        int g=Math.round((moon>>8&255)*(1-day)+(sun>>8&255)*day);
        int b=Math.round((moon&255)*(1-day)+(sun&255)*day);
        return scale(r<<16|g<<8|b,Math.round(sky*(.18f+.82f*day)));
    }
    /** Enhanced mode keeps the packed vanilla lightmap; tint only, bounded to preserve readability. */
    public static float hue(int rgb,int shift) {
        int brightest=intensity(rgb); if(brightest==0) return 1;
        return .4f+.6f*((rgb>>shift&255)/(float)brightest);
    }
}
