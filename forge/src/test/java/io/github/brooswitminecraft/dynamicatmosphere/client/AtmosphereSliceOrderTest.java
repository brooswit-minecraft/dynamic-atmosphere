package io.github.brooswitminecraft.dynamicatmosphere.client;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AtmosphereSliceOrderTest {
    @Test void matchesCursorMergeAcrossGrowthReuseAndDepthTies() {
        var order = new AtmosphereSliceOrder();
        for (int count : List.of(0, 5, 8, 67, 1025, 3)) {
            var inputs = new ArrayList<>(AtmosphereOrderBenchmark.fixture(count, true));
            for (int i = 0; i < 3; i++) {
                var ties = new ArrayList<AtmosphereVolumeGeometry.Slice>();
                for (double depth : new double[]{Double.NEGATIVE_INFINITY, -0.0, 0.0, 0.0, Double.POSITIVE_INFINITY, Double.NaN})
                    ties.add(new AtmosphereVolumeGeometry.Slice(depth, 1, List.of()));
                inputs.add(new AtmosphereOrderBenchmark.Volume(ties, i == 1 ? AtmosphereRenderMaterial.VAPOR : AtmosphereRenderMaterial.SMOKE));
            }
            AtmosphereOrderBenchmark.verify(inputs, order);
            AtmosphereOrderBenchmark.verify(List.of(), order);
        }
    }
}
