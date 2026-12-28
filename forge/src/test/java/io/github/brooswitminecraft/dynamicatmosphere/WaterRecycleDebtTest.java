package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

final class WaterRecycleDebtTest {
    @Test void firstDirectPaletteChangeNotLaterNetOrFailedWrite() {
        var moved=new WaterConsumptionReceipt();
        assertTrue(moved.capture(8,7));
        assertFalse(moved.capture(7,0)); // remaining seven moved by a nested callback
        assertEquals(1,moved.units());
        var refill=new WaterConsumptionReceipt();
        assertTrue(refill.capture(8,7));
        assertFalse(refill.capture(7,8)); // independent refill doesn't erase actual consumption
        assertEquals(1,refill.units());
        var refused=new WaterConsumptionReceipt();
        assertFalse(refused.capture(8,8));
        assertFalse(refused.capture(8,0)); // later callback is not the direct write
        assertEquals(0,refused.units());
        assertEquals(0,new WaterConsumptionReceipt().units()); // no palette call
        var waterlogged=new WaterConsumptionReceipt();
        assertTrue(waterlogged.capture(8,0)); // FF's actual full waterlogged drain
        assertEquals(8,waterlogged.units());
    }

    @Test void coalescesAndRoundTripsSavedUnitsWithoutReroll() {
        var debt=WaterRecycleDebt.EMPTY.add(-5,17,-9,1).add(-5,17,-9,8).add(-5,16,-9,2);
        assertEquals(2,debt.entries().size());
        assertEquals(9,debt.entries().getFirst().units());
        var tag=WaterRecycleDebt.encode(WaterRecycleDebt.Stored.readable(debt));
        var restored=WaterRecycleDebt.decode(tag,-2,-3,-64,320).debt();
        assertEquals(debt,restored);
        for(int i=0;i<9;i++) restored=restored.credited(0);
        assertEquals(1,restored.entries().size());
        assertEquals(2,restored.entries().getFirst().units());
        assertEquals(WaterRecycleDebt.EMPTY,restored.credited(0).credited(0));
    }

    @Test void quarantinesBadVersionTypeDuplicateAndOutsideBoundsVerbatim() {
        var invalid=List.of(
            new WaterRecycleDebt(List.of(new WaterRecycleDebt.Entry(0,80,0,1))), // above max cell
            new WaterRecycleDebt(List.of(new WaterRecycleDebt.Entry(0,-17,0,1))), // below min
            new WaterRecycleDebt(List.of(new WaterRecycleDebt.Entry(4,0,0,1))), // different chunk
            new WaterRecycleDebt(List.of(new WaterRecycleDebt.Entry(0,0,0,1),new WaterRecycleDebt.Entry(0,0,0,2))));
        for(var bad:invalid) {
            var raw=WaterRecycleDebt.encode(WaterRecycleDebt.Stored.readable(bad));
            var stored=WaterRecycleDebt.decode(raw,0,0,-64,320);
            assertNull(stored.debt());
            assertEquals(raw,WaterRecycleDebt.encode(stored));
        }
        CompoundTag wrongVersion=new CompoundTag();
        wrongVersion.putInt("version",999);wrongVersion.putString("private_raw_field","retained");
        var wrongType=StringTag.valueOf("unrecognized raw data");
        for(var raw:List.of(wrongVersion,wrongType)) {
            var stored=WaterRecycleDebt.decode(raw,0,0,-64,320);
            assertNull(stored.debt());
            assertEquals(raw,WaterRecycleDebt.encode(stored));
        }
        var partial=new WaterRecycleDebt(List.of(new WaterRecycleDebt.Entry(0,-16,0,1),new WaterRecycleDebt.Entry(0,79,0,2)));
        assertEquals(partial,partial.validate(0,0,-64,320));
    }

