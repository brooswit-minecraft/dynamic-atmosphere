package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RuleTurnsTest {
    private static final int BUDGET = AtmosphereRuleRunner.COLOR_CHECKS_PER_TICK;

    /** Checks each rule got over some ticks, when its entry in {@code due} is how many it has waiting. */
    private static int[] serve(int ticks, int[] due) {
        var served = new int[due.length];
        int first = 0;
        for (int tick = 0; tick < ticks; tick++) {
            int before = java.util.Arrays.stream(served).sum();
            first = AtmosphereRuleRunner.serveInTurn(due.length, first, BUDGET, rule -> {
                if (served[rule] >= due[rule]) return false;
                served[rule]++;
                return true;
            });
            assertEquals(BUDGET, java.util.Arrays.stream(served).sum() - before, "the budget is a hard limit");
        }
        return served;
    }

    @Test
    void idleRulesNeitherSlowBusyOnesNorFavorTheirNeighbor() {
        int busy = Integer.MAX_VALUE;
        assertArrayEquals(new int[] {640, 640, 640}, serve(30, new int[] {busy, busy, busy}));

        var withIdle = new int[43];
        withIdle[0] = withIdle[41] = withIdle[42] = busy;
        var served = serve(30, withIdle);
        assertEquals(640, served[0]);
        assertEquals(640, served[41]);
        assertEquals(640, served[42]);
    }

    @Test
    void aSmallRuleIsServedAndTheRestOfThePassGoesOn() {
        assertArrayEquals(new int[] {5, 59, 64}, serve(2, new int[] {5, Integer.MAX_VALUE, Integer.MAX_VALUE}));
    }

    @Test
    void aPassWithNothingDueKeepsItsPlace() {
        assertEquals(7, AtmosphereRuleRunner.serveInTurn(9, 7, BUDGET, rule -> false));
        assertEquals(0, AtmosphereRuleRunner.serveInTurn(0, 0, BUDGET, rule -> true));
    }
}
