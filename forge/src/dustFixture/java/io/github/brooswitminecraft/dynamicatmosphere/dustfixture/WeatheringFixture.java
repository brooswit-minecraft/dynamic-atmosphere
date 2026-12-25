package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Test-only cells for the loaded vapor_moss and smoke_cracks rules: each sealed in bedrock, with one
 * block and a known amount of material. The mod's own rule pass does all the converting. The layout
 * and every expected result come from the rules alone, so the same check works after a restart.
 */
final class WeatheringFixture {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final BlockPos ORIGIN = new BlockPos(64, 0, 64);
    private static final int SIDE = 10, LEVELS = 4, STEP = 8;

    enum Kind { CONVERT, ALREADY_CONVERTED, NO_MATERIAL, TOO_THIN, BELOW_COST, ENCLOSED, REFUSED }

    record Rule(String material, double threshold, int cost, List<Block[]> pairs) { }

    record Cell(Kind kind, Rule rule, BlockPos origin, BlockPos pos, BlockState before, BlockState after) {
        boolean converts() { return kind == Kind.CONVERT; }

        /** What the cell is given: full, or just short in one way. */
        int start(int capacity) {
            return switch (kind) {
                case NO_MATERIAL -> 0;
                case TOO_THIN -> (int) Math.ceil(capacity * rule.threshold()) - 1;
                case BELOW_COST -> rule.cost() - 1;
                default -> capacity;
            };
        }
    }

    record Report(int converted, int unchanged, int refused, int attempts, List<String> problems) {
        String line() {
            return "Weathering check: converted=" + converted + ", unchanged=" + unchanged + ", refused=" + refused
                + " after " + attempts + " attempts, problems=" + problems.size();
        }
    }

    static List<Cell> cells(ServerLevel level) throws IOException {
        var cells = new ArrayList<Cell>();
        for (String name : List.of("vapor_moss", "smoke_cracks")) {
            var rule = rule(level, name);
            for (var pair : rule.pairs()) {
                boolean layered = BuiltInRegistries.BLOCK.getKey(pair[0]).getNamespace().equals("dynamicterrain");
                var plain = pair[0].defaultBlockState();
                // Every layer height, on the floor and under the ceiling.
                for (var state : layered ? pair[0].getStateDefinition().getPossibleStates() : List.of(plain))
                    add(cells, Kind.CONVERT, rule, state, pair[1].withPropertiesOf(state));
                add(cells, Kind.ALREADY_CONVERTED, rule, pair[1].withPropertiesOf(plain), null);
                for (var kind : List.of(Kind.NO_MATERIAL, Kind.TOO_THIN, Kind.BELOW_COST, Kind.ENCLOSED))
                    add(cells, kind, rule, plain, null);
            }
            add(cells, Kind.REFUSED, rule, DustFixtureMod.REFUSING.get().defaultBlockState(), null);
        }
        return cells;
    }

    private static void add(List<Cell> cells, Kind kind, Rule rule, BlockState before, BlockState after) {
        int n = cells.size();
        if (n >= SIDE * SIDE * LEVELS) throw new IllegalStateException("Too many weathering cells");
        var origin = ORIGIN.offset(n % SIDE * STEP, n / (SIDE * SIDE) * STEP, n / SIDE % SIDE * STEP);
        int height = kind == Kind.ENCLOSED ? 1 : before.toString().contains("anchor=ceiling") ? 3 : 0;
        cells.add(new Cell(kind, rule, origin, origin.offset(1, height, 1), before, after == null ? before : after));
    }

