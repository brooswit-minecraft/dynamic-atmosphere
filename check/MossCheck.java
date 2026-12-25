package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Throwaway server check, copied into a build by check/instrument.py. Never part of a release. */
final class MossCheck {
    static final String MODE = System.getProperty("mosscheck", "");
    static final int COST = 33, SIDE = 20, LEVELS = 5, BASE_Y = 16; // cell coordinates; block y 64
    static final int CHUNKS = SIDE / 2 + 1;
    static final Path STATE = Path.of("mosscheck.json");
    static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    static final class Cell {
        String kind, name;
        boolean smoke;
        AtmosphereGrid.CellKey<ResourceKey<Level>> key;
        final List<BlockPos> blocks = new ArrayList<>();
        final List<BlockState> before = new ArrayList<>(), last = new ArrayList<>();
        final List<Block> expected = new ArrayList<>(); // null: must never change
        int start, amount, changes, firstChange = -1;
    }
    static final List<Cell> cells = new ArrayList<>();
    static final List<String> problems = new ArrayList<>();
    static final Map<String, int[]> tally = new TreeMap<>();
    static int ticks, stage, started;
    static long debited, lost;

    static void fail(String text) { problems.add(text); if (problems.size() <= 40) say("PROBLEM " + text); }
    static void say(String text) { System.out.println("MOSSCHECK " + text); }

    static void tick(ForgeAtmospherePrototype p, MinecraftServer server) {
        if (MODE.isEmpty()) return;
        try { step(p, server); } catch (Throwable t) {
            t.printStackTrace();
            say("RESULT CRASH " + t);
            server.halt(false);
            stage = 99;
        }
    }

    private static void step(ForgeAtmospherePrototype p, MinecraftServer server) throws Exception {
        var level = server.overworld();
        runtime = p;
        ticks++;
        if (stage == 0) {
            for (int x = 0; x < CHUNKS; x++) for (int z = 0; z < CHUNKS; z++) level.setChunkForced(x, z, true);
            stage = 1;
        } else if (stage == 1) {
            for (int x = 0; x < CHUNKS; x++) for (int z = 0; z < CHUNKS; z++)
                if (level.getChunkSource().getChunkNow(x, z) == null || !p.mosscheckReady(level, x, z)) return;
            if (MODE.equals("verify")) load(level); else {
                if (ticks < 100) return;
                build(p, level);
            }
            started = ticks;
            stage = 2;
            say("STARTED mode=" + MODE + " cells=" + cells.size());
        } else if (stage == 2) {
            watch(p, level);
            int elapsed = ticks - started, limit = MODE.equals("matrix") ? 900 : MODE.equals("verify") ? 400 : 48000;
            if (MODE.startsWith("rate")) {
                if (elapsed == 1) server.tickRateManager().requestGameToSprint(limit);
                if (elapsed % 6000 == 0) rate(elapsed);
            }
            if (elapsed < limit) return;
            finish();
            if (MODE.equals("matrix")) save();
            say("RESULT " + (problems.isEmpty() ? "PASS" : "FAIL " + problems.size()));
            stage = 3;
            server.saveEverything(false, true, true);
            server.halt(false);
        }
    }

    // ---- setup
    static Map<Block, Block> pairs(MinecraftServer server, String rule) throws Exception {
        var id = ResourceLocation.parse("dynamicatmosphere:atmosphere/atmosphere_to_block/" + rule + ".json");
        JsonObject json;
        try (var in = server.getResourceManager().getResourceOrThrow(id).openAsReader()) { json = JsonParser.parseReader(in).getAsJsonObject(); }
        var all = new ArrayList<JsonObject>();
        all.add(json);
        json.getAsJsonArray("also_convert").forEach(e -> all.add(e.getAsJsonObject()));
        var found = new LinkedHashMap<Block, Block>();
        for (var pair : all) {
            var from = ResourceLocation.parse(pair.get("replace").getAsString());
            var to = ResourceLocation.parse(pair.get("block").getAsString());
            if (!BuiltInRegistries.BLOCK.containsKey(from) || !BuiltInRegistries.BLOCK.containsKey(to)) { say("ABSENT " + from + " -> " + to); continue; }
            found.put(BuiltInRegistries.BLOCK.get(from), BuiltInRegistries.BLOCK.get(to));
        }
        say("RULE " + rule + " chance=" + json.get("chance_per_check") + " interval=" + json.get("check_interval_ticks") + " cost=" + json.get("cost_on_success") + " min=" + json.get("min_fullness"));
        say("PAIRS " + rule + " " + found.size());
        return found;
    }

