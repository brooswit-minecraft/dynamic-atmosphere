package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;

/** Versioned, bounded signed-energy data, independent of transient terrain facts and scheduling. */
final class ThermalChunkData {
    static final int VERSION=1, VALUES_PER_CELL=5;
    // Far outside physical game temperatures, but leaves ample headroom for ledger arithmetic.
    static final long ENERGY_LIMIT=1L<<40;
    record Cell(int x,int y,int z,int volume,long energy) {}
    private record Position(int x,int y,int z) {}
    static List<Cell> validate(int cx,int cz,int minY,int maxY,List<Cell> cells) {
        int low=AtmosphereGridLayout.cellCoordinate(minY), high=AtmosphereGridLayout.cellCoordinate(maxY-1);
        long maxCells=((long)high-low+1)*16;
        if(maxY<=minY||cells.size()>maxCells)throw new IllegalArgumentException("invalid thermal chunk size");
        var seen=new HashSet<Position>();var result=new ArrayList<Cell>(cells.size());
        for(var c:cells){
            if(AtmosphereGridLayout.chunkCoordinate(c.x())!=cx||AtmosphereGridLayout.chunkCoordinate(c.z())!=cz
                ||c.y()<low||c.y()>high||c.volume()<1||c.volume()>64
                ||c.energy() < -ENERGY_LIMIT||c.energy()>ENERGY_LIMIT||!seen.add(new Position(c.x(),c.y(),c.z())))
                throw new IllegalArgumentException("invalid or duplicate thermal cell");
            result.add(c);
        }
        result.sort(Comparator.comparingInt(Cell::x).thenComparingInt(Cell::y).thenComparingInt(Cell::z));
        return List.copyOf(result);
    }
    static long[] encode(List<Cell> cells){
        long[] out=new long[Math.multiplyExact(cells.size(),VALUES_PER_CELL)];int i=0;
        for(var c:cells){out[i++]=c.x();out[i++]=c.y();out[i++]=c.z();out[i++]=c.volume();out[i++]=c.energy();}
        return out;
    }
    static List<Cell> decode(int cx,int cz,int minY,int maxY,long[] values){
        long maxCells=((long)AtmosphereGridLayout.cellCoordinate(maxY-1)-AtmosphereGridLayout.cellCoordinate(minY)+1)*16;
        if(maxY<=minY||values.length%VALUES_PER_CELL!=0||values.length/VALUES_PER_CELL>maxCells)
            throw new IllegalArgumentException("invalid thermal chunk encoding");
        var cells=new ArrayList<Cell>(values.length/VALUES_PER_CELL);
        for(int i=0;i<values.length;i+=VALUES_PER_CELL){
            for(int j=0;j<4;j++)if(values[i+j]<Integer.MIN_VALUE||values[i+j]>Integer.MAX_VALUE)
                throw new IllegalArgumentException("invalid thermal integer coordinate or volume");
            cells.add(new Cell((int)values[i],(int)values[i+1],(int)values[i+2],(int)values[i+3],values[i+4]));
        }
        return validate(cx,cz,minY,maxY,cells);
    }
}
