package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

final class WaterRecycleDebtTest {
    @Test void exactActualRemovalAndNoPhantomRequest() {
        assertEquals(0, WaterConsumptionHooks.removed(8,8));
        assertEquals(1, WaterConsumptionHooks.removed(8,7));
        assertEquals(8, WaterConsumptionHooks.removed(8,0));
        assertEquals(0, WaterConsumptionHooks.removed(4,8));
    }

    @Test void coalescesAndRoundTripsSavedUnitsWithoutReroll() {
        var debt = WaterRecycleDebt.EMPTY.add(-5,17,-9,1).add(-5,17,-9,8).add(-5,16,-9,2);
        assertEquals(2,debt.entries().size());
        assertEquals(9,debt.entries().getFirst().units());
        var tag = WaterRecycleDebt.CODEC.encodeStart(NbtOps.INSTANCE,debt).getOrThrow();
        var restored = WaterRecycleDebt.CODEC.parse(NbtOps.INSTANCE,tag).getOrThrow();
        assertEquals(debt,restored);
        for (int i=0;i<9;i++) restored=restored.credited(0);
        assertEquals(1,restored.entries().size());
        assertEquals(2,restored.entries().getFirst().units());
        assertEquals(WaterRecycleDebt.EMPTY, restored.credited(0).credited(0));
    }

    @Test void selectsOnlyEligibleStrictlyBelowAndUniform() {
        Random r=new Random(12345);
        int lower=0, middle=0;
        for (int i=0;i<20_000;i++) {
            int y=WaterRecycleDebt.chooseY(-16,8,v->v==-16 || v==6 || v==8,r::nextInt).orElseThrow();
            if (y==-16) lower++;
            else if (y==6) middle++;
            else fail("picked source/above or ineligible cell " + y);
        }
        assertTrue(lower>9700 && lower<10300, "lower=" + lower);
        assertTrue(middle>9700 && middle<10300, "middle=" + middle);
        assertTrue(WaterRecycleDebt.chooseY(-16,8,v->false,r::nextInt).isEmpty());
        assertTrue(WaterRecycleDebt.chooseY(-16,-16,v->true,r::nextInt).isEmpty());
    }

    @Test void scopeUnwindsWithNestedExceptions() {
        assertThrows(IllegalStateException.class, () -> WaterConsumptionHooks.scoped(() -> {
            WaterConsumptionHooks.scoped(() -> { throw new IllegalStateException("refused"); });
        }));
        assertEquals(7,WaterConsumptionHooks.scoped(() -> 7));
    }
}