    static Cell add(String kind, boolean smoke, String name) {
        int n = cells.size();
        if (n >= SIDE * SIDE * LEVELS) throw new IllegalStateException("too many cells");
        var c = new Cell();
        c.kind = kind; c.smoke = smoke; c.name = name;
        c.key = new AtmosphereGrid.CellKey<>(Level.OVERWORLD, 2 * (n % SIDE) + 1, BASE_Y + 2 * (n / (SIDE * SIDE)) + 1, 2 * (n / SIDE % SIDE) + 1);
        cells.add(c);
        return c;
    }
    static BlockPos at(Cell c, int x, int y, int z) { return new BlockPos(c.key.x() * 4 + x, c.key.y() * 4 + y, c.key.z() * 4 + z); }
    static void put(ServerLevel level, Cell c, BlockPos pos, BlockState state, Block expected) {
        level.setBlock(pos, state, QUIET);
        c.blocks.add(pos); c.before.add(state); c.last.add(state); c.expected.add(expected);
    }
    /** Ceiling layers hang from the bedrock above, everything else stands on the bedrock below. */
    static int height(BlockState state) { return state.toString().contains("anchor=ceiling") ? 3 : 0; }

    static void build(ForgeAtmospherePrototype p, ServerLevel level) throws Exception {
        var bedrock = Blocks.BEDROCK.defaultBlockState();
        int size = SIDE * 8 + 4;
        for (var pos : BlockPos.betweenClosed(0, BASE_Y * 4, 0, size - 1, (BASE_Y + 2 * LEVELS + 1) * 4 - 1, size - 1)) level.setBlock(pos, bedrock, QUIET);
        var moss = pairs(level.getServer(), "vapor_moss");
        var crack = pairs(level.getServer(), "smoke_cracks");
        boolean rate = MODE.startsWith("rate");
        for (boolean smoke : new boolean[] {false, true}) {
            var own = smoke ? crack : moss;
            var other = smoke ? moss : crack;
            if (rate) { // one block per cell for half of them, a floor of sixteen for the rest
                for (int i = 0; i < 900; i++) {
                    var entry = new ArrayList<>(own.entrySet()).get(i % own.size());
                    var c = open(level, add(i < 700 ? "one" : "sixteen", smoke, name(entry.getKey())));
                    if (i < 700) put(level, c, at(c, 1, 0, 1), entry.getKey().defaultBlockState(), entry.getValue());
                    else for (int k = 0; k < 16; k++) put(level, c, at(c, k % 4, 0, k / 4), entry.getKey().defaultBlockState(), entry.getValue());
                }
                continue;
            }
            for (var e : own.entrySet()) for (var state : e.getKey().getStateDefinition().getPossibleStates()) {
                var c = open(level, add("state", smoke, name(e.getKey())));
                put(level, c, at(c, 1, height(state), 1), state, e.getValue());
            }
            for (var e : own.entrySet()) {
                var from = e.getKey().defaultBlockState();
                var c = open(level, add("no-material", smoke, name(e.getKey())));
                put(level, c, at(c, 1, 0, 1), from, null);
                c = open(level, add("too-thin", smoke, name(e.getKey())));
                put(level, c, at(c, 1, 0, 1), from, null);
                c = add("too-little", smoke, name(e.getKey())); // at most eight open blocks: thick, yet under one cost
                for (int k = 0; k < 8; k++) level.setBlock(at(c, k % 3, 0, k / 3), Blocks.AIR.defaultBlockState(), QUIET);
                put(level, c, at(c, 1, 0, 1), from, null);
                c = open(level, add("enclosed", smoke, name(e.getKey())));
                put(level, c, at(c, 1, 1, 1), from, null);
                for (var face : net.minecraft.core.Direction.values()) level.setBlock(at(c, 1, 1, 1).relative(face), bedrock, QUIET);
                c = open(level, add("already", smoke, name(e.getValue())));
                put(level, c, at(c, 1, 0, 1), e.getValue().withPropertiesOf(from), null);
                c = open(level, add("sixteen", smoke, name(e.getKey())));
                for (int k = 0; k < 16; k++) put(level, c, at(c, k % 4, 0, k / 4), from, e.getValue());
                for (int turn = 0; turn < 2; turn++) for (int k = 0; k < 16; k++) { // connect walls as a placed row would
                    var settled = Block.updateFromNeighbourShapes(level.getBlockState(c.blocks.get(k)), level, c.blocks.get(k));
                    level.setBlock(c.blocks.get(k), settled, QUIET);
                    c.before.set(k, settled); c.last.set(k, settled);
                }
            }
            var foreign = new LinkedHashSet<>(other.keySet());
            foreign.removeAll(own.keySet());
            foreign.addAll(List.of(Blocks.STONE, Blocks.CHISELED_STONE_BRICKS, Blocks.INFESTED_STONE_BRICKS, Blocks.DEEPSLATE, Blocks.RED_NETHER_BRICKS, Blocks.POLISHED_BLACKSTONE));
            for (var block : foreign) {
                var c = open(level, add("other-block", smoke, name(block)));
                put(level, c, at(c, 1, 0, 1), block.defaultBlockState(), null);
            }
        }
        for (var c : cells) {
            int capacity = p.mosscheckCapacity(level, c.key, c.smoke);
            double threshold = c.smoke ? 0.25 : 0.5;
            c.start = switch (c.kind) {
                case "no-material" -> 0;
                case "too-thin" -> (int) Math.ceil(capacity * threshold) - 1;
                case "too-little" -> 32;
                default -> capacity;
            };
            if (c.kind.equals("too-little") && (capacity > 64 || 32.0 / capacity < threshold)) throw new IllegalStateException("bad control " + capacity);
            if (c.kind.equals("too-thin") && c.start < COST) throw new IllegalStateException("bad control");
            if (capacity < 1) throw new IllegalStateException("no room for " + c.kind + " " + c.before);
            c.amount = c.start;
            if (c.start > 0) p.mosscheckGrid(c.smoke).set(c.key, c.start, p.mosscheckTick(), capacity);
        }
    }
    static Cell open(ServerLevel level, Cell c) {
        for (int i = 0; i < 64; i++) level.setBlock(at(c, i % 4, i / 16, i / 4 % 4), Blocks.AIR.defaultBlockState(), QUIET);
        return c;
    }
    static String name(Block block) { return BuiltInRegistries.BLOCK.getKey(block).toString(); }

