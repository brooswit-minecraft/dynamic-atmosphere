package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RainColumnTest {
    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** A column of air with the given blocks placed at heights. */
    private static RainColumn.Column column(Map<Integer, Block> blocks) {
        return y -> {
            Block block = blocks.get(y);
            return (block == null ? Blocks.AIR : block).defaultBlockState();
        };
    }

    private static List<int[]> spans(Map<Integer, Block> blocks, Set<Integer> readyCloudBases, int low, int top, boolean wetAtTop) {
        var out = new ArrayList<int[]>();
        RainColumn.spans(column(blocks), readyCloudBases::contains, low, top, wetAtTop, (b, t) -> out.add(new int[] {b, t}));
        return out;
    }

    @Test
    void liquidWaterAboveAirNoLongerRains() {
        var blocks = new HashMap<Integer, Block>(Map.of(70, Blocks.WATER, 60, Blocks.STONE));
        assertTrue(spans(blocks, Set.of(), 60, 80, false).isEmpty());
        assertFalse(RainColumn.reaches(column(blocks), 65, 70, false));
    }

    @Test
    void liquidLavaAboveAirDoesNotRain() {
        var blocks = new HashMap<Integer, Block>(Map.of(70, Blocks.LAVA, 60, Blocks.STONE));
        assertTrue(spans(blocks, Set.of(), 60, 80, false).isEmpty());
        assertFalse(RainColumn.reaches(column(blocks), 65, 70, false));
    }

    @Test
    void rainReadyVaporStillRainsDownToTheGround() {
        var blocks = new HashMap<Integer, Block>(Map.of(60, Blocks.STONE));
        var rain = spans(blocks, Set.of(76), 60, 80, false);
        assertEquals(1, rain.size());
        assertEquals(61, rain.get(0)[0]);
        assertEquals(76, rain.get(0)[1]);
        assertTrue(RainColumn.reaches(column(blocks), 65, 76, true));
    }

    @Test
    void vaporThatIsNotRainReadyStillDoesNotRain() {
        var blocks = new HashMap<Integer, Block>(Map.of(60, Blocks.STONE));
        // A vapor cell short of its rain threshold leaves no cloud base in the column.
        assertTrue(spans(blocks, Set.of(), 60, 80, false).isEmpty());
        assertFalse(RainColumn.reaches(column(blocks), 65, 76, false));
    }

    @Test
    void waterOrLavaBeneathAReadyCloudShelterTheAirBelow() {
        for (Block liquid : List.of(Blocks.WATER, Blocks.LAVA)) {
            var blocks = new HashMap<Integer, Block>(Map.of(70, liquid, 60, Blocks.STONE));
            var rain = spans(blocks, Set.of(76), 60, 80, false);
            assertEquals(1, rain.size(), liquid.toString());
            assertEquals(71, rain.get(0)[0]);
            assertEquals(76, rain.get(0)[1]);
            assertFalse(RainColumn.reaches(column(blocks), 65, 76, true), liquid.toString());
            assertTrue(RainColumn.reaches(column(blocks), 72, 76, true), liquid.toString());
        }
    }

    @Test
    void rainFallingFromAboveTheWindowFillsItUntilTheFirstBlock() {
        var blocks = new HashMap<Integer, Block>(Map.of(60, Blocks.STONE));
        var rain = spans(blocks, Set.of(), 60, 80, true);
        assertEquals(1, rain.size());
        assertEquals(61, rain.get(0)[0]);
        assertEquals(81, rain.get(0)[1]);
    }

    @Test
    void aBlockAtThePositionItselfIsNeverRainedOn() {
        BlockState stone = Blocks.STONE.defaultBlockState();
        RainColumn.Column solid = y -> stone;
        assertFalse(RainColumn.reaches(solid, 65, 76, true));
    }
}
