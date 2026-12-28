package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid.CellKey;

class ThermalFieldTest {
    static final CellKey<String> A = new CellKey<>("test",0,0,0), B = new CellKey<>("test",1,0,0),
        C = new CellKey<>("test",2,0,0);
    static class World implements ThermalField.Environment<String> {
        final Map<CellKey<String>,Integer> volumes = new HashMap<>();
        final Map<CellKey<String>,ThermalField.Facts> facts = new HashMap<>();
        int changes, scans;
        long time=6000;
        double moon;
        public int volume(CellKey<String> k) { return volumes.getOrDefault(k,-1); }
        public ThermalField.Facts facts(CellKey<String> k,int v) { scans++; return facts.get(k); }
        public double outdoor(CellKey<String> k,double baseline) { return ThermalField.outdoorTarget(baseline,time,moon); }
        public void capacityChanged(CellKey<String> k) { changes++; }
        void put(CellKey<String> k,int volume,double temperature,double sky,int lava,int ice) {
            volumes.put(k,volume); facts.put(k,new ThermalField.Facts(temperature,sky,lava,ice));
        }
    }

    @Test void capacityCurveKeepsPhysicalUnitsAndStorageCeiling() {
        var curve=ThermalCapacity.DEFAULT;
        assertEquals(1024,curve.apply(512,-2));
        assertEquals(512,curve.apply(512,.5));
        assertEquals(8,curve.apply(512,4));
        assertEquals(512,curve.apply(512,.49));
        assertEquals(512,curve.apply(512,.51));
        assertEquals(-1,curve.apply(-1,2));
        assertEquals(0,curve.apply(0,Double.NaN));
        assertEquals(1,curve.apply(1,4));
        for(int base=1;base<=512;base++) {
            int last=base*2;
            for(int i=0;i<=600;i++) {
                int now=curve.apply(base,-2+i*.01);
                assertTrue(now>=1 && now<=last);
                last=now;
            }
        }
        assertEquals(512,AtmosphereGrid.MAX_AMOUNT);
        assertEquals(512000,AtmosphereGrid.MAX_STORED_AMOUNT);
        assertEquals(1024,new AtmosphereGridPayload.Cell(0,0,0,900,1024).capacity());
        assertEquals(1024,new SmokeGridPayload.Cell(0,0,0,900,1024).capacity());
        assertEquals(1024,new MaterialGridPayload.Cell(0,0,0,900,1024).capacity());
        assertEquals(1024,new AtmosphereMaterialState(900,1024).capacity());
        assertThrows(IllegalArgumentException.class,()->new AtmosphereGridPayload.Cell(0,0,0,1,1025));
    }