    // ---- every tick: the blocks and the material must always agree
    static void watch(ForgeAtmospherePrototype p, ServerLevel level) {
        boolean condensing = MODE.equals("rate-shipped");
        for (var c : cells) {
            var cell = p.mosscheckGrid(c.smoke).get(c.key);
            int now = cell == null ? 0 : cell.amount(), changed = 0;
            for (int i = 0; i < c.blocks.size(); i++) {
                var state = level.getBlockState(c.blocks.get(i));
                var old = c.last.get(i);
                if (state == old) continue;
                c.last.set(i, state);
                if (state.getBlock() == old.getBlock()) { count("settled by the world itself", c.kind); continue; }
                changed++;
                var to = c.expected.get(i);
                if (to == null || old.getBlock() != c.before.get(i).getBlock() || state != to.withPropertiesOf(old) || !state.getValues().equals(old.getValues()))
                    fail(c.kind + " " + (c.smoke ? "smoke " : "vapor ") + old + " became " + state);
            }
            if (changed > 1 && !(MODE.equals("verify") && ticks == started + 1)) fail("two blocks for one check in " + c.kind + " " + c.name);
            int loss = c.amount - now - COST * changed;
            if (condensing && c.smoke && loss > 0) { count("smoke thinned out by itself", c.kind); lost += loss; if (loss == 20 || now == 0) loss = 0; }
            if (loss != 0 && !(condensing && !c.smoke))
                fail(c.kind + " " + c.name + ": " + changed + " changed, material " + c.amount + " -> " + now);
            if (changed > 0) { debited += condensing ? COST * changed : c.amount - now; c.changes += changed; if (c.firstChange < 0) c.firstChange = ticks - started; }
            c.amount = now;
        }
    }
    static void count(String what, String kind) { tally.computeIfAbsent(what + " / " + kind, k -> new int[1])[0]++; }

    static void rate(int elapsed) {
        for (boolean smoke : new boolean[] {false, true}) for (String kind : List.of("one", "sixteen")) {
            int n = 0, changedCells = 0, changes = 0, amount = 0;
            for (var c : cells) if (c.smoke == smoke && c.kind.equals(kind)) { n++; changes += c.changes; amount += c.amount; if (c.changes > 0) changedCells++; }
            say("RATE waiting=" + waiting() + " lost=" + lost + " " + MODE + " ticks=" + elapsed + " " + (smoke ? "smoke " : "vapor ") + kind + " cells=" + n + " cells_changed=" + changedCells
                + " blocks_changed=" + changes + " mean_material_left=" + amount / n);
        }
    }

