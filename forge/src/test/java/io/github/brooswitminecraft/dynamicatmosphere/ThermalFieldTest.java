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
        int changes, scans, probes, materialChecks;
        final Map<CellKey<String>,Integer> perKeyProbes=new HashMap<>();
        long time=6000;
        double moon;
        public int volume(CellKey<String> k) { probes++;perKeyProbes.merge(k,1,Integer::sum);return volumes.getOrDefault(k,-1); }
        public ThermalField.Facts facts(CellKey<String> k,int v) { scans++; return facts.get(k); }
        public double outdoor(CellKey<String> k,double baseline) { return ThermalField.outdoorTarget(baseline,time,moon); }
        public void capacityChanged(CellKey<String> k) { changes++; }
        public boolean materialPresent(CellKey<String> k) { materialChecks++; return false; }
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
        assertEquals(.5,field.temperature(A,64,0,world));
        assertEquals(.5,field.temperature(B,16,0,world));
        assertEquals(0,world.scans);
        field.advance(0,0,world);
        assertEquals(4,field.actualTemperature(A,64,0,world));
        assertEquals(-2,field.actualTemperature(B,16,0,world));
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
        field.advance(0,0,world);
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
        field.advance(0,0,world);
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
        assertEquals(0,world.scans);
        for(int t=1;t<=20;t++) {
            assertTrue(field.advance(t,64,world)<=64);
            assertTrue(field.factScans()<=ThermalField.MAX_FACT_SCANS);
            assertTrue(field.volumeProbes()<=ThermalField.MAX_VOLUME_PROBES);
        }
        assertTrue(field.temperature(A,64,20,world)>1.8);
        assertTrue(field.temperature(C,64,20,world)<-.5);
    }

    @Test void geometryExchangeIsExplicitAndUnknownRetainsSignedEnergy() {
        var world=new World();var field=new ThermalField<String>();
        world.put(A,64,4,0,0,0);field.temperature(A,64,0,world);field.advance(0,0,world);
        long initial=field.totalEnergy();
        assertEquals(4,field.actualTemperature(A,64,0,world));
        world.volumes.put(A,1);
        assertEquals(4,field.actualTemperature(A,1,1,world));
        long small=field.totalEnergy();
        assertEquals(small-initial,field.structuralExchange());
        assertTrue(small>0&&small<initial);
        // This includes the same-volume temporarily unknown structural cache case.
        int beforeProbes=world.probes;
        world.volumes.put(A,-1);for(int i=0;i<100;i++)field.deferProbe(A,true);
        assertEquals(1,field.pendingSize(),"repeated consumer requests deduplicate");
        assertEquals(beforeProbes,world.probes,"caller only queues a cold structural fact");
        assertFalse(field.verified(A));assertEquals(small,field.totalEnergy());
        field.advance(2,64,world);
        assertEquals(1,field.size());assertEquals(0,field.activeSize());
        assertEquals(small,field.totalEnergy());assertFalse(field.verified(A));
        assertEquals(small-initial,field.structuralExchange());
        world.volumes.put(A,1);
        assertTrue(Double.isNaN(field.actualTemperature(A,1,3,world)),"known volume alone cannot restore thermal authority");
        assertEquals(8,field.capacity(A,8,3,world));
        field.advance(3,0,world);
        assertEquals(4,field.actualTemperature(A,1,3,world));
        assertTrue(field.verified(A));assertEquals(small,field.totalEnergy());
        world.volumes.put(A,0);
        assertTrue(Double.isNaN(field.temperature(A,0,4,world)));
        assertEquals(0,field.size());assertEquals(0,field.totalEnergy());
        assertEquals(-initial,field.structuralExchange(),"proven solid transfers remaining energy to structure");
    }

    @Test void provisionalCapacityPreservesEmissionButCannotAuthorizeDestructivePressure() {
        var world=new World(); var field=new ThermalField<String>();
        world.put(A,64,4,0,8,0);
        int provisional=ThermalCapacity.DEFAULT.apply(512,field.temperature(A,64,0,world));
        assertEquals(512,provisional); assertFalse(field.verified(A));
        assertTrue(Double.isNaN(field.actualTemperature(A,64,0,world)));
        var grid=new AtmosphereGrid<String>(tick->tick+20);
        assertTrue(grid.emit(A,900,0,provisional));
        var pressure=grid.redistributeOverflow(20,k->k.equals(A)?ThermalField.pressureCapacity(provisional,field.verified(A)):0,List.of(A));
        assertTrue(pressure.blockedCells().stream().noneMatch(x->x.pressureEligible()));
        assertEquals(900,grid.get(A).amount());
        field.advance(1,0,world);
        assertTrue(field.verified(A));
        int hot=ThermalCapacity.DEFAULT.apply(512,field.actualTemperature(A,64,1,world));
        assertEquals(8,hot);
        pressure=grid.redistributeOverflow(40,k->k.equals(A)?ThermalField.pressureCapacity(hot,field.verified(A)):0,List.of(A));
        assertTrue(pressure.blockedCells().stream().anyMatch(x->x.pressureEligible()));
        assertEquals(900,grid.get(A).amount());
    }

    @Test void pendingAndAmbientRetentionAreBoundedAndQueriesNeverScan() {
        var world=new World(); var field=new ThermalField<String>();
        for(int i=0;i<10000;i++){
            var k=new CellKey<>("test",i*3,0,0);world.put(k,64,.5,0,0,0);
            assertEquals(.5,field.temperature(k,64,0,world));
        }
        assertEquals(0,world.scans); assertEquals(ThermalField.MAX_ORDINARY_PENDING,field.pendingSize());
        for(int t=1;t<=500;t++){
            field.advance(t,64,world);
            assertTrue(field.factScans()<=ThermalField.MAX_FACT_SCANS);
            assertTrue(field.volumeProbes()<=ThermalField.MAX_VOLUME_PROBES);
            assertTrue(field.activeSize()<=ThermalField.MAX_ACTIVE);
            assertTrue(field.pendingSize()<=ThermalField.MAX_PENDING);
            assertTrue(field.size()<=ThermalField.MAX_AMBIENT);
        }
        assertTrue(field.size()<ThermalField.MAX_AMBIENT);
        assertEquals(0,world.changes,"unchanged provisional/ambient capacity did not invalidate snapshots");
    }

    @Test void directConsumersAndSourcesHaveReservedAcquisitionDespiteSaturatedMaterialQueue() {
        var world=new World(); var field=new ThermalField<String>();
        // Material membership replay and ordinary capacity probes cannot fill explicit-consumer/source partitions.
        for(int i=0;i<10000;i++){
            var k=new CellKey<>("test",20+i*3,0,0);world.put(k,64,.5,0,0,0);
            field.temperature(k,64,0,world);field.materialChanged(k,true,0);
        }
        assertEquals(ThermalField.MAX_ORDINARY_PENDING,field.pendingSize());
        world.put(A,64,.5,0,8,0);world.put(C,64,.7,0,0,0);
        field.invalidateSource(A);field.deferProbe(C,true);
        assertEquals(0,world.scans);assertEquals(0,world.probes);
        field.advance(1,0,world);
        assertTrue(field.verified(A),"direct reservoir source priority");
        assertTrue(field.verified(C),"explicit local query reserved acquisition");
        assertEquals(.7,field.actualTemperature(C,64,1,world),.00001);
        assertTrue(field.factScans()<=ThermalField.MAX_FACT_SCANS);
        assertTrue(field.pendingSize()<=ThermalField.MAX_PENDING);
    }

    @Test void idleNonbaselineEnergyIsParkedNotDiscarded() {
        var world=new World();var field=new ThermalField<String>();
        world.put(A,64,.5,.01,0,0);
        field.temperature(A,64,0,world);field.advance(0,0,world);field.advance(1,1,world);
        long energy=field.totalEnergy();assertTrue(energy>0);
        world.put(A,64,.5,0,0,0);field.invalidateSource(A);
        for(int t=2;t<=250;t++)field.advance(t,1,world);
        assertEquals(0,field.activeSize());assertEquals(1,field.size());assertEquals(energy,field.totalEnergy());
        assertTrue(field.actualTemperature(A,64,251,world)>.5);
        assertEquals(1,field.activeSize());
    }

    @Test void laggedReservoirAndSixHotFacesCannotOvershootExtreme() {
        var world=new World();var field=new ThermalField<String>();
        world.put(A,1,-2,0,8,0);field.temperature(A,1,0,world);
        for(int[] d:ThermalField.FACES){
            var k=new CellKey<>("test",d[0],d[1],d[2]);world.put(k,64,4,0,0,0);
            field.temperature(k,64,0,world);
        }
        field.advance(0,0,world);
        long initial=field.totalEnergy();
        // Reservoir phase changes total energy; pair phase transfers conservatively with post-reservoir temperatures.
        field.advance(20,7,world);
        double t=field.actualTemperature(A,1,20,world);
        assertTrue(t>-2&&t<=4, "mixed-volume reservoir overshoot: "+t);
        for(int[] d:ThermalField.FACES){
            var k=new CellKey<>("test",d[0],d[1],d[2]);double n=field.actualTemperature(k,64,20,world);
            assertTrue(n>=-2&&n<=4);
        }
        long expected=initial+Math.round(6*(1-Math.pow(.96,20))*ThermalField.ENERGY_SCALE);
        assertEquals(expected,field.totalEnergy(),"only external reservoir changes signed ledger");
    }

    @Test void duplicateCapacityQueriesAndBlockedFrontierDoNotRepeatWork() {
        var world=new World();var field=new ThermalField<String>();
        world.put(A,64,.5,0,8,0);world.put(B,0,.5,0,0,0);
        for(int i=0;i<10000;i++)assertEquals(512,field.capacity(A,512,0,world));
        assertEquals(0,world.scans);assertEquals(0,world.probes);assertEquals(1,field.pendingSize());
        assertEquals(1,world.materialChecks,"repeat cold query must skip even membership and queue bookkeeping");
        field.geometryChanged(A);field.capacity(A,512,0,world);
        assertEquals(2,world.materialChecks,"same-tick geometry edit invalidates negative query memo");
        field.advance(0,0,world);
        for(int t=1;t<=19;t++)field.advance(t,8,world);
        assertTrue(world.perKeyProbes.getOrDefault(B,0)<=2,"known solid frontier repeatedly probed");
        int before=field.capacity(A,512,20,world);
        int materialChecks=world.materialChecks;
        for(int i=0;i<10000;i++)assertEquals(before,field.capacity(A,512,20,world));
        assertEquals(materialChecks,world.materialChecks,"verified same-tick queries must skip membership");
        world.put(B,64,.5,0,0,0); field.geometryChanged(B);
        field.advance(20,8,world);field.advance(21,8,world);
        assertTrue(field.verified(B),"opened frontier invalidated negative hint");
        assertTrue(field.capacity(A,512,22,world)<512,"cached capacity follows energy rather than freezing");
    }

    @Test void failedFrontierAcquisitionCannotConsumeReservoirServiceBudget() {
        var world=new World();var field=new ThermalField<String>();
        world.put(A,64,.5,0,8,0);field.temperature(A,64,0,world);field.advance(0,0,world);
        for(int i=0;i<4000;i++)field.temperature(new CellKey<>("test",100+i*3,0,0),64,0,world);
        field.advance(1,64,world);
        assertTrue(field.actualTemperature(A,64,1,world)>.5,"source not serviced after unknown frontier backlog");
        assertTrue(field.volumeProbes()<=ThermalField.MAX_VOLUME_PROBES);
    }

    @Test void signedSnapshotRestoresWithoutAuthorityOrEnergyReset() {
        var world=new World();var marks=new ArrayList<CellKey<String>>();var field=new ThermalField<String>(marks::add);
        world.put(A,64,4,0,0,0);world.put(B,16,-2,0,0,0);
        field.temperature(A,64,0,world);field.temperature(B,16,0,world);field.advance(0,0,world);
        long initial=field.totalEnergy();var saved=field.snapshot("test",0,0);
        assertEquals(2,saved.size());assertEquals(1,marks.size());assertTrue(field.dirtyChunk("test",0,0));
        field.saved("test",0,0);assertFalse(field.dirtyChunk("test",0,0));field.removeChunk("test",0,0);
        assertEquals(0,field.totalEnergy());assertFalse(field.dirtyChunk("test",0,0));
        field.restore("test",saved,200);assertEquals(initial,field.totalEnergy());assertFalse(field.verified(A));assertFalse(field.verified(B));
        assertEquals(512,field.capacity(A,512,200,world));assertEquals(128,field.capacity(B,128,200,world));
        assertTrue(Double.isNaN(field.actualTemperature(A,64,200,world)));
        assertEquals(-1,ThermalField.pressureCapacity(512,field.verified(A)));
        assertFalse(field.dirtyChunk("test",0,0));
        field.advance(201,0,world);assertTrue(field.verified(A));assertTrue(field.verified(B));
        assertEquals(4,field.actualTemperature(A,64,201,world));assertEquals(-2,field.actualTemperature(B,16,201,world));
        assertEquals(initial,field.totalEnergy());assertEquals(0,field.structuralExchange());
        field.advance(202,2,world);assertEquals(initial,field.totalEnergy());assertTrue(field.dirtyChunk("test",0,0));
        assertEquals(2,marks.size());
    }

    @Test void dirtySnapshotFifoCoalescesMutationsWithoutDelayingExactBarriers() {
        var world=new World();var marks=new ArrayList<CellKey<String>>();var field=new ThermalField<String>(marks::add);
        var far=new CellKey<>("test",8,0,0);world.put(A,64,.5,0,8,0);world.put(far,64,.5,0,8,0);
        field.temperature(A,64,0,world);field.advance(0,0,world);
        field.temperature(far,64,4,world);field.advance(4,0,world);
        assertEquals(2,marks.size());assertTrue(field.dirtyBatch(4,19,20).isEmpty());
        field.advance(10,2,world);assertEquals(2,marks.size(),"same dirty chunk should not mark unsaved again");
        assertEquals(List.of(new ThermalField.Chunk<>("test",0,0)),field.dirtyBatch(4,20,20));
        assertEquals(2,field.dirtyBatch(Integer.MAX_VALUE,20,0).size(),"stop/save barrier bypasses minimum age");
        field.saved("test",0,0);assertTrue(field.dirtyBatch(4,23,20).isEmpty());
        assertEquals(List.of(new ThermalField.Chunk<>("test",2,0)),field.dirtyBatch(1,24,20));
        assertTrue(field.dirtyChunk("test",2,0));field.removeChunk("test",2,0);assertFalse(field.dirtyChunk("test",2,0));
    }

    @Test void parkedRestoreSurvivesUnknownTerrainAndKnownVolumeChangeAccountsEnergy() {
        var world=new World();var field=new ThermalField<String>();
        long energy=ThermalField.energy(-2,64);var snap=List.of(new ThermalChunkData.Cell(0,0,0,64,energy));
        field.restore("test",snap,0);field.advance(0,32,world);
        assertEquals(energy,field.totalEnergy());assertFalse(field.verified(A));assertEquals(snap,field.snapshot("test",0,0));
        world.put(A,16,.5,0,0,0);assertTrue(Double.isNaN(field.actualTemperature(A,16,1,world)));
        field.advance(1,0,world);assertEquals(-2,field.actualTemperature(A,16,1,world));
        assertEquals(ThermalField.energy(-2,16),field.totalEnergy());assertEquals(field.totalEnergy()-energy,field.structuralExchange());
        assertTrue(field.dirtyChunk("test",0,0));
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
