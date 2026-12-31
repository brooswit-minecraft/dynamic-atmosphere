package io.github.brooswitminecraft.dynamicatmosphere.client;

import java.util.Arrays;
import java.util.BitSet;

/** Bounded, world-aligned density atlas. Each texel stores mixed pigment and extinction per world unit. */
final class RayMarchGrid {
    // 8-bit alpha stores sqrt(extinction / MAX_EXTINCTION), preserving low densities.
    static final float MAX_EXTINCTION = 8f;
    final int n;
    int spacing, originX, originY, originZ;
    final int atlasWidth, atlasHeight, tilesAcross;
    private final float[] weight, red, green, blue;
    // Exact cells that received a contribution this build, including ones whose encoded alpha rounds to zero.
    private final BitSet touched;
    RayMarchGrid(int resolution,double reach,double cx,double cy,double cz) {
        n=Math.clamp(resolution,32,96);
        reposition(reach,cx,cy,cz);
        tilesAcross=(int)Math.ceil(Math.sqrt(n));
        atlasWidth=n*tilesAcross; atlasHeight=n*((n+tilesAcross-1)/tilesAcross);
        int count=Math.multiplyExact(Math.multiplyExact(n,n),n);
        weight=new float[count];red=new float[count];green=new float[count];blue=new float[count];
        touched=new BitSet(count);
    }
    void reposition(double reach,double cx,double cy,double cz) {
        spacing=Math.max(4,4*(int)Math.ceil((2*Math.max(1,reach)/(n-2))/4.0));
        originX=aligned(cx);originY=aligned(cy);originZ=aligned(cz);
    }
    private int aligned(double location) {return (int)Math.floor(location/spacing)*spacing-(n/2)*spacing;}
    boolean samePlacement(int resolution,double reach,double cx,double cy,double cz) {
        int expectedSpacing=Math.max(4,4*(int)Math.ceil((2*Math.max(1,reach)/(n-2))/4.0));
        return n==Math.clamp(resolution,32,96)&&spacing==expectedSpacing&&originX==aligned(cx)&&originY==aligned(cy)&&originZ==aligned(cz);
    }
    void clear(){
        if(touched.cardinality()>weight.length/4){
            Arrays.fill(weight,0);Arrays.fill(red,0);Arrays.fill(green,0);Arrays.fill(blue,0);
        }else{
            for(int i=touched.nextSetBit(0);i>=0;i=touched.nextSetBit(i+1)){
                weight[i]=red[i]=green[i]=blue[i]=0;
            }
        }
        touched.clear();
    }
    /** Integrate volumetric overlap, not center-point snapping: coarse texels conserve averaged extinction. */
    void add(double x,double y,double z,double size,float amount,double opticalDensity,int baseCellSize,int rgb,float fade) {
        if(amount<=0||opticalDensity<=0||fade<=0)return;
        double density=.6*Math.clamp(amount,0,1000)/1000.0*opticalDensity/baseCellSize*fade;
        int x0=Math.max(0,(int)Math.floor((x-originX)/spacing)),y0=Math.max(0,(int)Math.floor((y-originY)/spacing)),z0=Math.max(0,(int)Math.floor((z-originZ)/spacing));
        int x1=Math.min(n,(int)Math.ceil((x+size-originX)/spacing)),y1=Math.min(n,(int)Math.ceil((y+size-originY)/spacing)),z1=Math.min(n,(int)Math.ceil((z+size-originZ)/spacing));
        for(int iz=z0;iz<z1;iz++)for(int iy=y0;iy<y1;iy++)for(int ix=x0;ix<x1;ix++){
            double coverage=overlap(x,size,originX+ix*spacing)*overlap(y,size,originY+iy*spacing)*overlap(z,size,originZ+iz*spacing);
            if(coverage<=0)continue;
            float v=(float)(density*coverage);int i=index(ix,iy,iz);touched.set(i);
            weight[i]+=v; red[i]+=v*((rgb>>16)&255); green[i]+=v*((rgb>>8)&255);blue[i]+=v*(rgb&255);
        }
    }
    private double overlap(double lower,double size,double start){return Math.max(0,Math.min(lower+size,start+spacing)-Math.max(lower,start))/spacing;}
    int index(int x,int y,int z){return (z*n+y)*n+x;}
    int atlasX(int x,int z){return (z%tilesAcross)*n+x;}
    int atlasY(int y,int z){return (z/tilesAcross)*n+y;}
    // NativeImage uses packed ABGR for GL_RGBA texture data.
    int pixel(int x,int y,int z){return pixel(index(x,y,z));}
    private int pixel(int i){float w=weight[i];if(w<=0)return 0;int a=Math.round(255f*(float)Math.sqrt(Math.clamp(w/MAX_EXTINCTION,0,1)));return a<<24|Math.clamp(Math.round(blue[i]/w),0,255)<<16|Math.clamp(Math.round(green[i]/w),0,255)<<8|Math.clamp(Math.round(red[i]/w),0,255);}
    @FunctionalInterface interface PixelWriter {void set(int x,int y,int rgba);}
    /** CPU image state of the last written/uploaded atlas. Reset on new texture or uncertain upload. */
    static final class AtlasState {
        private final BitSet previous=new BitSet();
        private int resolution;
        void reset(){resolution=0;previous.clear();}
        int refresh(RayMarchGrid grid,PixelWriter pixels,Runnable upload) {
            // Dense grids use the existing contiguous traversal, avoiding two sparse scans and index divisions.
            boolean full=resolution!=grid.n||previous.cardinality()+grid.touched.cardinality()>grid.weight.length/2;
            int writes=0;
            try {
                if(full){
                    for(int z=0;z<grid.n;z++)for(int y=0;y<grid.n;y++)for(int x=0;x<grid.n;x++){
                        pixels.set(grid.atlasX(x,z),grid.atlasY(y,z),grid.pixel(x,y,z));writes++;
                    }
                }else{
                    for(int i=previous.nextSetBit(0);i>=0;i=previous.nextSetBit(i+1)){
                        if(!grid.touched.get(i)){writeIndex(grid,pixels,i,0);writes++;}
                    }
                    for(int i=grid.touched.nextSetBit(0);i>=0;i=grid.touched.nextSetBit(i+1)){
                        writeIndex(grid,pixels,i,grid.pixel(i));writes++;
                    }
                }
                // Remember only the field actually uploaded; a partial CPU write or failed upload forces a full retry.
                upload.run();
            }catch(RuntimeException|Error failure){reset();throw failure;}
            previous.clear();previous.or(grid.touched);resolution=grid.n;
            return writes;
        }
        private static void writeIndex(RayMarchGrid grid,PixelWriter pixels,int i,int rgba) {
            int x=i%grid.n,q=i/grid.n,y=q%grid.n,z=q/grid.n;
            pixels.set(grid.atlasX(x,z),grid.atlasY(y,z),rgba);
        }
    }
    float extinction(int x,int y,int z){return weight[index(x,y,z)];}
}