    static ForgeAtmospherePrototype runtime;
    static String waiting() {
        try {
            var f = ForgeAtmospherePrototype.class.getDeclaredField("packRules"); f.setAccessible(true);
            var g = AtmosphereRuleRunner.class.getDeclaredField("scheduled"); g.setAccessible(true);
            int all = 0; long due = 0;
            for (var s : (List<?>) g.get(f.get(runtime))) {
                var w = s.getClass().getDeclaredField("waiting"); w.setAccessible(true);
                var i = s.getClass().getDeclaredMethod("interval"); i.setAccessible(true);
                int n = ((Map<?, ?>) w.get(s)).size(); all += n; due += 1000L * n / (int) i.invoke(s);
            }
            return all + "(wants " + due / 1000.0 + " checks a tick of 128)";
        } catch (ReflectiveOperationException e) { return e.toString(); }
    }
    static void finish() {
        int total = 0;
        say("WAITING " + waiting());
        for (var c : cells) {
            total += c.changes;
            count("cells", c.kind + (c.smoke ? " smoke" : " vapor"));
            if (MODE.startsWith("rate")) continue;
            if (MODE.equals("verify")) { if (c.changes != 0 && !c.kind.equals("sixteen")) fail("changed again after the restart: " + c.name); else if (c.changes != 0) count("went on after the restart", c.kind); continue; }
            if (c.kind.equals("state")) {
                if (c.changes != 1) fail("never changed: " + c.before.get(0));
                if (c.start - c.amount != COST) fail("cost was " + (c.start - c.amount) + " for " + c.before.get(0));
            } else if (c.kind.equals("sixteen")) {
                if (c.changes < 2 || c.start - c.amount != COST * c.changes) fail("sixteen: " + c.changes + " changes for " + (c.start - c.amount));
                count("changes in sixteen " + c.changes, "");
            } else if (c.changes != 0 || c.amount != c.start) fail("control " + c.kind + " " + c.name + " changed");
        }
        for (var e : tally.entrySet()) say("COUNT " + e.getKey() + " = " + e.getValue()[0]);
        say("TOTAL changes=" + total + " debited=" + debited + " expected=" + total * COST);
    }

    // ---- saved world
    static void save() throws Exception {
        var out = new JsonArray();
        for (var c : cells) {
            var o = new JsonObject();
            o.addProperty("kind", c.kind); o.addProperty("name", c.name); o.addProperty("smoke", c.smoke); o.addProperty("amount", c.amount);
            var k = new JsonArray(); k.add(c.key.x()); k.add(c.key.y()); k.add(c.key.z()); o.add("key", k);
            var b = new JsonArray();
            for (int i = 0; i < c.blocks.size(); i++) { var s = new JsonArray(); s.add(c.blocks.get(i).asLong()); s.add(BlockStateParser.serialize(c.last.get(i)));
                var to = c.expected.get(i);
                s.add(c.kind.equals("sixteen") && to != null && c.last.get(i).getBlock() != to ? name(to) : ""); b.add(s); }
            o.add("blocks", b);
            out.add(o);
        }
        Files.writeString(STATE, out.toString());
    }
    static void load(ServerLevel level) throws Exception {
        int same = 0;
        for (var element : JsonParser.parseString(Files.readString(STATE)).getAsJsonArray()) {
            var o = element.getAsJsonObject();
            var c = new Cell();
            c.kind = o.get("kind").getAsString(); c.name = o.get("name").getAsString(); c.smoke = o.get("smoke").getAsBoolean();
            c.start = c.amount = o.get("amount").getAsInt();
            var k = o.getAsJsonArray("key");
            c.key = new AtmosphereGrid.CellKey<>(Level.OVERWORLD, k.get(0).getAsInt(), k.get(1).getAsInt(), k.get(2).getAsInt());
            for (var e : o.getAsJsonArray("blocks")) {
                var pos = BlockPos.of(e.getAsJsonArray().get(0).getAsLong());
                var state = level.getBlockState(pos);
                var saved = BlockStateParser.parseForBlock(level.holderLookup(net.minecraft.core.registries.Registries.BLOCK), e.getAsJsonArray().get(1).getAsString(), false).blockState();
                var to = e.getAsJsonArray().get(2).getAsString();
                // rows with blocks left may go on before this first look; watch() then demands the payment
                if (state == saved) same++; else if (to.isEmpty()) fail("saved " + e + " loaded as " + state); else count("went on while loading", c.kind);
                c.blocks.add(pos); c.before.add(saved); c.last.add(saved); c.expected.add(to.isEmpty() ? null : BuiltInRegistries.BLOCK.get(ResourceLocation.parse(to)));
            }
            cells.add(c);
        }
        say("LOADED blocks_equal=" + same);
    }
}