    @Test void wireRoundtripPreservesColdCapacityAndHotOverflow() {
        var buf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(),
            net.minecraft.core.RegistryAccess.EMPTY);
        try {
            var vapor = new AtmosphereGridPayload.Cell(-4,2,0,900,1024);
            var smoke = new SmokeGridPayload.Cell(4,2,0,512,8);
            var material = new MaterialGridPayload.Cell(0,-2,0,512000,1024);
            AtmosphereGridPayload.Cell.STREAM_CODEC.encode(buf,vapor);
            SmokeGridPayload.Cell.STREAM_CODEC.encode(buf,smoke);
            MaterialGridPayload.Cell.STREAM_CODEC.encode(buf,material);
            assertEquals(vapor,AtmosphereGridPayload.Cell.STREAM_CODEC.decode(buf));
            assertEquals(smoke,SmokeGridPayload.Cell.STREAM_CODEC.decode(buf));
            assertEquals(material,MaterialGridPayload.Cell.STREAM_CODEC.decode(buf));
            assertFalse(buf.isReadable());
        } finally { buf.release(); }
    }

    @Test void signedEnergyConservedAcrossOnePairAndFullSolidStopsTransfer() {
        var world=new World(); var field=new ThermalField<String>();
        world.put(A,64,4,0,0,0); world.put(B,16,-2,0,0,0); world.put(C,0,.5,0,0,0);
        assertEquals(4,field.temperature(A,64,0,world));
        assertEquals(-2,field.temperature(B,16,0,world));
        long total=field.totalEnergy();
        for (int t=1;t<=100;t++) { assertTrue(field.advance(t,2,world)<=2); assertEquals(total,field.totalEnergy()); }
        assertEquals(2,field.size()); assertTrue(field.temperature(A,64,101,world)<4);
        assertTrue(field.temperature(B,16,101,world)>-2);
        assertTrue(Double.isNaN(field.temperature(C,0,101,world)));
        world.volumes.put(B,0); field.advance(102,2,world);
        assertEquals(1,field.size());
        assertTrue(Double.isNaN(field.temperature(B,0,102,world)));
    }

    @Test void sourcesSkyAndCachedFactsAreIndependentOfGas() {
        var world=new World(); var field=new ThermalField<String>();
        world.put(A,64,.5,0,8,0); world.put(B,0,.5,0,0,0); world.put(C,64,.5,0,0,8);
        field.temperature(A,64,0,world); field.temperature(C,64,0,world);
        for(int t=1;t<=80;t++) field.advance(t,2,world);
        assertTrue(field.temperature(A,64,80,world)>3.5);
        assertTrue(field.temperature(C,64,80,world)<-1.8);
        assertEquals(2,world.scans);
        assertTrue(world.changes>0);
        field.removeChunk("test",0,0); assertEquals(0,field.size());
        assertTrue(ThermalField.outdoorTarget(.5,6000,1)>ThermalField.outdoorTarget(.5,0,1));
        assertTrue(ThermalField.outdoorTarget(.5,18000,1)<ThermalField.outdoorTarget(.5,18000,0));
        assertTrue(ThermalField.altitudeBaseline(.5,160)<ThermalField.altitudeBaseline(.5,80));
    }

    @Test void skyChangesOnlyExposedCellsAndUnknownDoesNotEnroll() {
        var world=new World(); var field=new ThermalField<String>();
        world.put(A,64,.5,1,0,0); world.put(B,0,.5,0,0,0); world.put(C,64,.5,0,0,0);
        field.temperature(A,64,0,world); field.temperature(C,64,0,world);
        assertTrue(Double.isNaN(field.temperature(new CellKey<>("test",3,0,0),-1,0,world)));
        for(int t=1;t<=100;t++) field.advance(t,2,world);
        assertTrue(field.temperature(A,64,100,world)>.9);
        assertEquals(.5,field.temperature(C,64,100,world));
        world.time=18000; world.moon=1;
        for(int t=101;t<=220;t++) field.advance(t,2,world);
        assertTrue(field.temperature(A,64,220,world)<0);
        assertEquals(.5,field.temperature(C,64,220,world));
    }

    @Test void reservoirsRemainResponsiveWithLargeFifoBacklog() {
        var world=new World(); var field=new ThermalField<String>();
        // Isolated neutral cells avoid artificial pair exchange; direct reservoirs come last.
        for(int i=0;i<2048;i++) {
            var k=new CellKey<>("test",20+i*3,0,0);
            world.put(k,64,.5,0,0,0);
            field.temperature(k,64,0,world);
        }
        world.put(A,64,.5,0,0,0); world.put(B,0,.5,0,0,0);
        world.put(C,64,.5,0,0,0);
        field.temperature(A,64,0,world); field.temperature(C,64,0,world);
        // A source edit with no volume change still gets priority and fresh terrain facts.
        world.put(A,64,.5,0,8,0); world.put(C,64,.5,0,0,8);
        field.invalidateSource(A); field.invalidateSource(C);
        for(int t=1;t<=20;t++) assertEquals(64,field.advance(t,64,world));
        assertTrue(field.temperature(A,64,20,world)>1.8);
        assertTrue(field.temperature(C,64,20,world)<-.5);
    }

    @Test void existingPressureRelievesThermalExpansionWithoutCreatingOrDestroyingGas() {
        var grid=new AtmosphereGrid<String>(tick->tick+20);
        assertTrue(grid.emit(A,900,0,1024));
        assertEquals(1024,grid.get(A).capacity());
        var cold=grid.redistributeOverflow(20,k->k.equals(A)?1024:0,List.of(A));
        assertTrue(cold.blockedCells().isEmpty());
        assertEquals(900,grid.get(A).amount());
        var hot=grid.redistributeOverflow(40,k->k.equals(A)?8:0,List.of(A));
        assertEquals(900,grid.get(A).amount());
        assertTrue(hot.blockedCells().stream().anyMatch(b->b.key().equals(A)&&b.amount()==892&&b.pressureEligible()));
        grid.redistributeOverflow(60,k->k.equals(A)?8:k.equals(B)?1024:0,List.of(A));
        assertEquals(8,grid.get(A).amount()); assertEquals(892,grid.get(B).amount());
    }
}
