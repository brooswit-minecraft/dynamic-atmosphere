package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import io.github.brooswitminecraft.layeredslopes.Anchor;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredSnowBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;
import java.lang.reflect.Method;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.commands.FillBiomeCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Same-tick fixture through the production cell rule/payment path, using the loaded shipped rules.
 * All non-target air hangs over cobweb, so no other place in the cell can take a floor layer. */
final class SnowFixture {
    private static final String HAZE = "dynamicatmosphere:snow_haze";
    private static final BlockPos ORIGIN = new BlockPos(72, 96, 72);
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState WEB = Blocks.COBWEB.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState END = Blocks.END_STONE.defaultBlockState();
    private static final BlockState ICE = Blocks.PACKED_ICE.defaultBlockState();
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    record Case(String rule, BlockState old, BlockState below, BlockState expected) { }

    private static BlockState layer(int amount, boolean migrated, Anchor anchor) {
        return LayeredSlopesMod.LAYERED_SNOW_BLOCK.get().defaultBlockState()
            .setValue(LayeredBlock.LAYERS, amount).setValue(LayeredBlock.ANCHOR, anchor)
            .setValue(LayeredSnowBlock.MIGRATED, migrated);
    }

    private static BlockState vanilla(int amount) {
        return Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, amount);
    }

    private static List<Case> cases() {
        var two = layer(2, false, Anchor.FLOOR);
        var four = layer(4, false, Anchor.FLOOR);
        var six = layer(6, false, Anchor.FLOOR);
        var fifteen = layer(15, false, Anchor.FLOOR);
        var sixteen = layer(16, false, Anchor.FLOOR);
        var ceiling = layer(4, false, Anchor.CEILING);
        return List.of(
            new Case("frost_hollow_snow", AIR, STONE, two),
            new Case("snow_haze_coating", AIR, STONE, two),
            new Case("void_rime", AIR, END, two),
            new Case("frost_hollow_snow", AIR, ICE, AIR),
            new Case("void_rime", AIR, STONE, AIR),
            new Case("snow_haze_coating", AIR, WEB, AIR),
            new Case("snow_haze_coating", Blocks.WATER.defaultBlockState(), STONE, Blocks.WATER.defaultBlockState()),
            new Case("avalanche_accumulation", vanilla(2), STONE, six),
            new Case("ice_crystal_accumulation", vanilla(2), STONE, six),
            new Case("avalanche_accumulation", two, STONE, four),
            new Case("ice_crystal_accumulation", two, STONE, four),
            new Case("avalanche_accumulation", layer(14, false, Anchor.FLOOR), STONE, sixteen),
            new Case("ice_crystal_accumulation", layer(14, false, Anchor.FLOOR), STONE, sixteen),
            new Case("avalanche_accumulation", fifteen, STONE, fifteen),
            new Case("ice_crystal_accumulation", sixteen, STONE, sixteen),
            new Case("avalanche_accumulation", vanilla(8), STONE, vanilla(8)),
            new Case("ice_crystal_accumulation", ceiling, STONE, ceiling),
            new Case("avalanche_accumulation", layer(2, true, Anchor.FLOOR), STONE, layer(4, true, Anchor.FLOOR)),
            new Case("ice_crystal_accumulation", layer(2, true, Anchor.FLOOR), STONE, layer(4, true, Anchor.FLOOR)),
            new Case("ice_crystal_accumulation", two, ICE, two),
            new Case("frost_hollow_snow", two, STONE, two)
        );
    }

    private static BlockPos origin(int i) {
        return ORIGIN.offset(i % 8 * 8, 0, i / 8 * 8);
    }

    static boolean ready(ServerLevel level) {
        for (int cx = 4; cx <= 8; cx++) for (int cz = 4; cz <= 6; cz++)
            if (level.getChunkSource().getChunkNow(cx, cz) == null) return false;
        if (WeatheringFixture.amountAndCapacity(level, ORIGIN.above(8), HAZE)[1] == 0) return false;
        return true;
    }

    /** Query the runtime's loaded rules, not a duplicate test implementation. */
    private static Object rule(String id) throws ReflectiveOperationException {
        var pack = Class.forName("io.github.brooswitminecraft.dynamicatmosphere.AtmospherePack");
        var field = pack.getDeclaredField("current");
        field.setAccessible(true);
        Object snapshot = field.get(null);
        for (Object rule : (List<?>) member(snapshot, "rules"))
            if (member(rule, "id").toString().equals("dynamicatmosphere:" + id)) return rule;
        throw new IllegalStateException("Missing shipped snow rule: " + id);
    }

    private static Object member(Object record, String name) throws ReflectiveOperationException {
        Method method = record.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return method.invoke(record);
    }

    static int check(ServerLevel level) throws ReflectiveOperationException {
        // Entire tested y-band has the real cold biome; weathering rooms below are unchanged.
        var biome = level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.SNOWY_PLAINS);
        var changed = FillBiomeCommand.fill(level, ORIGIN.offset(-8, -4, -8), ORIGIN.offset(68, 4, 28), biome);
        if (changed.right().isPresent()) throw new IllegalStateException("Could not set cold snow fixture biome");
        var cases = cases();
        for (int i = 0; i < cases.size(); i++) {
            var test = cases.get(i);
            var cell = origin(i);
            var target = cell.offset(1, 1, 1);
            // Room contents and the exact intended state are installed in this same tick.
            for (BlockPos at : BlockPos.betweenClosed(cell, cell.offset(3, 3, 3)))
                level.setBlock(at, at.getY() >= cell.getY() + 2 ? AIR : WEB, QUIET);
            level.setBlock(target.below(), test.below(), QUIET);
            level.setBlock(target, test.old(), QUIET);
            if (!level.getBiome(target).is(Biomes.SNOWY_PLAINS)) throw new IllegalStateException("fixture must be cold");
            var prior = new BlockState[64];
            for (int j = 0; j < 64; j++) {
                BlockPos at = cell.offset(j % 4, j / 16, j / 4 % 4);
                prior[j] = level.getBlockState(at);
            }
            Object rule = rule(test.rule());
            if ((double) member(rule, "chance") != 1) throw new IllegalStateException("fixture requires guaranteed rule chance");
            String material = (String) member(rule, "material");
            int cost = (int) member(rule, "cost");
            int[] before = WeatheringFixture.amountAndCapacity(level, target, material);
            if (before[0] != 0 || before[1] < cost) throw new IllegalStateException("bad initial cell " + i + ": " + java.util.Arrays.toString(before));
            int start = before[1];
            if (!(boolean) WeatheringFixture.call("emitPack", level, target, material, start))
                throw new IllegalStateException("snow fixture gas not accepted " + i);
            int haze = WeatheringFixture.amountAndCapacity(level, target, HAZE)[0];
            Object key = WeatheringFixture.call("packCellKey", level, target, material);
            WeatheringFixture.call("applyCellRule", level, key, rule);
            int paid = test.old() == test.expected() ? 0 : cost;
            int actual = WeatheringFixture.amountAndCapacity(level, target, material)[0];
            if (actual != start - paid) throw new IllegalStateException("snow payment " + i + ": " + actual + " expected " + (start - paid));
            int afterHaze = WeatheringFixture.amountAndCapacity(level, target, HAZE)[0];
            if (afterHaze != haze - (material.equals(HAZE) ? paid : 0))
                throw new IllegalStateException("duplicate snow-haze emission " + i);
            for (int j = 0; j < 64; j++) {
                BlockPos at = cell.offset(j % 4, j / 16, j / 4 % 4);
                var expected = at.equals(target) ? test.expected() : prior[j];
                if (level.getBlockState(at) != expected)
                    throw new IllegalStateException("snow case " + i + " " + at + ": got " + level.getBlockState(at) + ", expected " + expected);
            }
        }
        return cases.size();
    }

    private SnowFixture() {}
}
