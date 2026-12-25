package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.*;
import io.github.brooswitminecraft.layeredslopes.Anchor;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import java.nio.file.*;
import java.util.*;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;

/** Throwaway server check, copied into a build by check/instrument.py. Never part of a release. */
final class DustCheck {
    static final String MODE = System.getProperty("dustcheck", "");
    static final int COST = 41, LAYER_COST = 32, CAP = 4, SIDE = 20, LEVELS = 5, BASE_Y = 16;
    static final int CHUNKS = SIDE / 2 + 1;
    static final Path STATE = Path.of("dustcheck.json");
    static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    static final class Cell {
        String kind, name;
        AtmosphereGrid.CellKey<ResourceKey<Level>> key;
        BlockState[] last = new BlockState[64];
        boolean wet, still;             // still: nothing at all may change
        int steps = -1;                 // exact number of changes wanted, -1: free
        double fill = 1, vapor;
        int start, amount, changes, vaporAmount;
    }
    static final List<Cell> cells = new ArrayList<>();
    static final List<String> problems = new ArrayList<>();
    static final Map<String, int[]> tally = new TreeMap<>();
    static Map<Block, Block> cover, mud, smooth;
    static Block dirtLayer;
    static int ticks, stage, started;
    static long debited, expected;

    static final java.util.Set<String> seen = new java.util.HashSet<>();
    static void fail(String text) { problems.add(text); if (seen.add(text.replaceAll("[0-9]+", "N")) && seen.size() <= 80) say("PROBLEM " + text); }
    static void say(String text) { System.out.println("DUSTCHECK " + text); }
    static void count(String what) { tally.computeIfAbsent(what, k -> new int[1])[0]++; }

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
        ticks++;
        if (stage == 0) {
            for (int x = 0; x < CHUNKS; x++) for (int z = 0; z < CHUNKS; z++) level.setChunkForced(x, z, true);
            stage = 1;
        } else if (stage == 1) {
            for (int x = 0; x < CHUNKS; x++) for (int z = 0; z < CHUNKS; z++)
                if (level.getChunkSource().getChunkNow(x, z) == null || !p.dustcheckReady(level, x, z)) return;
            cover = pairs(server, "dust_covers_grass"); mud = pairs(server, "dust_mud"); smooth = pairs(server, "dust_smooths_stone");
            dirtLayer = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("dynamicterrain:layered_dirt"));
            if (!(dirtLayer instanceof LayeredBlock)) throw new IllegalStateException("no dirt layers");
            if (MODE.equals("verify")) load(p, level); else {
                if (ticks < 100) return;
                build(p, level);
            }
            started = ticks;
            stage = 2;
            say("STARTED mode=" + MODE + " cells=" + cells.size());
        } else if (stage == 2) {
            int elapsed = ticks - started, limit = MODE.equals("rate") ? 48000 : MODE.equals("verify") ? 300 : 900;
            if (MODE.equals("rate") && elapsed == 1) server.tickRateManager().requestGameToSprint(limit);
            watch(p, level);
            if (MODE.equals("rate") && elapsed % 12000 == 0) rate(elapsed);
            if (elapsed < limit) return;
            finish(p, level);
            if (!MODE.equals("verify")) save();
            say("RESULT " + (problems.isEmpty() ? "PASS" : "FAIL " + problems.size()));
            stage = 3;
            server.saveEverything(false, true, true);
            server.halt(false);
        }
    }

    // ---- setup
    static Map<Block, Block> pairs(MinecraftServer server, String rule) throws Exception {
        JsonObject json = null; // the shipped file, below any override of this check
        for (var resource : server.getResourceManager().getResourceStack(ResourceLocation.parse("dynamicatmosphere:atmosphere/atmosphere_to_block/" + rule + ".json")))
            try (var in = resource.openAsReader()) { var o = JsonParser.parseReader(in).getAsJsonObject(); if (o.has("block")) { json = o; break; } }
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
        say("PAIRS " + rule + " " + found.size() + " cost=" + json.get("cost_on_success"));
        return found;
    }

    static Cell add(ServerLevel level, String kind, String name) {
        int n = cells.size();
        if (n >= SIDE * SIDE * LEVELS) throw new IllegalStateException("too many cells");
        var c = new Cell();
        c.kind = kind; c.name = name;
        c.key = new AtmosphereGrid.CellKey<>(Level.OVERWORLD, 2 * (n % SIDE) + 1, BASE_Y + 2 * (n / (SIDE * SIDE)) + 1, 2 * (n / SIDE % SIDE) + 1);
        cells.add(c);
        for (int i = 0; i < 64; i++) level.setBlock(at(c, i), Blocks.AIR.defaultBlockState(), QUIET);
        return c;
    }
    static BlockPos at(Cell c, int x, int y, int z) { return new BlockPos(c.key.x() * 4 + x, c.key.y() * 4 + y, c.key.z() * 4 + z); }
    static BlockPos at(Cell c, int i) { return at(c, i % 4, i / 16, i / 4 % 4); }
    static void set(ServerLevel level, BlockPos pos, BlockState state) { level.setBlock(pos, state, QUIET); }
    static int height(BlockState state) { return state.toString().contains("anchor=ceiling") ? 3 : 0; }
    static String name(Block block) { return BuiltInRegistries.BLOCK.getKey(block).toString(); }
    static void wall(ServerLevel level, BlockPos pos) { for (var face : Direction.values()) set(level, pos.relative(face), Blocks.BEDROCK.defaultBlockState()); }
    static BlockState wetSlab() { return Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true); }

    static void build(ForgeAtmospherePrototype p, ServerLevel level) throws Exception {
        int size = SIDE * 8 + 4;
        for (var pos : BlockPos.betweenClosed(0, BASE_Y * 4, 0, size - 1, (BASE_Y + 2 * LEVELS + 1) * 4 - 1, size - 1)) set(level, pos, Blocks.BEDROCK.defaultBlockState());
        switch (MODE) {
            case "convert" -> convert(level);
            case "settle" -> settle(level);
            default -> {
                for (int i = 0; i < 1200; i++) {
                    var ground = List.of(Blocks.GRASS_BLOCK, Blocks.STONE, Blocks.SANDSTONE, Blocks.OAK_PLANKS).get(i % 4);
                    var c = add(level, "rate", name(ground));
                    c.wet = i % 8 >= 4;
                    c.vapor = c.wet ? 1 : 0;
                    for (int k = 0; k < 16; k++) set(level, at(c, k), ground.defaultBlockState());
                }
            }
        }
        for (var c : cells) {
            int capacity = p.dustcheckCapacity(level, c.key, true), room = p.dustcheckCapacity(level, c.key, false);
            if (capacity < 1) throw new IllegalStateException("no room for " + c.kind);
            c.amount = c.start = switch (c.kind) {
                case "too-thin" -> (int) Math.ceil(capacity * c.fill) - 1;
                case "too-little" -> 40;
                default -> (int) (capacity * c.fill);
            };
            if (c.kind.equals("too-little") && (capacity > 56 || 40.0 / capacity < 0.72)) throw new IllegalStateException("bad control " + capacity);
            if (c.start > 0) p.dustcheckGrid(true).set(c.key, c.start, p.dustcheckTick(), capacity);
            c.vaporAmount = c.kind.equals("vapor-edge") ? (int) Math.ceil(room * 0.5) - 1 : (int) Math.ceil(room * c.vapor);
            if (c.vaporAmount > 0) p.dustcheckGrid(false).set(c.key, c.vaporAmount, p.dustcheckTick(), room);
            for (int i = 0; i < 64; i++) c.last[i] = level.getBlockState(at(c, i));
        }
    }

    /** How many times a lone block goes on changing in a dry or wet place. */
    static int chain(Block block, boolean wet) {
        int steps = 0;
        for (Block next = block; next != null; steps++) {
            block = next;
            next = wet && mud.containsKey(block) ? mud.get(block) : smooth.containsKey(block) ? smooth.get(block) : wet ? null : cover.get(block);
        }
        return steps - 1;
    }

    static void convert(ServerLevel level) {
        var inputs = new LinkedHashSet<Block>(cover.keySet());
        inputs.addAll(mud.keySet());
        inputs.addAll(smooth.keySet());
        for (var block : inputs) {
            for (var state : block.getStateDefinition().getPossibleStates()) {
                var c = add(level, "dry", name(block));
                set(level, at(c, 1, height(state), 1), state);
                c.steps = chain(block, false);
            }
            for (var state : mud.containsKey(block) ? block.getStateDefinition().getPossibleStates() : List.of(block.defaultBlockState())) {
                var c = add(level, "thick-vapor", name(block));
                set(level, at(c, 1, height(state), 1), state);
                c.wet = true; c.vapor = 0.5; c.steps = chain(block, true);
            }
            var from = block.defaultBlockState();
            var c = add(level, "vapor-edge", name(block));
            set(level, at(c, 1, 0, 1), from);
            c.steps = chain(block, false);
            c = add(level, "waterlogged-neighbour", name(block));
            wall(level, at(c, 2, 1, 1)); set(level, at(c, 2, 1, 1), wetSlab());
            // Layered Blocks 0.7.0 lets water wash a thin layer away, so the wet place uses full ones there
            set(level, at(c, 1, 1, 1), from.hasProperty(LayeredBlock.LAYERS) ? from.setValue(LayeredBlock.LAYERS, 16) : from);
            c.wet = true; c.steps = chain(block, true);
            c = add(level, "water-below", name(block));
            wall(level, at(c, 1, 1, 1)); set(level, at(c, 1, 1, 1), Blocks.WATER.defaultBlockState()); set(level, at(c, 1, 2, 1), from);
            c.wet = true; c.steps = chain(block, true);
            c = add(level, "enclosed", name(block));
            wall(level, at(c, 1, 1, 1)); set(level, at(c, 1, 1, 1), from);
            c.still = true;
            c = add(level, "enclosed-thick-vapor", name(block));
            wall(level, at(c, 1, 1, 1)); set(level, at(c, 1, 1, 1), from);
            c.still = true; c.vapor = 1;
            c = add(level, "no-dust", name(block));
            set(level, at(c, 1, 0, 1), from);
            c.still = true; c.fill = 0;
            c = add(level, "too-thin", name(block));
            set(level, at(c, 1, 0, 1), from);
            c.still = true; c.fill = 0.72;
            c = add(level, "too-little", name(block)); // seven open blocks at most: thick, yet under one cost
            for (int i = 0; i < 64; i++) if (i / 16 != 0 || i % 16 >= 7) set(level, at(c, i), Blocks.BEDROCK.defaultBlockState());
            set(level, at(c, 1, 0, 1), from);
            c.still = true;
            c = add(level, "sixteen", name(block));
            c.still = chain(block, false) == 0;
            for (int k = 0; k < 16; k++) set(level, at(c, k), from);
            c = add(level, "wet-sixteen", name(block));
            for (int k = 0; k < 16; k++) set(level, at(c, k), from);
            c.wet = true; c.vapor = 1;
        }
        var others = new ArrayList<Block>(List.of(Blocks.OAK_PLANKS, Blocks.OAK_LOG, Blocks.CHEST, Blocks.FURNACE, Blocks.STONE_BRICKS, Blocks.COBBLESTONE,
            Blocks.STONE_STAIRS, Blocks.CUT_SANDSTONE, Blocks.CHISELED_SANDSTONE, Blocks.SANDSTONE_WALL, Blocks.GRAVEL, Blocks.SAND, Blocks.CLAY,
            Blocks.FARMLAND, Blocks.DIRT_PATH, Blocks.ROOTED_DIRT, Blocks.PODZOL, Blocks.MYCELIUM, Blocks.MOSS_BLOCK, Blocks.INFESTED_STONE, Blocks.LAVA,
            Blocks.IRON_ORE, Blocks.STONE_PRESSURE_PLATE, Blocks.STONE_BUTTON));
        for (var block : inputs) if (chain(block, true) == 1) {
            var end = (mud.containsKey(block) ? mud : smooth).get(block);
            if (!others.contains(end)) others.add(end);
        }
        for (var id : List.of("sandstone", "red_sandstone")) others.add(BuiltInRegistries.BLOCK.get(ResourceLocation.parse("dynamicterrain:layered_" + id)));
        for (boolean wet : new boolean[] {false, true}) for (var block : others) {
            var c = add(level, wet ? "other-wet" : "other-dry", name(block));
            if (block == Blocks.LAVA) for (var side : Direction.Plane.HORIZONTAL) set(level, at(c, 1, 0, 1).relative(side), Blocks.BEDROCK.defaultBlockState());
            set(level, at(c, 1, 0, 1), block.defaultBlockState());
            c.wet = wet; c.vapor = wet ? 1 : 0; c.still = true;
            if (level.getBlockEntity(at(c, 1, 0, 1)) instanceof ChestBlockEntity chest) chest.setItem(3, new ItemStack(Items.DIAMOND, 7));
        }
    }

    static void settle(ServerLevel level) {
        for (int i = 0; i < 40; i++) add(level, "floor-and-ceiling", "bedrock");
        for (var anchor : Anchor.values()) for (int layers = 1; layers <= 16; layers++) for (int i = 0; i < 4; i++) {
            var c = add(level, "stacks", anchor + " " + layers);
            var state = dirtLayer.defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor).setValue(LayeredBlock.LAYERS, layers);
            for (int k = 0; k < 16; k++) set(level, at(c, k + (anchor == Anchor.FLOOR ? 0 : 48)), state);
            // no free floor or ceiling is left on the other side, so only these stacks can take dirt
            for (int k = 0; k < 16; k++) set(level, at(c, k + (anchor == Anchor.FLOOR ? 48 : 0)), Blocks.OAK_FENCE.defaultBlockState());
            if (layers >= CAP && layers < 16) c.still = true; // dirt can start on a full block of layers
        }
        var floors = new LinkedHashMap<String, BlockState>();
        floors.put("bottom slab", Blocks.OAK_SLAB.defaultBlockState());
        floors.put("top slab", Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP));
        floors.put("stairs", Blocks.OAK_STAIRS.defaultBlockState());
        floors.put("chest", Blocks.CHEST.defaultBlockState());
        floors.put("torch", Blocks.TORCH.defaultBlockState());
        floors.put("carpet", Blocks.WHITE_CARPET.defaultBlockState());
        floors.put("glass", Blocks.GLASS.defaultBlockState());
        floors.put("leaves", Blocks.OAK_LEAVES.defaultBlockState());
        floors.put("lava", Blocks.LAVA.defaultBlockState());
        floors.put("stone", Blocks.STONE.defaultBlockState());
        floors.put("grass", Blocks.GRASS_BLOCK.defaultBlockState());
        var half = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("dynamicterrain:layered_stone")).defaultBlockState();
        floors.put("stone layers 3", half.setValue(LayeredBlock.LAYERS, 3));
        floors.put("stone layers 16", half.setValue(LayeredBlock.LAYERS, 16));
        for (var e : floors.entrySet()) for (int i = 0; i < 8; i++) {
            var c = add(level, "on " + e.getKey(), "");
            for (int k = 0; k < 16; k++) set(level, at(c, k), e.getValue());
            for (int k = 0; k < 16; k++) set(level, at(c, 48 + k), Blocks.OAK_FENCE.defaultBlockState());
            c.still = List.of("bottom slab", "stairs", "chest", "torch", "carpet", "leaves", "lava", "stone layers 3").contains(e.getKey());
        }
        for (int i = 0; i < 12; i++) {
            var c = add(level, "thick vapor", ""); c.vapor = 0.5; c.wet = true; c.still = true;
            c = add(level, "vapor-edge", "");
            c = add(level, "no-dust", ""); c.fill = 0; c.still = true;
            c = add(level, "too-thin", ""); c.fill = 0.6; c.still = true;
            c = add(level, "water in the floor", "");
            for (int k = 0; k < 16; k++) set(level, at(c, k % 4, -1, k / 4), Blocks.WATER.defaultBlockState());
            for (int k = 0; k < 16; k++) set(level, at(c, 48 + k), Blocks.OAK_FENCE.defaultBlockState());
            c.still = true;
        }
    }

    // ---- every tick: the blocks and the material must always agree
    static void watch(ForgeAtmospherePrototype p, ServerLevel level) {
        for (var c : cells) {
            var cell = p.dustcheckGrid(true).get(c.key);
            int now = cell == null ? 0 : cell.amount(), changed = 0, price = 0;
            boolean olderMud = false;
            for (int i = 0; i < 64; i++) {
                var pos = at(c, i);
                var state = level.getBlockState(pos);
                var old = c.last[i];
                if (state == old) continue;
                c.last[i] = state;
                if (state.getBlock() == old.getBlock() && !state.is(dirtLayer)) { count("settled by the world itself / " + c.kind); continue; }
                // Layered Blocks itself turns a full ceiling block into the same full floor block
                if (state.is(dirtLayer) && old.is(dirtLayer) && state.getValue(LayeredBlock.LAYERS) == 16 && old.getValue(LayeredBlock.LAYERS) == 16) { count("settled by the world itself / " + c.kind); continue; }
                if (c.kind.equals("water in the floor") && !state.is(dirtLayer)) { count("moved water / " + c.kind); continue; }
                if (c.kind.equals("water-below") && old.is(Blocks.WATER) && state.is(Blocks.MUD)) { // the older step: half the dust, water to mud
                    olderMud = true;
                    count("older water to mud step / " + c.kind);
                    continue;
                }
                changed++;
                if (state.is(dirtLayer) && (old.isAir() || old.is(dirtLayer))) { price += LAYER_COST; layer(level, c, pos, old, state); }
                else { price += COST; conversion(c, old, state); }
            }
            if (c.kind.equals("water in the floor")) { // the older water to mud step spends dust here too
                if (changed > 0) fail("dirt settled on water");
                c.amount = now;
                continue;
            }
            if (olderMud) {
                int spent = c.amount - now - price;
                if (spent != (c.amount + 1) / 2 && spent != (c.amount - price + 1) / 2) fail("older mud step took " + spent + " of " + c.amount);
                price += spent;
                if (c.changes + changed == 0) { c.wet = false; c.steps = chain(BuiltInRegistries.BLOCK.get(ResourceLocation.parse(c.name)), false); }
            }
            boolean free = MODE.equals("rate"); // several shipped rules may each act on one tick there
            if (changed > 1 && !free) fail("two changes for one check in " + c.kind + " " + c.name);
            if (c.amount - now != price) fail(c.kind + " " + c.name + ": " + changed + " changed for " + price + ", dust " + c.amount + " -> " + now);
            if (c.still && changed > 0) fail("control changed: " + c.kind + " " + c.name);
            if (c.vaporAmount > 0 && !MODE.equals("verify")) {
                var vapor = p.dustcheckGrid(false).get(c.key);
                if (vapor == null || vapor.amount() != c.vaporAmount) { fail("vapor moved in " + c.kind + " to " + (vapor == null ? 0 : vapor.amount())); c.vaporAmount = vapor == null ? 0 : vapor.amount(); }
            }
            debited += c.amount - now; expected += price; c.changes += changed; c.amount = now;
            if (free && ticks % 100 == 0) { // keep the air dusty, as a busy workshop would
                int capacity = p.dustcheckCapacity(level, c.key, true);
                p.dustcheckGrid(true).set(c.key, c.amount = capacity, p.dustcheckTick(), capacity);
            }
        }
    }
    static void conversion(Cell c, BlockState old, BlockState state) {
        var from = old.getBlock();
        boolean ok = state.is(smooth.getOrDefault(from, Blocks.AIR)) || state.is((c.wet ? mud : cover).getOrDefault(from, Blocks.AIR));
        for (var property : state.getProperties()) ok &= old.hasProperty(property) && old.getValue(property).equals(state.getValue(property));
        if (!ok) fail(c.kind + ": " + old + " became " + state);
        count("change / " + name(from) + " -> " + name(state.getBlock()));
    }
    static void layer(ServerLevel level, Cell c, BlockPos pos, BlockState old, BlockState state) {
        var anchor = state.getValue(LayeredBlock.ANCHOR);
        int layers = state.getValue(LayeredBlock.LAYERS);
        boolean ok = old.isAir() ? layers == 1 : old.getValue(LayeredBlock.ANCHOR) == anchor && layers == old.getValue(LayeredBlock.LAYERS) + 1 && layers <= CAP;
        if (old.isAir()) {
            var held = level.getBlockState(anchor == Anchor.FLOOR ? pos.below() : pos.above());
            ok &= held.getFluidState().isEmpty() && held.isSolidRender(level, pos) || held.is(Blocks.GLASS) || held.is(Blocks.OAK_SLAB) && held.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.TOP
                || held.getBlock() instanceof LayeredBlock && held.getValue(LayeredBlock.LAYERS) == 16;
        }
        if (!ok || c.wet) fail(c.kind + ": " + old + " became " + state + " at " + pos);
        count("layer / " + c.kind + " " + c.name + " " + anchor + " " + layers);
    }

    static void rate(int elapsed) {
        for (boolean wet : new boolean[] {false, true}) for (var ground : List.of(Blocks.GRASS_BLOCK, Blocks.STONE, Blocks.SANDSTONE, Blocks.OAK_PLANKS)) {
            int n = 0, changes = 0;
            for (var c : cells) if (c.wet == wet && c.name.equals(name(ground))) { n++; changes += c.changes; }
            say("RATE ticks=" + elapsed + (wet ? " wet " : " dry ") + name(ground) + " cells=" + n + " changes=" + changes);
        }
    }

    static void finish(ForgeAtmospherePrototype p, ServerLevel level) {
        int total = 0;
        for (var c : cells) {
            total += c.changes;
            count("cells / " + c.kind);
            if (MODE.equals("verify")) { if (c.steps >= 0 && c.changes != 0) fail("changed again after the restart: " + c.kind + " " + c.name); }
            else if (c.steps >= 0 && c.changes != c.steps) fail(c.kind + " " + c.name + ": " + c.changes + " changes, wanted " + c.steps);
            if (!MODE.equals("verify") && !MODE.equals("rate") && !c.still && c.steps < 0 && c.changes < 1) fail("nothing happened in " + c.kind + " " + c.name);
            for (int i = 0; i < 64; i++) if (c.name.equals("minecraft:chest") && c.last[i].is(Blocks.CHEST)
                && !(level.getBlockEntity(at(c, i)) instanceof ChestBlockEntity chest && chest.getItem(3).getCount() == 7)) fail("chest lost its content");
        }
        for (var e : tally.entrySet()) say("COUNT " + e.getKey() + " = " + e.getValue()[0]);
        say("TOTAL changes=" + total + " debited=" + debited + " expected=" + expected);
    }

    // ---- saved world
    static void save() throws Exception {
        var out = new JsonArray();
        for (var c : cells) {
            var o = new JsonObject();
            o.addProperty("kind", c.kind); o.addProperty("name", c.name); o.addProperty("wet", c.wet); o.addProperty("still", c.still);
            o.addProperty("steps", c.steps); o.addProperty("amount", c.amount);
            var k = new JsonArray(); k.add(c.key.x()); k.add(c.key.y()); k.add(c.key.z()); o.add("key", k);
            var b = new JsonArray();
            for (var state : c.last) b.add(BlockStateParser.serialize(state));
            o.add("blocks", b);
            out.add(o);
        }
        Files.writeString(STATE, out.toString());
    }
    static void load(ForgeAtmospherePrototype p, ServerLevel level) throws Exception {
        int same = 0, later = 0;
        for (var element : JsonParser.parseString(Files.readString(STATE)).getAsJsonArray()) {
            var o = element.getAsJsonObject();
            var c = new Cell();
            c.kind = o.get("kind").getAsString(); c.name = o.get("name").getAsString(); c.wet = o.get("wet").getAsBoolean();
            c.still = o.get("still").getAsBoolean(); c.steps = o.get("steps").getAsInt(); c.start = c.amount = o.get("amount").getAsInt();
            var k = o.getAsJsonArray("key");
            c.key = new AtmosphereGrid.CellKey<>(Level.OVERWORLD, k.get(0).getAsInt(), k.get(1).getAsInt(), k.get(2).getAsInt());
            var blocks = o.getAsJsonArray("blocks");
            for (int i = 0; i < 64; i++) {
                c.last[i] = BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK), blocks.get(i).getAsString(), false).blockState();
                if (level.getBlockState(at(c, i)) == c.last[i]) same++; else later++; // watch() then demands the payment
            }
            cells.add(c);
        }
        say("LOADED blocks_equal=" + same + " changed_before_the_first_look=" + later);
    }
}
