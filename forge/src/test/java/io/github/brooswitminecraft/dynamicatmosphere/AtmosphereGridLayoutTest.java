package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtmosphereGridLayoutTest {

    @Test
    void migratesLegacyAmountsAndPreservesCoordinatesAndPressure() {
        int[] old = {-1, 0, 2, 1, 1, 2, 3, 500, 1, 2, 4, 2000};
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{-1, 0, 2, 1, 1, 2, 3, 256, 1, 2, 4, 1024},
            AtmosphereGridLayout.fromThousandUnitCells(old));
        assertEquals(2000, old[11]);
    }

    @Test
    void capacityScalesWithVacantBlockCount() {
        assertEquals(0, AtmosphereGridLayout.capacityForAirBlocks(0));
        assertEquals(128, AtmosphereGridLayout.capacityForAirBlocks(16));
        assertEquals(256, AtmosphereGridLayout.capacityForAirBlocks(32));
        assertEquals(512, AtmosphereGridLayout.capacityForAirBlocks(64));
        assertEquals(0, AtmosphereGridLayout.capacityForAirBlocks(-1));
        assertEquals(512, AtmosphereGridLayout.capacityForAirBlocks(65));
    }

    @Test
    void mapsCellCoordinatesToContainingMinecraftChunk() {
        assertEquals(0, AtmosphereGridLayout.chunkCoordinate(0));
        assertEquals(0, AtmosphereGridLayout.chunkCoordinate(1));
        assertEquals(0, AtmosphereGridLayout.chunkCoordinate(2));
        assertEquals(0, AtmosphereGridLayout.chunkCoordinate(3));
        assertEquals(1, AtmosphereGridLayout.chunkCoordinate(4));
        assertEquals(-1, AtmosphereGridLayout.chunkCoordinate(-1));
        assertEquals(-1, AtmosphereGridLayout.chunkCoordinate(-2));
        assertEquals(-1, AtmosphereGridLayout.chunkCoordinate(-3));
        assertEquals(-1, AtmosphereGridLayout.chunkCoordinate(-4));
        assertEquals(-2, AtmosphereGridLayout.chunkCoordinate(-5));
    }

    @Test
    void producerAndSimulationCadencesAreIndependent() {
        assertEquals(300, AtmosphereGridLayout.PRODUCER_INTERVAL_TICKS);
        assertEquals(120, AtmosphereGridLayout.simulationIntervalTicks());
    }

    @Test
    void simulationUsesStrictFutureCadenceBoundaries() {
        assertEquals(120, AtmosphereGridLayout.nextSimulationTick(0));
        assertEquals(120, AtmosphereGridLayout.nextSimulationTick(119));
        assertEquals(240, AtmosphereGridLayout.nextSimulationTick(120));
        assertEquals(360, AtmosphereGridLayout.nextSimulationTick(241));
    }

    @Test
    void currentCellsRunEightChecksPerThousandTicks() {
        int checks = 0;
        for (int tick = 1; tick <= 1000; tick++) {
            if (AtmosphereGridLayout.isSimulationTick(tick)) checks++;
        }
        assertEquals(8, checks);
    }

    @Test
    void sourceTickCheckUsesTheSameCadenceAsGridScheduling() {
        assertFalse(AtmosphereGridLayout.isSimulationTick(0));
        assertFalse(AtmosphereGridLayout.isSimulationTick(119));
        assertTrue(AtmosphereGridLayout.isSimulationTick(120));
        assertFalse(AtmosphereGridLayout.isSimulationTick(121));
        assertTrue(AtmosphereGridLayout.isSimulationTick(240));
        assertTrue(AtmosphereGridLayout.isSimulationTick(960));
        assertFalse(AtmosphereGridLayout.isSimulationTick(1000));
    }
}