    @Test void quarantinesNumericCoercionAndRefusesOverflow() {
        var correct=WaterRecycleDebt.EMPTY.add(0,0,0,8);
        CompoundTag raw=(CompoundTag)WaterRecycleDebt.encode(WaterRecycleDebt.Stored.readable(correct));
        for (int kind=0;kind<3;kind++) {
            CompoundTag malformed=raw.copy();
            var entry=(CompoundTag)((ListTag)malformed.get("entries")).get(0);
            if(kind==0) entry.putLong("x",4294967296L); // would narrow to 0
            if(kind==1) entry.putDouble("units",1.5); // would truncate
            if(kind==2) entry.putString("unknown","preserve");
            var saved=WaterRecycleDebt.decode(malformed,0,0,-64,320);
            assertNull(saved.debt());
            assertEquals(malformed,WaterRecycleDebt.encode(saved));
        }
        var huge=new WaterRecycleDebt(List.of(new WaterRecycleDebt.Entry(0,0,0,Long.MAX_VALUE-1)));
        assertTrue(huge.canAdd(0,0,0,1));
        assertFalse(huge.canAdd(0,0,0,2));
        assertTrue(huge.canAdd(0,1,0,8));
    }

    @Test void selectsOnlyEligibleStrictlyBelowAndUniform() {
        Random r=new Random(12345);
        int lower=0,middle=0;
        for(int i=0;i<20_000;i++) {
            var sample=WaterRecycleDebt.sampleY(-16,8,v->v==-16||v==6||v==8
                ? WaterRecycleDebt.Probe.ELIGIBLE:WaterRecycleDebt.Probe.INELIGIBLE,r::nextInt);
            assertTrue(sample.complete());
            int y=sample.chosen().orElseThrow();
            if(y==-16) lower++;else if(y==6) middle++;else fail("ineligible "+y);
        }
        assertTrue(lower>9700&&lower<10300,"lower="+lower);
        assertTrue(middle>9700&&middle<10300,"middle="+middle);
        assertTrue(WaterRecycleDebt.sampleY(-16,8,v->WaterRecycleDebt.Probe.INELIGIBLE,r::nextInt).chosen().isEmpty());
        assertTrue(WaterRecycleDebt.sampleY(-16,-16,v->WaterRecycleDebt.Probe.ELIGIBLE,r::nextInt).chosen().isEmpty());
    }

    @Test void globalColdProbeBudgetDefersIncompleteColumnsUntilWarm() {
        Set<Integer> warmed=new HashSet<>();
        Random r=new Random(9);
        var firstBudget=new WaterRecycleDebt.ProbeBudget(4096);
        var first=WaterRecycleDebt.sampleY(-16,80,y->{
            if(!firstBudget.charge(!warmed.contains(y)))return WaterRecycleDebt.Probe.DEFER;
            warmed.add(y);return WaterRecycleDebt.Probe.ELIGIBLE;
        },r::nextInt);
        assertFalse(first.complete());
        assertTrue(first.chosen().isEmpty());
        assertEquals(63,warmed.size());
        // Same budget shared with another cold source cannot start the 64th scan.
        assertFalse(firstBudget.charge(true));
        assertEquals(1,firstBudget.remaining());
        var secondBudget=new WaterRecycleDebt.ProbeBudget(4096);
        // A complete current sample, with different eligibility than before; no stale choice.
        var second=WaterRecycleDebt.sampleY(-16,80,y->{
            if(!secondBudget.charge(!warmed.contains(y)))return WaterRecycleDebt.Probe.DEFER;
            warmed.add(y);return y==79?WaterRecycleDebt.Probe.ELIGIBLE:WaterRecycleDebt.Probe.INELIGIBLE;
        },r::nextInt);
        assertTrue(second.complete());
        assertEquals(79,second.chosen().orElseThrow());
        assertEquals(96,warmed.size());
        assertEquals(4096-63-33*65,secondBudget.remaining());
        assertTrue(secondBudget.charge(false)); // final selected-cell recheck
    }

    @Test void scopeUnwindsWithNestedExceptions() {
        assertThrows(IllegalStateException.class,()->WaterConsumptionHooks.scoped(()->{
            WaterConsumptionHooks.scoped(()->{throw new IllegalStateException("refused");});
        }));
        assertEquals(7,WaterConsumptionHooks.scoped(()->7));
    }
}