    private static Rule rule(ServerLevel level, String name) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", "atmosphere/atmosphere_to_block/" + name + ".json");
        JsonObject json;
        try (var in = level.getServer().getResourceManager().openAsReader(id)) {
            json = JsonParser.parseReader(in).getAsJsonObject();
        }
        var entries = new JsonArray();
        entries.add(json);
        entries.addAll(json.getAsJsonArray("also_convert"));
        var pairs = new ArrayList<Block[]>();
        for (var entry : entries) {
            var pair = new Block[2];
            for (int i = 0; i < 2; i++) {
                var block = ResourceLocation.parse(entry.getAsJsonObject().get(i == 0 ? "replace" : "block").getAsString());
                pair[i] = BuiltInRegistries.BLOCK.getOptional(block)
                    .orElseThrow(() -> new IllegalStateException(name + " names a missing block: " + block));
            }
            pairs.add(pair);
        }
        return new Rule(json.get("material").getAsString(), json.get("min_fullness").getAsDouble(),
            json.get("cost_on_success").getAsInt(), pairs);
    }

    /** False, with nothing placed, while a chunk of the test area is not simulated yet. */
    static boolean ready(ServerLevel level, List<Cell> cells) {
        for (var cell : cells) if (level.getChunkSource().getChunkNow(cell.pos().getX() >> 4, cell.pos().getZ() >> 4) == null
            || !readable(level, cell)) return false;
        return true;
    }

    private static boolean readable(ServerLevel level, Cell cell) {
        // Above the test area is open sky, which only reads as room once the chunk is simulated.
        return amountAndCapacity(level, cell.origin().atY(ORIGIN.getY() + (LEVELS + 2) * STEP), cell.rule().material())[1] > 0;
    }

    static void place(ServerLevel level, List<Cell> cells) {
        var bedrock = Blocks.BEDROCK.defaultBlockState();
        for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-4, -4, -4), ORIGIN.offset(SIDE * STEP, LEVELS * STEP, SIDE * STEP)))
            level.setBlock(pos, bedrock, QUIET);
        for (var cell : cells) {
            for (int i = 0; i < 64; i++) {
                // At most seven open blocks: thick enough for the rule, yet holding less than one cost.
                if (cell.kind() == Kind.BELOW_COST && (i / 16 != cell.pos().getY() - cell.origin().getY() || i % 16 >= 8)) continue;
                level.setBlock(cell.origin().offset(i % 4, i / 16, i / 4 % 4), Blocks.AIR.defaultBlockState(), QUIET);
            }
            if (cell.kind() == Kind.ENCLOSED) for (var face : Direction.values()) level.setBlock(cell.pos().relative(face), bedrock, QUIET);
            level.setBlock(cell.pos(), cell.before(), QUIET);
            int capacity = amountAndCapacity(level, cell.pos(), cell.rule().material())[1];
            int start = cell.start(capacity);
            if (cell.kind() == Kind.BELOW_COST && (start > capacity || (double) start / capacity < cell.rule().threshold()))
                throw new IllegalStateException("The shortage cell holds " + capacity);
            if (start > 0 && !(boolean) call("emitPack", level, cell.pos(), cell.rule().material(), start))
                throw new IllegalStateException("No material accepted at " + cell.pos());
        }
    }

    static Report check(ServerLevel level, List<Cell> cells) {
        int converted = 0, unchanged = 0, refused = 0;
        var problems = new ArrayList<String>();
        for (var cell : cells) {
            var state = level.getBlockState(cell.pos());
            int[] now = amountAndCapacity(level, cell.pos(), cell.rule().material());
            int amount = cell.start(now[1]) - (cell.converts() ? cell.rule().cost() : 0);
            if (state != cell.after() || now[0] != amount) {
                problems.add(cell.kind() + " " + cell.before() + ": found " + state + " with " + now[0] + " " + cell.rule().material()
                    + ", expected " + cell.after() + " with " + amount);
            } else if (cell.converts()) converted++;
            else if (cell.kind() == Kind.REFUSED) refused++;
            else unchanged++;
        }
        return new Report(converted, unchanged, refused, RefusingBlock.refusals, problems);
    }

    /** Takes the fixture's own block out of the world again, before the fixture mod is removed. */
    static void clear(ServerLevel level, List<Cell> cells) {
        RefusingBlock.removable = true;
        for (var cell : cells) if (cell.kind() == Kind.REFUSED) level.setBlock(cell.pos(), Blocks.BEDROCK.defaultBlockState(), QUIET);
        RefusingBlock.removable = false;
    }

    private static int[] amountAndCapacity(ServerLevel level, BlockPos pos, String material) {
        Object cell = call("packCell", level, pos, material);
        try {
            var type = cell.getClass();
            var amount = type.getDeclaredMethod("amount");
            var capacity = type.getDeclaredMethod("capacity");
            amount.setAccessible(true);
            capacity.setAccessible(true);
            return new int[] {(int) amount.invoke(cell), (int) capacity.invoke(cell)};
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** Vapor and Smoke have no public cell view, and shipping one only for a test is not worth it. */
    private static Object call(String name, Object... arguments) {
        try {
            var field = DynamicAtmosphereMod.class.getDeclaredField("prototype");
            field.setAccessible(true);
            Object runtime = field.get(null);
            for (Method method : runtime.getClass().getDeclaredMethods())
                if (method.getName().equals(name) && method.getParameterCount() == arguments.length) {
                    method.setAccessible(true);
                    return method.invoke(runtime, arguments);
                }
            throw new NoSuchMethodException(name);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private WeatheringFixture() { }
}
