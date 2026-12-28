package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.brooswitminecraft.layeredslopes.Anchor;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredMaterials;
import io.github.brooswitminecraft.layeredslopes.LayeredSideBlock;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;

/**
 * Test-only cells for the shipped rules that trade layers for gas and gas for layers or an effect, plus
 * the same rules for a layered block only this fixture knows. Each cell is sealed in bedrock with a known
 * amount of gas. Prices and limits come from the rules, the expected end is worked out from them alone,
 * and the mod's own passes do all the work, so the same check works after a restart. Some cells also hold
 * the free gas that looks the same, from slimes or shroomlights, which may never pay for a layer.
 */
final class LayerExchangeFixture {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final BlockPos ORIGIN = new BlockPos(160, 0, 64);
    private static final int SIDE = 10, STEP = 8;
    private static final String GLOWS = "dynamicatmosphere_fixture_glows", GLOW_GAS = "dynamicatmosphere:glow_gas", SLIME = "dynamicatmosphere:slime";
    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), WEB = Blocks.COBWEB.defaultBlockState(),
        BEDROCK = Blocks.BEDROCK.defaultBlockState();
    private static final int TARGET = index(1, 1, 1);

    /** One material: its full block, its layers, and the prices and limits both ways. */
    record Trade(String material, Block full, LayeredBlock layer, int units, double emitLimit, int cost, double settleFrom, int most) { }

    record Glow(double threshold, int cost) { }

    /** {@code after} is what must be at {@link #TARGET}; every other block must be as it was. */
    record Cell(String name, String material, BlockPos origin, BlockState[] before, int start, BlockState after, int left, int pigs, Trade trade, Glow glow, String free, int freeStart) {
        BlockPos pos(int i) { return origin.offset(i % 4, i / 16, i / 4 % 4); }

        BlockPos pos() { return pos(TARGET); }
    }

    /** How far south of the first cell the bedrock around the last one reaches. */
    private static int end(int cells) { return (cells / SIDE + 1) * STEP; }

    /** Whether these cells take up land at this place; the same world holds others. */
    static boolean reaches(ServerLevel level, int z) throws IOException { return ORIGIN.getZ() + end(cells(level).size()) >= z; }

    /** Loaded cells that still hold enough Exhaust to grow a plant, so growth has work there. Loads nothing. */
    static int growing(ServerLevel level) throws IOException {
        int growing = 0;
        for (var cell : cells(level)) if (cell.material().equals("dynamicatmosphere:exhaust")
            && level.getChunkSource().getChunkNow(cell.origin().getX() >> 4, cell.origin().getZ() >> 4) != null
            && WeatheringFixture.amountAndCapacity(level, cell.origin(), cell.material())[0] >= 20) growing++;
        return growing;
    }

    static List<Cell> cells(ServerLevel level) throws IOException {
        var glowstone = trade(level, "dynamicatmosphere", "glowstone_emits_layers", "glow_settles", Blocks.GLOWSTONE);
        var slime = trade(level, "dynamicatmosphere", "slime_emits_layers", "slime_settles", Blocks.SLIME_BLOCK);
        var unknown = trade(level, DustFixtureMod.MOD_ID, "test_layer_emits", "test_layer_settles", DustFixtureMod.TEST_BLOCK.get());
        var refusing = trade(level, DustFixtureMod.MOD_ID, "refusing_layer_emits", "refusing_layer_settles", null);
        var outline = json(level, "dynamicatmosphere", "atmosphere_to_effect_entity", "glowstone_gas_outline");
        var glow = new Glow(outline.get("min_fullness").getAsDouble(), outline.get("cost_on_success").getAsInt());
        var cells = new ArrayList<Cell>();
        for (var trade : List.of(glowstone, slime, unknown)) {
            emitting(cells, trade);
            settling(cells, trade);
            walls(cells, trade);
        }
        // Adding to it and taking from it are both refused, so nothing may be spent or given.
        var stubborn = refusing.layer().defaultBlockState().setValue(LayeredBlock.LAYERS, 2);
        same(cells, "refused taking", refusing, room(BEDROCK, stubborn, AIR), 0);
        same(cells, "refused adding", refusing, room(BEDROCK, stubborn, AIR), thick(refusing, room(BEDROCK, stubborn, AIR)));
        glowing(cells, glowstone, glow);
        free(cells, glowstone, GLOW_GAS);
        free(cells, slime, SLIME);
        var pen = pen(WEB);
        add(cells, "pigs among free and paid gas", glowstone, pen, thick(glowstone, pen), WEB, -1, 2, glow, GLOW_GAS, thick(glowstone, pen));
        return cells;
    }

    /** However thick the free gas is, only the paid gas beside it settles, and only by what it holds itself. */
    private static void free(List<Cell> cells, Trade trade, String free) {
        for (var anchor : Anchor.values()) {
            var room = anchor == Anchor.FLOOR ? room(BEDROCK, AIR, AIR) : room(AIR, AIR, BEDROCK);
            int start = thick(trade, room), poor = (int) Math.ceil(trade.settleFrom() * capacity(room)) - 1;
            add(cells, "free gas alone, " + anchor, trade, room, 0, AIR, 0, 0, null, free, start);
            add(cells, "free gas and too little paid, " + anchor, trade, room, poor, AIR, poor, 0, null, free, start);
            add(cells, "free and paid gas, " + anchor, trade, room, start, layers(trade, anchor, 1), start - trade.cost(), 0, null, free, start);
        }
        var layered = room(BEDROCK, layers(trade, Anchor.FLOOR, 1), AIR);
        add(cells, "a layer giving off among free gas", trade, layered, 0, AIR, trade.units(), 0, null, free, thick(trade, layered));
    }

    private static void emitting(List<Cell> cells, Trade trade) {
        var full = trade.full().defaultBlockState();
        emit(cells, "full block on the floor", trade, room(BEDROCK, full, AIR), layers(trade, Anchor.FLOOR, 1), 16);
        emit(cells, "full block under the ceiling", trade, room(AIR, full, BEDROCK), layers(trade, Anchor.CEILING, 1), 16);
        for (var anchor : Anchor.values()) for (int layers : new int[] {1, 2, 3, 15, 16}) {
            var state = layers(trade, anchor, layers);
            boolean floor = anchor == Anchor.FLOOR;
            emit(cells, layers + " layers, " + anchor, trade, room(floor ? BEDROCK : AIR, state, floor ? AIR : BEDROCK), layers(trade, anchor, 1), layers);
        }
        same(cells, "hanging free", trade, room(AIR, full, AIR), 0);
        var buried = room(BEDROCK, full, BEDROCK);
        beside(buried, 1, BEDROCK);
        same(cells, "buried", trade, buried, 0);
        // One unit too much gas for a whole layer's worth to fit under the limit.
        var state = layers(trade, Anchor.FLOOR, 5);
        var at = room(BEDROCK, state, AIR);
        same(cells, "at the limit", trade, at, (int) (trade.emitLimit() * capacity(at)) - trade.units() + 1);
        // Room for exactly one more layer's worth.
        add(cells, "just under the limit", trade, at, (int) (trade.emitLimit() * capacity(at)) - trade.units(),
            layers(trade, Anchor.FLOOR, 4), (int) (trade.emitLimit() * capacity(at)), 0, null);
    }

    /** Layer by layer until the next one no longer fits, or none is left; {@code one} is how the last one looks. */
    private static void emit(List<Cell> cells, String name, Trade trade, BlockState[] room, BlockState one, int layers) {
        int limit = (int) (trade.emitLimit() * capacity(room)), gas = 0, left = layers;
        while (left > 0 && gas + trade.units() <= limit) {
            gas += trade.units();
            left--;
        }
        add(cells, name, trade, room, 0, left == 0 ? AIR : left == layers ? room[TARGET] : one.setValue(LayeredBlock.LAYERS, left), gas, 0, null);
    }

    private static void settling(List<Cell> cells, Trade trade) {
        var floor = room(BEDROCK, AIR, AIR);
        var ceiling = room(AIR, AIR, BEDROCK);
        settle(cells, "new floor layer", trade, floor, layers(trade, Anchor.FLOOR, 1));
        settle(cells, "new ceiling layer", trade, ceiling, layers(trade, Anchor.CEILING, 1));
        settle(cells, "second floor layer", trade, room(BEDROCK, layers(trade, Anchor.FLOOR, 1), AIR), layers(trade, Anchor.FLOOR, 2));
        settle(cells, "second ceiling layer", trade, room(AIR, layers(trade, Anchor.CEILING, 1), BEDROCK), layers(trade, Anchor.CEILING, 2));
        for (var room : List.of(floor, ceiling)) same(cells, "too thin", trade, room, (int) Math.ceil(trade.settleFrom() * capacity(room)) - 1);
        var most = room(BEDROCK, layers(trade, Anchor.FLOOR, trade.most()), WEB);
        beside(most, 1, WEB); // a full stack is a wall and a floor itself
        same(cells, "full stack", trade, most, thick(trade, most));
        for (var poor : List.of(WEB, Blocks.OAK_SLAB.defaultBlockState(), Blocks.WHITE_CARPET.defaultBlockState())) {
            var room = room(poor, AIR, BEDROCK);
            same(cells, "on " + poor.getBlock(), trade, room, thick(trade, room));
        }
        // So few open blocks that thick gas is still worth less than one layer.
        var few = new BlockState[64];
        Arrays.fill(few, BEDROCK);
        few[index(1, 2, 1)] = WEB;
        few[TARGET] = AIR;
        for (int i = 0, open = 1; i < 64 && 8 * (open + 1) * trade.settleFrom() <= trade.cost() - 1; i += 2, open++) {
            int free = 32 + i / 2; // the third floor of the cell, over cobweb, so nothing can settle there
            if (free >= 48) break;
            if (free == index(1, 2, 1)) continue;
            few[free] = AIR;
            few[free - 16] = free - 16 == TARGET ? AIR : WEB;
            few[free + 16] = WEB;
        }
        same(cells, "less than one layer", trade, few, trade.cost() - 1);
    }

    private static void settle(List<Cell> cells, String name, Trade trade, BlockState[] room, BlockState after) {
        int start = thick(trade, room);
        add(cells, name, trade, room, start, after, start - trade.cost(), 0, null);
    }

    /** The same on walls, which come last: a floor or a ceiling is used before them. */
    private static void walls(List<Cell> cells, Trade trade) {
        for (var wall : Direction.Plane.HORIZONTAL) {
            var one = side(trade, wall, 1);
            settle(cells, "new layer on the " + wall + " wall", trade, wallRoom(wall, BEDROCK, AIR, AIR, AIR), one);
            settle(cells, "second layer on the " + wall + " wall", trade, wallRoom(wall, BEDROCK, AIR, one, AIR), side(trade, wall, 2));
            for (int layers : wall.getAxis() == Direction.Axis.X ? new int[] {1, 16} : new int[] {2, 3, 15})
                emit(cells, layers + " layers on the " + wall + " wall", trade, wallRoom(wall, BEDROCK, AIR, side(trade, wall, layers), AIR), one, layers);
        }
        var wall = Direction.EAST;
        settle(cells, "floor before wall", trade, wallRoom(wall, BEDROCK, BEDROCK, AIR, AIR), layers(trade, Anchor.FLOOR, 1));
        settle(cells, "ceiling before wall", trade, wallRoom(wall, BEDROCK, AIR, AIR, BEDROCK), layers(trade, Anchor.CEILING, 1));
        var thin = wallRoom(wall, BEDROCK, AIR, AIR, AIR);
        same(cells, "too thin for a wall", trade, thin, (int) Math.ceil(trade.settleFrom() * capacity(thin)) - 1);
        var most = wallRoom(wall, BEDROCK, WEB, side(trade, wall, trade.most()), WEB);
        same(cells, "full stack on a wall", trade, most, thick(trade, most));
        // The back of stairs is a whole face. Dry it holds a layer, with water in it it doesn't.
        var stairs = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, wall.getOpposite());
        settle(cells, "on the back of stairs", trade, wallRoom(wall, stairs, AIR, AIR, AIR), side(trade, wall, 1));
        for (var poor : List.of(stairs.setValue(BlockStateProperties.WATERLOGGED, true), Blocks.OAK_SLAB.defaultBlockState(),
                Blocks.OAK_FENCE.defaultBlockState(), layers(trade, Anchor.FLOOR, 5))) {
            var room = wallRoom(wall, poor, AIR, AIR, AIR);
            same(cells, "beside " + poor, trade, room, thick(trade, room));
        }
    }

    /** One place that touches {@code against} on one side, and no other wall, floor or ceiling anywhere. */
    static BlockState[] wallRoom(Direction wall, BlockState against, BlockState below, BlockState target, BlockState above) {
        var room = new BlockState[64];
        for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++)
            if (Math.abs(x - 1) + Math.abs(z - 1) == 1) column(room, x, z, WEB, WEB, WEB, WEB);
            else column(room, x, z, AIR, WEB, AIR, AIR);
        column(room, 1, 1, below, target, above, WEB);
        room[index(1 + wall.getStepX(), 1, 1 + wall.getStepZ())] = against;
        return room;
    }

    private static BlockState side(Trade trade, Direction wall, int layers) {
        return LayeredMaterials.sideOf(trade.layer()).orElseThrow().defaultBlockState()
            .setValue(LayeredSideBlock.SUPPORT, wall).setValue(LayeredSideBlock.LAYERS, layers);
    }

    private static void beside(BlockState[] room, int y, BlockState state) {
        for (var side : Direction.Plane.HORIZONTAL) room[index(1 + side.getStepX(), y, 1 + side.getStepZ())] = state;
    }

    /** Pigs in the gas: every start or renewal of Glowing is paid for, from a layer's own gas too. */
    private static void glowing(List<Cell> cells, Trade trade, Glow glow) {
        var layer = pen(layers(trade, Anchor.FLOOR, 1));
        for (int pigs = 1; pigs <= 2; pigs++)
            add(cells, "one layer, then glowing pigs", trade, layer, 0, AIR, -1, pigs, glow);
        for (int pigs = 1; pigs <= 2; pigs++)
            add(cells, "pigs and an open floor both want the gas", trade, pen(AIR), thick(trade, pen(AIR)), null, -1, pigs, glow);
        add(cells, "pig in too little gas", trade, pen(WEB), (int) Math.ceil(glow.threshold() * capacity(pen(WEB))) - 1, WEB, -1, 1, glow);
    }

    /** A closed pen with the block under test in one corner on bedrock, and cobweb for the rest of the floor. */
    private static BlockState[] pen(BlockState state) {
        var room = new BlockState[64];
        for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) {
            boolean inside = x > 1 || z > 1;
            var rest = inside ? WEB : BEDROCK;
            // Cobweb beside the bedrock, so nothing can settle on that either.
            var free = x + z > 2 ? AIR : rest;
            column(room, x, z, rest, free, free, rest);
        }
        column(room, 1, 1, BEDROCK, state, WEB, WEB);
        return room;
    }

    /** One column to work in; the rest of the cell is open but offers no floor, ceiling, wall or stack. */
    private static BlockState[] room(BlockState below, BlockState target, BlockState above) {
        var room = new BlockState[64];
        for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) column(room, x, z, WEB, AIR, AIR, WEB);
        column(room, 1, 1, below, target, above, above.isAir() ? WEB : BEDROCK);
        if (!above.isAir()) beside(room, 2, WEB); // or the ceiling's own sides would be walls
        return room;
    }

    private static BlockState layers(Trade trade, Anchor anchor, int layers) {
        return trade.layer().defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor).setValue(LayeredBlock.LAYERS, layers);
    }

    private static int capacity(BlockState[] room) { return 8 * (int) Arrays.stream(room).filter(BlockState::isAir).count(); }

    /** Enough to settle once and no more. */
    private static int thick(Trade trade, BlockState[] room) { return (int) Math.ceil(trade.settleFrom() * capacity(room)) + 4; }

    private static int index(int x, int y, int z) { return x + 4 * z + 16 * y; }

    private static void column(BlockState[] room, int x, int z, BlockState... column) {
        for (int y = 0; y < 4; y++) room[index(x, y, z)] = column[y];
    }

    private static void same(List<Cell> cells, String name, Trade trade, BlockState[] room, int gas) {
        add(cells, name, trade, room, gas, room[TARGET], gas, 0, null);
    }

    private static void add(List<Cell> cells, String name, Trade trade, BlockState[] before, int start, BlockState after, int left, int pigs, Glow glow) {
        add(cells, name, trade, before, start, after, left, pigs, glow, null, 0);
    }

    private static void add(List<Cell> cells, String name, Trade trade, BlockState[] before, int start, BlockState after, int left, int pigs, Glow glow,
                            String free, int freeStart) {
        int n = cells.size();
        cells.add(new Cell(name, trade.material(), ORIGIN.offset(n % SIDE * STEP, 0, n / SIDE * STEP), before, start, after, left, pigs, trade, glow, free, freeStart));
    }

    private static Trade trade(ServerLevel level, String namespace, String emits, String settles, Block full) throws IOException {
        var out = json(level, namespace, "block_to_atmosphere", emits);
        var in = json(level, namespace, "atmosphere_to_block", settles);
        return new Trade(in.get("material").getAsString(), full,
            (LayeredBlock) BuiltInRegistries.BLOCK.get(ResourceLocation.parse(in.get("block").getAsString())),
            out.get("amount").getAsInt(), out.get("max_fullness").getAsDouble(),
            in.get("cost_on_success").getAsInt(), in.get("min_fullness").getAsDouble(), in.get("settle_layers").getAsInt());
    }

    private static JsonObject json(ServerLevel level, String namespace, String family, String name) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath(namespace, "atmosphere/" + family + "/" + name + ".json");
        try (var in = level.getServer().getResourceManager().openAsReader(id)) {
            return JsonParser.parseReader(in).getAsJsonObject();
        }
    }

    /** False, with nothing placed, while a chunk of the test area is not simulated yet. */
    static boolean ready(ServerLevel level, List<Cell> cells) {
        for (var cell : cells) if (level.getChunkSource().getChunkNow(cell.pos().getX() >> 4, cell.pos().getZ() >> 4) == null
            || !level.isPositionEntityTicking(cell.pos())
            || WeatheringFixture.amountAndCapacity(level, cell.pos().atY(ORIGIN.getY() + 3 * STEP), cell.material())[1] == 0) return false;
        return true;
    }

    static void place(ServerLevel level, List<Cell> cells) {
        for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-4, -4, -4), ORIGIN.offset(SIDE * STEP, STEP, end(cells.size()))))
            level.setBlock(pos, BEDROCK, QUIET);
        for (var cell : cells) {
            // Cobweb around the room, so only what the room itself holds can carry a layer.
            for (var pos : BlockPos.betweenClosed(cell.origin().offset(-1, -1, -1), cell.origin().offset(4, 4, 4))) level.setBlock(pos, WEB, QUIET);
            for (int i = 0; i < 64; i++) level.setBlock(cell.pos(i), cell.before()[i], QUIET);
            int capacity = WeatheringFixture.amountAndCapacity(level, cell.pos(), cell.material())[1];
            if (capacity != capacity(cell.before())) throw new IllegalStateException(cell.name() + " holds " + capacity + ", not " + capacity(cell.before()));
            if (cell.name().equals("less than one layer") && cell.start() < cell.trade().settleFrom() * capacity)
                throw new IllegalStateException("The shortage cell holds " + capacity);
            if (cell.start() > 0 && !(boolean) WeatheringFixture.call("emitPack", level, cell.pos(), cell.material(), cell.start()))
                throw new IllegalStateException("No gas accepted at " + cell.pos());
            if (cell.freeStart() > 0 && !(boolean) WeatheringFixture.call("emitPack", level, cell.pos(), cell.free(), cell.freeStart()))
                throw new IllegalStateException("No free gas accepted at " + cell.pos());
            for (int i = 0; i < cell.pigs(); i++) {
                var pig = new Pig(EntityType.PIG, level);
                pig.setNoAi(true);
                pig.setNoGravity(true);
                pig.setInvulnerable(true);
                pig.setPersistenceRequired();
                pig.setPos(cell.origin().getX() + 2.5 + i, cell.origin().getY() + 1, cell.origin().getZ() + 3.5);
                if (!level.addFreshEntity(pig)) throw new IllegalStateException("No pig");
            }
        }
    }

    /** Counts what each pig was given, on the pig itself, so the count survives a restart. An effect no longer than the one it has gives nothing. */
    static void onEffect(MobEffectEvent.Added event) {
        if (event.getEntity() instanceof Pig pig && event.getEffectInstance().is(MobEffects.GLOWING)
            && (event.getOldEffectInstance() == null || event.getOldEffectInstance().getDuration() < event.getEffectInstance().getDuration()))
            pig.getPersistentData().putInt(GLOWS, pig.getPersistentData().getInt(GLOWS) + 1);
    }

    static List<String> check(ServerLevel level, List<Cell> cells) {
        var problems = new ArrayList<String>();
        for (var cell : cells) {
            var wrong = new ArrayList<String>();
            var now = level.getBlockState(cell.pos());
            for (int i = 0; i < 64; i++) {
                var state = level.getBlockState(cell.pos(i));
                if (i != TARGET && state != cell.before()[i]) wrong.add(state + " at " + (i % 4) + "," + (i / 16) + "," + (i / 4 % 4) + " instead of " + cell.before()[i]);
            }
            if (cell.after() != null && now != cell.after()) wrong.add(now + " instead of " + cell.after());
            int gas = WeatheringFixture.amountAndCapacity(level, cell.pos(), cell.material())[0];
            if (cell.pigs() == 0) { if (gas != cell.left()) wrong.add(gas + " gas instead of " + cell.left()); }
            else pigs(level, cell, now, gas, wrong);
            int free = free(level, cell);
            if (cell.pigs() == 0 && free != cell.freeStart()) wrong.add(free + " free gas instead of " + cell.freeStart());
            if (!wrong.isEmpty()) problems.add(cell.material() + ", " + cell.name() + " from " + cell.start() + ": " + String.join("; ", wrong));
        }
        return problems;
    }

    private static int free(ServerLevel level, Cell cell) {
        return cell.free() == null ? 0 : WeatheringFixture.amountAndCapacity(level, cell.pos(), cell.free())[0];
    }

    /** Layers, gas and paid effects always add up, and the pigs glow until the gas is too thin. */
    private static void pigs(ServerLevel level, Cell cell, BlockState now, int gas, List<String> wrong) {
        var pigs = level.getEntitiesOfClass(Pig.class, new net.minecraft.world.phys.AABB(cell.origin()).expandTowards(3, 3, 3));
        int glows = pigs.stream().mapToInt(pig -> pig.getPersistentData().getInt(GLOWS)).sum();
        int free = free(level, cell), before = cell.start() + cell.freeStart() + worth(cell, cell.before()[TARGET]), after = gas + free + worth(cell, now) + glows * cell.glow().cost();
        if (pigs.size() != cell.pigs()) wrong.add(pigs.size() + " pigs instead of " + cell.pigs());
        if (before != after) wrong.add("began with " + before + ", now " + gas + " gas, " + free + " free, " + now + " and " + glows + " paid effects");
        var room = cell.before().clone();
        room[TARGET] = now;
        if (Math.max(gas, free) >= cell.glow().threshold() * capacity(room)) wrong.add(gas + " gas and " + free + " free gas still to use");
        boolean least = glows >= cell.pigs() * 2, open = cell.after() == null;
        if (cell.start() < cell.glow().threshold() * capacity(room) && cell.after() == WEB ? glows != 0 : !least && !(open && !now.isAir()))
            wrong.add(glows + " effects");
    }

    private static int worth(Cell cell, BlockState state) {
        return state.is(cell.trade().layer()) ? state.getValue(LayeredBlock.LAYERS) * cell.trade().units() : 0;
    }

    private LayerExchangeFixture() { }
}
