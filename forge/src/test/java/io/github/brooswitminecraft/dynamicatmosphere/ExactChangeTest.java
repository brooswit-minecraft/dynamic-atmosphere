package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A plant changes completely or not at all, whatever refuses the change or rewrites it. */
class ExactChangeTest {
    private static final BlockPos POS = new BlockPos(1, 64, 1), TOP = POS.above();
    private static BlockState air, grass, lower, upper, cobweb;

    @BeforeAll static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        air = Blocks.AIR.defaultBlockState();
        grass = Blocks.SHORT_GRASS.defaultBlockState();
        lower = Blocks.ROSE_BUSH.defaultBlockState();
        upper = lower.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
        cobweb = Blocks.COBWEB.defaultBlockState();
    }

    /**
     * Two blocks. One of them can refuse its first change, or turn into a cobweb right after it. Whatever
     * stands at {@code stuck} after its first change stays for good, and {@code never} takes no change at all.
     * Writing {@code echo} to the top turns the block below it into a cobweb.
     */
    private static final class World {
        final Map<BlockPos, BlockState> blocks = new HashMap<>();
        BlockPos refuses, rewrites, stuck, never;
        BlockState echo;
        private boolean held;

        World(BlockState at, BlockState above) { blocks.put(POS, at); blocks.put(TOP, above); }

        boolean set(BlockPos pos, BlockState state, int flags) {
            if (pos.equals(never) || held && pos.equals(stuck)) return false;
            if (pos.equals(refuses)) { refuses = null; return false; }
            if (pos.equals(stuck)) held = true;
            blocks.put(pos.immutable(), state);
            if (pos.equals(rewrites)) { rewrites = null; blocks.put(pos.immutable(), cobweb); }
            if (pos.equals(TOP) && state == echo) blocks.put(POS, cobweb);
            return true;
        }

        boolean change(BlockState state, BlockState above) { return ExactChange.apply(blocks::get, this::set, POS, state, above); }
        void holds(BlockState at, BlockState above) { assertEquals(Map.of(POS, at, TOP, above), blocks); }
    }

    @Test void bothHalvesAppearOrNeither() {
        for (var before : List.of(air, grass)) {
            var world = new World(before, air);
            assertTrue(world.change(lower, upper));
            world.holds(lower, upper);
            for (var where : List.of(POS, TOP)) {
                var refusing = new World(before, air);
                refusing.refuses = where;
                assertFalse(refusing.change(lower, upper));
                refusing.holds(before, air);
                var rewriting = new World(before, air);
                rewriting.rewrites = where;
                assertFalse(rewriting.change(lower, upper));
                rewriting.holds(before, air);
            }
        }
    }

    @Test void aTallPlantTurnsIntoGrassWithItsTopOrStaysWhole() {
        var world = new World(lower, upper);
        assertTrue(world.change(grass, air));
        world.holds(grass, air);
        for (var where : List.of(POS, TOP)) {
            var refusing = new World(lower, upper);
            refusing.refuses = where;
            assertFalse(refusing.change(grass, air));
            refusing.holds(lower, upper);
            var rewriting = new World(lower, upper);
            rewriting.rewrites = where;
            assertFalse(rewriting.change(grass, air));
            rewriting.holds(lower, upper);
        }
    }

    @Test void aChangeThatCannotBePutBackIsNeverCalledUndone() {
        for (var before : List.of(air, grass)) {
            // The top is always refused and the new lower half can't be taken away again.
            var kept = new World(before, air);
            kept.never = TOP;
            kept.stuck = POS;
            assertTrue(kept.change(lower, upper));
            kept.holds(lower, air);
            // Something else took the lower half's place for good, so the top must not stay on it.
            var replaced = new World(before, air);
            replaced.rewrites = replaced.stuck = POS;
            assertTrue(replaced.change(lower, upper));
            replaced.holds(cobweb, air);
            var top = new World(before, air);
            top.rewrites = top.stuck = TOP;
            assertTrue(top.change(lower, upper));
            top.holds(before, cobweb);
        }
        var toGrass = new World(lower, upper);
        toGrass.rewrites = toGrass.stuck = POS;
        assertTrue(toGrass.change(grass, air));
        toGrass.holds(cobweb, air);
        var one = new World(grass, upper);
        one.rewrites = one.stuck = POS;
        assertTrue(one.change(Blocks.POPPY.defaultBlockState(), null));
        one.holds(cobweb, upper);
    }

    @Test void puttingTheTopBackCanChangeTheBlockBelow() {
        var toGrass = new World(lower, upper);
        toGrass.refuses = POS;
        toGrass.echo = upper;
        assertTrue(toGrass.change(grass, air));
        toGrass.holds(cobweb, upper);
        for (var before : List.of(air, grass)) {
            var growing = new World(before, air);
            growing.refuses = TOP;
            growing.echo = air;
            assertTrue(growing.change(lower, upper));
            growing.holds(cobweb, air);
        }
    }

    @Test void aBlockThatTakesNoChangeAtAllIsUnchanged() {
        for (var where : List.of(POS, TOP)) {
            var growing = new World(grass, air);
            growing.never = where;
            assertFalse(growing.change(lower, upper));
            growing.holds(grass, air);
            var fading = new World(lower, upper);
            fading.never = where;
            assertFalse(fading.change(grass, air));
            fading.holds(lower, upper);
        }
    }

    @Test void aOneBlockPlantLeavesTheBlockAboveAlone() {
        var world = new World(grass, cobweb);
        world.refuses = TOP;
        assertTrue(world.change(Blocks.POPPY.defaultBlockState(), null));
        world.holds(Blocks.POPPY.defaultBlockState(), cobweb);
        var rewriting = new World(grass, air);
        rewriting.rewrites = POS;
        assertFalse(rewriting.change(Blocks.POPPY.defaultBlockState(), null));
        rewriting.holds(grass, air);
    }
}
