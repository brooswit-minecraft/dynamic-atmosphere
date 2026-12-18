package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GenerationQueueTest {
    private final Map<String, Object> queue = new LinkedHashMap<>();

    @Test void initializedReplacementEvictsUnfinishedPredecessorWithoutSeeding() {
        Object old = new Object(), loaded = new Object();
        AtmosphereRuleRunner.trackGeneration(queue, "a", old, 4096, false, c -> fail());
        assertSame(old, queue.get("a"));
        AtmosphereRuleRunner.trackGeneration(queue, "a", loaded, null, false, c -> fail());
        assertTrue(queue.isEmpty());
    }

    @Test void newChunkStartsOnceAndSavedProgressSurvivesReplacementAndLateUnload() {
        Object fresh = new Object(), resumed = new Object();
        var starts = new java.util.ArrayList<Object>();
        AtmosphereRuleRunner.trackGeneration(queue, "a", fresh, null, true, starts::add);
        AtmosphereRuleRunner.trackGeneration(queue, "a", fresh, 0, true, starts::add);
        AtmosphereRuleRunner.trackGeneration(queue, "a", resumed, 4096, false, starts::add);
        queue.remove("a", fresh);
        assertEquals(java.util.List.of(fresh), starts);
        assertEquals(Map.of("a", resumed), queue);
    }
}
