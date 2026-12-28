package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereMaterial;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import io.github.brooswitminecraft.layeredslopes.Anchor;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredMaterials;
import io.github.brooswitminecraft.layeredslopes.LayeredSideBlock;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;

/**
 * Test-only cells for the shipped vapor_moss, smoke_cracks and dust rules: each sealed in bedrock, with
 * a known amount of material. The mod's own rule pass does all the converting and settling. The layout
 * and every expected result come from the rules alone, so the same check works after a restart.
 *
 * <p>Cobwebs fill the places where a dirt layer could settle but none is wanted: they are neither
 * air nor a full face, and never change by themselves.
 */
final class WeatheringFixture {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final BlockPos ORIGIN = new BlockPos(64, 0, 64);
    private static final int SIDE = 10, LEVELS = 7, STEP = 8;
    private static final String VAPOR = "dynamicatmosphere:vapor";
    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), WEB = Blocks.COBWEB.defaultBlockState(),
        BEDROCK = Blocks.BEDROCK.defaultBlockState(),
        // Water that touches its neighbours but cannot flow into them.
        WATER = Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE)
            .setValue(BlockStateProperties.WATERLOGGED, true);
    /** Where the block under test is, with cobweb above it and cobweb or, for a hanging layer, air below. */
    private static final int TARGET = index(1, 2, 1);

    enum Kind {
        CONVERT, SETTLE, ALREADY_CONVERTED, NO_MATERIAL, TOO_THIN, BELOW_COST, ENCLOSED, REFUSED,
        FULL_STACK, NO_SUPPORT, WET
    }

    private enum Site { OPEN, SHORT, ENCLOSED, BESIDE_WATER }

    record Rule(String material, double threshold, int cost, Map<Block, Block> pairs) { }

    /** {@code steps} is how many times the rule's cost is spent; {@code vapor} shares the cell with Dust. */
    record Cell(Kind kind, Rule rule, BlockPos origin, BlockState[] before, int at, BlockState after, int steps, int vapor) {
        BlockPos pos() { return pos(at); }

        BlockPos pos(int i) { return origin.offset(i % 4, i / 16, i / 4 % 4); }

        BlockState wanted(int i) { return i == at ? after : before[i]; }

        int capacity() { return 8 * (int) Arrays.stream(before).filter(BlockState::isAir).count(); }

        /** What the cell is given: plenty, or just short in one way. */
        int start() {
            int least = (int) Math.ceil(capacity() * rule.threshold());
            return switch (kind) {
                case NO_MATERIAL -> 0;
                case TOO_THIN -> least - 1;
                case BELOW_COST -> rule.cost() - 1;
                // Just enough for one layer, and too little for the rules that change dirt.
                case SETTLE, FULL_STACK, NO_SUPPORT -> least + 4;
                default -> capacity();
            };
        }
    }

    record Report(int converted, int settled, int unchanged, int refused, int attempts, List<String> problems) {
        String line() {
            return "Weathering check: converted=" + converted + ", settled=" + settled + ", unchanged=" + unchanged
                + ", refused=" + refused + " after " + attempts + " attempts, problems=" + problems.size();
        }
    }

    static List<Cell> cells(ServerLevel level) throws IOException {
        var cells = new ArrayList<Cell>();
        for (String name : List.of("vapor_moss", "smoke_cracks")) {
            var rule = rule(level, name);
            rule.pairs().forEach((from, to) -> {
                for (var state : states(from)) convert(cells, rule, state, to.withPropertiesOf(state), 1, Site.OPEN, 0);
                same(cells, Kind.ALREADY_CONVERTED, rule, to.defaultBlockState(), Site.OPEN, 0);
                shortages(cells, rule, from.defaultBlockState(), 0);
            });
            same(cells, Kind.REFUSED, rule, DustFixtureMod.REFUSING.get().defaultBlockState(), Site.OPEN, 0);
        }
        dust(cells, rule(level, "dust_covers_grass"), rule(level, "dust_mud"), rule(level, "dust_smooths_stone"));
        settling(cells, rule(level, "dust_settles"));
        return cells;
    }

    /** Every layer height, on the floor and under the ceiling; a turned state of stairs and slabs. */
    private static List<BlockState> states(Block block) {
        var all = block.getStateDefinition().getPossibleStates();
        if (block instanceof LayeredBlock)
            return all.stream().filter(state -> !state.getOptionalValue(BlockStateProperties.SNOWY).orElse(false)).toList();
        return List.of(all.stream().filter(state -> !state.getOptionalValue(BlockStateProperties.WATERLOGGED).orElse(false))
            .reduce((first, last) -> last).orElseThrow());
    }

    private static void dust(List<Cell> cells, Rule cover, Rule mud, Rule smooth) {
        var dry = new LinkedHashMap<>(cover.pairs());
        dry.putAll(smooth.pairs());
        for (var from : dry.keySet()) for (var state : states(from)) follow(cells, cover, dry, state, Site.OPEN, 0);
        // Half full of vapor counts as wet. Only a hanging layer has one open block more.
        int half = open(BEDROCK, Site.OPEN) / 2;
        mud.pairs().forEach((from, to) -> {
            for (var state : states(from))
                convert(cells, mud, state, to.withPropertiesOf(state), 1, Site.OPEN, open(state, Site.OPEN) / 2);
            var full = from.defaultBlockState();
            if (from instanceof LayeredBlock) full = full.setValue(LayeredBlock.LAYERS, 16);
            else follow(cells, cover, dry, full, Site.OPEN, half - 1); // one unit of vapor short of wet
            convert(cells, mud, full, to.withPropertiesOf(full), 1, Site.BESIDE_WATER, 0);
            shortages(cells, mud, from.defaultBlockState(), half);
        });
        for (var to : new LinkedHashSet<>(mud.pairs().values())) same(cells, Kind.ALREADY_CONVERTED, mud, to.defaultBlockState(), Site.OPEN, half);
        for (var to : new LinkedHashSet<>(dry.values())) if (!dry.containsKey(to))
            same(cells, Kind.ALREADY_CONVERTED, cover, to.defaultBlockState(), Site.OPEN, 0);
        for (var rule : List.of(cover, smooth)) for (var from : rule.pairs().keySet()) shortages(cells, rule, from.defaultBlockState(), 0);
        same(cells, Kind.REFUSED, cover, DustFixtureMod.REFUSING.get().defaultBlockState(), Site.OPEN, 0);
    }

    /** The dry steps to their end; both rules that take them ask the same fullness and cost. */
    private static void follow(List<Cell> cells, Rule rule, Map<Block, Block> dry, BlockState state, Site site, int vapor) {
        var end = state;
        int steps = 0;
        for (; dry.containsKey(end.getBlock()); steps++) end = dry.get(end.getBlock()).withPropertiesOf(end);
        if (steps == 0) same(cells, Kind.ALREADY_CONVERTED, rule, state, site, vapor);
        else convert(cells, rule, state, end, steps, site, vapor);
    }

    private static void shortages(List<Cell> cells, Rule rule, BlockState state, int vapor) {
        same(cells, Kind.NO_MATERIAL, rule, state, Site.OPEN, vapor);
        same(cells, Kind.TOO_THIN, rule, state, Site.OPEN, vapor);
        same(cells, Kind.BELOW_COST, rule, state, Site.SHORT, Math.min(vapor, open(state, Site.SHORT)));
        same(cells, Kind.ENCLOSED, rule, state, Site.ENCLOSED, Math.min(vapor, open(state, Site.ENCLOSED)));
    }

    private static void convert(List<Cell> cells, Rule rule, BlockState from, BlockState to, int steps, Site site, int vapor) {
        add(cells, Kind.CONVERT, rule, room(from, site), TARGET, to, steps, vapor);
    }

    private static void same(List<Cell> cells, Kind kind, Rule rule, BlockState state, Site site, int vapor) {
        add(cells, kind, rule, room(state, site), TARGET, state, 0, vapor);
    }

    private static int open(BlockState state, Site site) {
        return 8 * (int) Arrays.stream(room(state, site)).filter(BlockState::isAir).count();
    }

    /**
     * A cell around one block, with no place in it where a dirt layer could settle: a full block's own sides
     * are walls, but the open places beside them have water below, and Dust settles only in dry places.
     */
    private static BlockState[] room(BlockState state, Site site) {
        var room = new BlockState[64];
        for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) {
            boolean near = Math.abs(x - 1) + Math.abs(z - 1) == 1;
            if (site == Site.SHORT) {
                // Six open blocks: thick enough for each rule, yet holding less than one cost.
                if (z == 1 && x > 1) column(room, x, z, WEB, x == 2 ? WATER : AIR, AIR, WEB);
                else if (z == 2 && x > 0) column(room, x, z, WEB, AIR, WEB, WEB);
                else column(room, x, z, WEB, WEB, WEB, WEB);
            }
            else if (site == Site.ENCLOSED && near) column(room, x, z, WEB, AIR, WEB, WEB);
            else if (site == Site.BESIDE_WATER && x == 0 && z == 1) column(room, x, z, WEB, WATER, WATER, WEB);
            else column(room, x, z, WEB, near ? WATER : AIR, AIR, WEB);
        }
        boolean hangs = state.getOptionalValue(LayeredBlock.ANCHOR).orElse(Anchor.FLOOR) == Anchor.CEILING;
        column(room, 1, 1, WEB, hangs ? AIR : WEB, state, WEB);
        return room;
    }

    private static void settling(List<Cell> cells, Rule rule) {
        var layer = rule.pairs().values().iterator().next().defaultBlockState();
        var thin = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("dynamicterrain:layered_smooth_stone")).defaultBlockState();
        var podzol = Blocks.PODZOL.defaultBlockState();
        var grass = Blocks.SHORT_GRASS.defaultBlockState();
        for (var anchor : Anchor.values()) {
            boolean floor = anchor == Anchor.FLOOR;
            var stack = layer.setValue(LayeredBlock.ANCHOR, anchor);
            for (var kind : List.of(Kind.SETTLE, Kind.NO_MATERIAL, Kind.TOO_THIN)) settle(cells, kind, rule, floor ? 0 : 3,
                stack.setValue(LayeredBlock.LAYERS, 1), 0, floor ? AIR : WEB, AIR, AIR, floor ? WEB : AIR);
            settle(cells, Kind.WET, rule, floor ? 0 : 3, null, 100, floor ? AIR : WEB, AIR, AIR, floor ? WEB : AIR);
            for (int layers = 1; layers <= 4; layers++) {
                var now = stack.setValue(LayeredBlock.LAYERS, layers);
                settle(cells, layers < 4 ? Kind.SETTLE : Kind.FULL_STACK, rule, floor ? 0 : 3,
                    stack.setValue(LayeredBlock.LAYERS, layers + 1), 0, floor ? now : WEB, AIR, AIR, floor ? WEB : now);
            }
        }
        settle(cells, Kind.SETTLE, rule, 1, layer.setValue(LayeredBlock.LAYERS, 1), 0,
            Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP), AIR, AIR, WEB);
        // Under a full roof, but Layered Blocks would rest the layer on what is below instead of hanging it.
        settle(cells, Kind.NO_SUPPORT, rule, 0, null, 0, podzol, grass, AIR, BEDROCK);
        for (var poor : List.of(WEB, Blocks.OAK_SLAB.defaultBlockState(), Blocks.WHITE_CARPET.defaultBlockState(),
                Blocks.TORCH.defaultBlockState(), thin.setValue(LayeredBlock.LAYERS, 3)))
            settle(cells, Kind.NO_SUPPORT, rule, 0, null, 0, BEDROCK, poor, AIR, BEDROCK);
        // Stacks that no longer have a full face on their own side.
        settle(cells, Kind.NO_SUPPORT, rule, 0, null, 0, podzol, grass,
            layer.setValue(LayeredBlock.ANCHOR, Anchor.CEILING).setValue(LayeredBlock.LAYERS, 2), BEDROCK);
        settle(cells, Kind.NO_SUPPORT, rule, 0, null, 0, WEB, layer.setValue(LayeredBlock.LAYERS, 2), AIR, WEB);
        settle(cells, Kind.WET, rule, 0, null, 0, WATER, AIR, AIR, WEB);
        var side = LayeredMaterials.sideOf((LayeredBlock) layer.getBlock()).orElseThrow().defaultBlockState();
        for (var wall : Direction.Plane.HORIZONTAL) {
            var one = side.setValue(LayeredSideBlock.SUPPORT, wall);
            wall(cells, Kind.SETTLE, rule, wall, BEDROCK, AIR, one, 0);
            int layers = 1 + wall.get2DDataValue();
            var now = one.setValue(LayeredBlock.LAYERS, layers);
            if (layers < 4) wall(cells, Kind.SETTLE, rule, wall, BEDROCK, now, one.setValue(LayeredBlock.LAYERS, layers + 1), 0);
            else wall(cells, Kind.FULL_STACK, rule, wall, BEDROCK, now, now, 0);
        }
        wall(cells, Kind.WET, rule, Direction.EAST, WATER, AIR, AIR, 0);
        wall(cells, Kind.WET, rule, Direction.EAST, BEDROCK, AIR, AIR, 100);
        wall(cells, Kind.NO_SUPPORT, rule, Direction.EAST, Blocks.OAK_FENCE.defaultBlockState(), AIR, AIR, 0);
        // Six open blocks, one of them a dry floor.
        var few = new BlockState[64];
        Arrays.fill(few, WEB);
        column(few, 1, 1, BEDROCK, AIR, WEB, WEB);
        for (int x = 0; x < 4; x++) column(few, x, 3, WEB, AIR, WEB, WEB);
        column(few, 3, 2, WEB, AIR, WEB, WEB);
        add(cells, Kind.BELOW_COST, rule, few, index(1, 1, 1), AIR, 0, 0);
    }

    private static void wall(List<Cell> cells, Kind kind, Rule rule, Direction wall, BlockState against, BlockState now, BlockState after, int vapor) {
        var room = LayerExchangeFixture.wallRoom(wall, against, AIR, now, AIR);
        int air = 8 * (int) Arrays.stream(room).filter(BlockState::isAir).count();
        add(cells, kind, rule, room, index(1, 1, 1), after, kind == Kind.SETTLE ? 1 : 0, vapor * air / 100);
    }

    /** One column to settle in between cobweb; {@code vapor} is in percent of what the cell holds. */
    private static void settle(List<Cell> cells, Kind kind, Rule rule, int y, BlockState laid, int vapor, BlockState... column) {
        var room = new BlockState[64];
        for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++)
            if (Math.abs(x - 1) + Math.abs(z - 1) == 1) column(room, x, z, WEB, WEB, WEB, WEB);
            else column(room, x, z, WEB, AIR, AIR, WEB);
        column(room, 1, 1, column);
        int air = 8 * (int) Arrays.stream(room).filter(BlockState::isAir).count();
        boolean lays = kind == Kind.SETTLE;
        add(cells, kind, rule, room, index(1, y, 1), lays ? laid : column[y], lays ? 1 : 0, vapor * air / 100);
    }

    private static int index(int x, int y, int z) { return x + 4 * z + 16 * y; }

    private static void column(BlockState[] room, int x, int z, BlockState... column) {
        for (int y = 0; y < 4; y++) room[index(x, y, z)] = column[y];
    }

    private static void add(List<Cell> cells, Kind kind, Rule rule, BlockState[] before, int at, BlockState after, int steps, int vapor) {
        int n = cells.size();
        if (n >= SIDE * SIDE * LEVELS) throw new IllegalStateException("Too many weathering cells");
        var origin = ORIGIN.offset(n % SIDE * STEP, n / (SIDE * SIDE) * STEP, n / SIDE % SIDE * STEP);
        cells.add(new Cell(kind, rule, origin, before, at, after, steps, vapor));
    }

    private static Rule rule(ServerLevel level, String name) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", "atmosphere/atmosphere_to_block/" + name + ".json");
        JsonObject json;
        try (var in = level.getServer().getResourceManager().openAsReader(id)) {
            json = JsonParser.parseReader(in).getAsJsonObject();
        }
        var entries = new JsonArray();
        entries.add(json);
        if (json.has("also_convert")) entries.addAll(json.getAsJsonArray("also_convert"));
        var pairs = new LinkedHashMap<Block, Block>();
        for (var entry : entries) {
            var pair = new Block[2];
            for (int i = 0; i < 2; i++) {
                var block = ResourceLocation.parse(entry.getAsJsonObject().get(i == 0 ? "replace" : "block").getAsString());
                pair[i] = BuiltInRegistries.BLOCK.getOptional(block)
                    .orElseThrow(() -> new IllegalStateException(name + " names a missing block: " + block));
            }
            pairs.put(pair[0], pair[1]);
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
        for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-4, -4, -4), ORIGIN.offset(SIDE * STEP, LEVELS * STEP, SIDE * STEP)))
            level.setBlock(pos, BEDROCK, QUIET);
        clearGas(level);
        for (var cell : cells) {
            // Cobweb around the room, so nothing outside the room can carry a layer.
            for (var pos : BlockPos.betweenClosed(cell.origin().offset(-1, -1, -1), cell.origin().offset(4, 4, 4))) level.setBlock(pos, WEB, QUIET);
            // Except under the bottom or over the top of the room, where that is the place to settle.
            if (cell.at() == index(1, 0, 1)) level.setBlock(cell.pos().below(), BEDROCK, QUIET);
            if (cell.at() == index(1, 3, 1)) level.setBlock(cell.pos().above(), BEDROCK, QUIET);
            for (int i = 0; i < 64; i++) level.setBlock(cell.pos(i), cell.before()[i], QUIET);
            int capacity = amountAndCapacity(level, cell.pos(), cell.rule().material())[1], start = cell.start();
            if (capacity != cell.capacity()) throw new IllegalStateException(cell.kind() + " cell holds " + capacity + ", not " + cell.capacity());
            if (cell.kind() == Kind.BELOW_COST && (start > capacity || (double) start / capacity < cell.rule().threshold()))
                throw new IllegalStateException("The shortage cell holds " + capacity);
            if (start > 0 && !(boolean) call("emitPack", level, cell.pos(), cell.rule().material(), start)
                || cell.vapor() > 0 && !(boolean) call("emitPack", level, cell.pos(), VAPOR, cell.vapor()))
                throw new IllegalStateException("No material accepted at " + cell.pos());
        }
    }

    /**
     * Slimes that spawned here left gas. Walled in with no room at all, its pressure breaks cobwebs, and one between
     * two rooms lets their gas mix.
     */
    @SuppressWarnings("unchecked")
    private static void clearGas(ServerLevel level) {
        var materials = new ArrayList<>(List.of(VAPOR, "dynamicatmosphere:smoke"));
        for (var material : AtmosphereMaterial.values()) materials.add(material.id());
        for (var material : materials) ((AtmosphereGrid<ResourceKey<Level>>) call("packGrid", material)).retain(cell ->
            !cell.key().dimension().equals(level.dimension()) || outside(cell.key().x(), ORIGIN.getX(), SIDE)
                || outside(cell.key().y(), ORIGIN.getY(), LEVELS) || outside(cell.key().z(), ORIGIN.getZ(), SIDE));
    }

    /** Whether a gas cell lies outside the bedrock on one axis; it is 4 blocks wide, like the bedrock's border. */
    private static boolean outside(int cell, int origin, int rooms) {
        return cell * 4 < origin - 4 || cell * 4 > origin + rooms * STEP;
    }

    static Report check(ServerLevel level, List<Cell> cells) {
        int converted = 0, settled = 0, unchanged = 0, refused = 0;
        var problems = new ArrayList<String>();
        for (var cell : cells) {
            var rule = cell.rule();
            var wrong = new ArrayList<String>();
            for (int i = 0; i < 64; i++) {
                var state = level.getBlockState(cell.pos(i));
                if (state != cell.wanted(i)) wrong.add(state + " at " + (i % 4) + "," + (i / 16) + "," + (i / 4 % 4) + " instead of " + cell.wanted(i));
            }
            int amount = amountAndCapacity(level, cell.pos(), rule.material())[0], left = cell.start() - cell.steps() * rule.cost();
            if (amount != left) wrong.add(amount + " " + rule.material() + " instead of " + left);
            if (!rule.material().equals(VAPOR)) {
                int vapor = amountAndCapacity(level, cell.pos(), VAPOR)[0];
                if (vapor != cell.vapor()) wrong.add(vapor + " vapor instead of " + cell.vapor());
            }
            if (!wrong.isEmpty()) problems.add(cell.kind() + " " + cell.before()[cell.at()] + " with " + cell.vapor() + " vapor: " + String.join("; ", wrong));
            else switch (cell.kind()) {
                case CONVERT -> converted++;
                case SETTLE -> settled++;
                case REFUSED -> refused++;
                default -> unchanged++;
            }
        }
        return new Report(converted, settled, unchanged, refused, RefusingBlock.refusals, problems);
    }

    static int[] amountAndCapacity(ServerLevel level, BlockPos pos, String material) {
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
    static Object call(String name, Object... arguments) {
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
