package io.github.brooswitminecraft.dynamicatmosphere.client;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RayMarchAtlasRefreshTest {
    /** Image initialized with poison, so missing initial zero writes are detectable. */
    private static final class Image implements RayMarchGrid.PixelWriter {
        final int width;
        final int[] pixels;
        int writes, uploads;
        Image(RayMarchGrid grid) {
            width = grid.atlasWidth;
            pixels = new int[width * grid.atlasHeight];
            Arrays.fill(pixels, 0x12345678);
        }
        public void set(int x,int y,int rgba) {
            pixels[y * width + x] = rgba;
            writes++;
        }
        void upload(){uploads++;}
        int refresh(RayMarchGrid.AtlasState state,RayMarchGrid grid) {
            writes=0;
            int count=state.refresh(grid,this,this::upload);
            assertEquals(count,writes);
            return count;
        }
        void matches(RayMarchGrid fresh) {
            for(int z=0;z<fresh.n;z++)for(int y=0;y<fresh.n;y++)for(int x=0;x<fresh.n;x++) {
                int expected=fresh.pixel(x,y,z);
                int actual=pixels[fresh.atlasY(y,z)*width+fresh.atlasX(x,z)];
                if(expected!=actual)fail("atlas differs at "+x+","+y+","+z+
                        " expected="+Integer.toHexString(expected)+" actual="+Integer.toHexString(actual));
            }
        }
    }

    private static void cell(RayMarchGrid grid,int x,int y,int z,float amount,int rgb) {
        grid.add(grid.originX+x*grid.spacing,grid.originY+y*grid.spacing,grid.originZ+z*grid.spacing,
                grid.spacing,amount,1,4,rgb,1);
    }

    @Test void firstFillOldOnlyClearOverlapAndEmptyFramesAreExact() {
        var grid=new RayMarchGrid(32,60,0,0,0);
        var state=new RayMarchGrid.AtlasState();
        var image=new Image(grid);
        cell(grid,1,2,3,1000,0xFF0000);
        cell(grid,4,5,6,500,0x0000FF);
        assertEquals(32*32*32,image.refresh(state,grid));image.matches(grid);
        grid.clear();
        cell(grid,4,5,6,1000,0x00FF00);
        cell(grid,4,5,6,1000,0x0000FF);
        cell(grid,7,8,9,0.001f,0xFF00FF); // Encoded alpha can be zero while pigment is nonzero.
        var fresh=new RayMarchGrid(32,60,0,0,0);
        cell(fresh,4,5,6,1000,0x00FF00);
        cell(fresh,4,5,6,1000,0x0000FF);
        cell(fresh,7,8,9,0.001f,0xFF00FF);
        assertEquals(3,image.refresh(state,grid));image.matches(fresh);
        grid.clear();
        fresh=new RayMarchGrid(32,60,0,0,0);
        assertEquals(2,image.refresh(state,grid));image.matches(fresh);
        grid.clear();
        assertEquals(0,image.refresh(state,grid));image.matches(fresh);
        assertEquals(4,image.uploads); // GPU upload deliberately remains full, even for an empty CPU refresh.
    }

    @Test void resolutionAndTextureRecreationForceFullInitialization() {
        var grid=new RayMarchGrid(32,60,0,0,0);
        var state=new RayMarchGrid.AtlasState();
        var image=new Image(grid);
        cell(grid,1,1,1,1000,0x123456);
        image.refresh(state,grid);
        state.reset();image=new Image(grid);
        assertEquals(32*32*32,image.refresh(state,grid));image.matches(grid);
        var larger=new RayMarchGrid(64,120,0,0,0);
        var newImage=new Image(larger);
        cell(larger,63,63,63,500,0x654321);
        assertEquals(64*64*64,newImage.refresh(state,larger));newImage.matches(larger);
    }

    @Test void failedPixelWriteOrUploadForcesFullRetry() {
        var grid=new RayMarchGrid(32,60,0,0,0);
        var state=new RayMarchGrid.AtlasState();
        var image=new Image(grid);
        cell(grid,1,1,1,1000,0x123456);image.refresh(state,grid);
        grid.clear();cell(grid,2,2,2,500,0xABCDEF);
        assertThrows(IllegalStateException.class,()->state.refresh(grid,image,()->{throw new IllegalStateException("upload failed");}));
        assertEquals(32*32*32,image.refresh(state,grid));image.matches(grid);
        grid.clear();cell(grid,3,3,3,700,0xFFFFFF);
        assertThrows(IllegalStateException.class,()->state.refresh(grid,(x,y,rgba)->{
            image.set(x,y,rgba);throw new IllegalStateException("CPU write failed");
        },image::upload));
        assertEquals(32*32*32,image.refresh(state,grid));image.matches(grid);
    }

    @Test void deterministicOverlapsAndRepositionMatchFullFreshReference() {
        var grid=new RayMarchGrid(32,60,0,0,0);
        var state=new RayMarchGrid.AtlasState();
        var image=new Image(grid);
        var random=new Random(20261229L);
        for(int frame=0;frame<12;frame++) {
            double center=frame*9-40;
            double reach=60+frame*12;
            grid.reposition(reach,center,0,-center);
            grid.clear();
            var reference=new RayMarchGrid(32,reach,center,0,-center);
            for(int n=0;n<75;n++) {
                double x=grid.originX+random.nextDouble()*grid.n*grid.spacing-2;
                double y=grid.originY+random.nextDouble()*grid.n*grid.spacing-2;
                double z=grid.originZ+random.nextDouble()*grid.n*grid.spacing-2;
                double size=2+random.nextDouble()*14;
                float amount=random.nextFloat()*1000;
                int rgb=random.nextInt(0x1000000);
                grid.add(x,y,z,size,amount,1.25,4,rgb,.75f);
                reference.add(x,y,z,size,amount,1.25,4,rgb,.75f);
            }
            image.refresh(state,grid);image.matches(reference);
        }
    }

    @Test void denseFallbackAndSparseHighQualityWorkReduction() {
        var grid=new RayMarchGrid(32,60,0,0,0);
        var state=new RayMarchGrid.AtlasState();
        var image=new Image(grid);
        image.refresh(state,grid);
        grid.add(grid.originX,grid.originY,grid.originZ,grid.n*grid.spacing,1000,1,4,0xA0B0C0,1);
        assertEquals(32*32*32,image.refresh(state,grid));image.matches(grid);
        grid.clear();
        assertEquals(32*32*32,image.refresh(state,grid));image.matches(new RayMarchGrid(32,60,0,0,0));
        var high=new RayMarchGrid(96,128,0,0,0);
        var large=new Image(high);
        state.reset();
        for(int x=0;x<32;x++)cell(high,x,1,1,1000,0xFF0000);
        assertEquals(96*96*96,large.refresh(state,high));
        high.clear();
        for(int x=16;x<48;x++)cell(high,x,1,1,500,0x0000FF);
        assertEquals(48,large.refresh(state,high)); // 16 retired + 32 current, overlap not duplicated.
        var fresh=new RayMarchGrid(96,128,0,0,0);
        for(int x=16;x<48;x++)cell(fresh,x,1,1,500,0x0000FF);
        large.matches(fresh);
    }
}
