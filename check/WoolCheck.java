package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** Throwaway server check, copied into a build by check/instrument.py. Never part of a release. Runs in two boots of one world. */
final class WoolCheck {
    static final int BOOT = Integer.getInteger("woolcheck", 0);
    static final int SIDE = 18, BASE_Y = 60, CHUNKS = SIDE / 2 + 1, PAID = 100, RUN = 1500;
    static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    static final DyeColor[] DYES = DyeColor.values();

    /** Wool or a sheep that begins as {@code from} beside {@code gas}, which leads to {@code to} at {@code cost} per link. */
    static final class Case {
        String name, gas; DyeColor from, to, last; int cost, steps, amount = PAID; boolean sheep;
        AtmosphereGrid.CellKey<ResourceKey<Level>> key;
        BlockPos wool() { return at(key, 1, 1, 1); }
    }
    static final List<Case> cases = new ArrayList<>();
    static final Map<String, AtmosphereGrid.CellKey<ResourceKey<Level>>> still = new LinkedHashMap<>();
    static int problems, ticks, stage, started, n;
    static final Set<String> seen = new HashSet<>();
    static final Map<String, Sheep> flock = new HashMap<>();
    static volatile boolean reloaded;

    static void say(String text) { System.out.println("WOOLCHECK " + text); }
    static void fail(String text) { problems++; if (seen.add(text) && seen.size() < 120) say("PROBLEM " + text); }
    static void want(boolean ok, String text) { if (!ok) fail(text); }

    static void tick(ForgeAtmospherePrototype p, MinecraftServer server) {
        if (BOOT == 0) return;
        try { step(p, server); } catch (Throwable t) {
            t.printStackTrace();
            say("RESULT CRASH " + t);
            server.halt(false);
            stage = 99;
        }
    }

    private static void step(ForgeAtmospherePrototype p, MinecraftServer server) {
        var level = server.overworld();
        ticks++;
        if (stage == 0) {
            plan();
            for (int x = 0; x < CHUNKS; x++) for (int z = 0; z < CHUNKS; z++) level.setChunkForced(x, z, true);
            stage = 1;
        } else if (stage == 1) {
            for (int x = 0; x < CHUNKS; x++) for (int z = 0; z < CHUNKS; z++)
                if (level.getChunkSource().getChunkNow(x, z) == null || !p.checkReady(level, x, z) || !level.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(x, z))) return;
            if (BOOT == 1) build(p, level); else resume(p, level);
            started = ticks;
            stage = 2;
            say("STARTED boot=" + BOOT + " cases=" + cases.size());
            server.tickRateManager().requestGameToSprint(3 * RUN);
        } else if (stage == 2) {
            watch(p, level);
            int age = ticks - started;
            if (age == RUN / 2) server.reloadResources(server.getPackRepository().getSelectedIds()).thenRun(() -> reloaded = true);
            if (age < RUN) return;
            want(reloaded, "no reload");
            if (BOOT == 1) { arrived(p, level); byHand(p, level); limit(p, level); } else restored(p, level);
            say("RESULT " + (problems == 0 ? "PASS" : "FAIL " + problems));
            stage = 3;
            server.halt(false);
        }
    }

    static BlockPos at(AtmosphereGrid.CellKey<ResourceKey<Level>> key, int x, int y, int z) { return new BlockPos(key.x() * 4 + x, key.y() * 4 + y, key.z() * 4 + z); }
    static AtmosphereGrid.CellKey<ResourceKey<Level>> cell() {
        if (n >= SIDE * SIDE) throw new IllegalStateException("too many cells");
        return new AtmosphereGrid.CellKey<>(Level.OVERWORLD, 2 * (n % SIDE) + 1, BASE_Y + 1, 2 * (n++ / SIDE) + 1);
    }
    static Block wool(DyeColor color) { return BuiltInRegistries.BLOCK.get(ResourceLocation.withDefaultNamespace(color.getName() + "_wool")); }

    static void add(String gas, DyeColor from, DyeColor to, int cost, boolean sheep) {
        var c = new Case();
        c.gas = gas; c.from = c.last = from; c.to = to; c.cost = cost; c.sheep = sheep; c.key = cell();
        c.name = (sheep ? "sheep " : "wool ") + from.getName() + " with " + gas;
        cases.add(c);
    }

    /** The same list in both boots. */
    static void plan() {
        for (var from : DYES) for (var to : DYES) if (from != to) add(to.getName() + "_essence", from, to, 2, false);
        for (int i = 0; i < 16; i++) add(DYES[(i + 7) % 16].getName() + "_essence", DYES[i], DYES[(i + 7) % 16], 2, true);
        for (boolean sheep : new boolean[] {false, true}) {
            add("smoke", DyeColor.WHITE, DyeColor.BLACK, 4, sheep);
            add("slime", DyeColor.WHITE, DyeColor.GREEN, 4, sheep);
            add("glow_gas", DyeColor.BLUE, DyeColor.YELLOW, 4, sheep);
        }
        for (var name : List.of("vapor with wool it never recolored", "vapor with a sheep it never recolored", "red with red wool",
            "red with a red sheep", "red with carpet and concrete", "red with wool in the next cell", "hand"))
            still.put(name, cell());
    }

    static void room(ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
        for (int x = 0; x < 4; x++) for (int y = 0; y < 4; y++) for (int z = 0; z < 4; z++)
            level.setBlock(at(key, x, y, z), (y == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState(), QUIET);
    }
    static Sheep sheep(ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key, DyeColor color, String name) {
        var sheep = EntityType.SHEEP.create(level);
        sheep.setNoAi(true);
        sheep.setPersistenceRequired();
        sheep.setColor(color);
        sheep.addTag(name.replace(' ', '_'));
        var pos = at(key, 2, 1, 2);
        sheep.moveTo(pos.getX(), pos.getY(), pos.getZ());
        want(level.addFreshEntity(sheep), name + " didn't appear");
        flock.put(name, sheep);
        return sheep;
    }
    static void gas(ForgeAtmospherePrototype p, ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key, String gas, int amount) {
        p.checkGrid("dynamicatmosphere:" + gas).set(key, amount, p.checkTick(), p.checkCapacity(level, key));
    }
    static int gas(ForgeAtmospherePrototype p, AtmosphereGrid.CellKey<ResourceKey<Level>> key, String gas) {
        var found = p.checkGrid("dynamicatmosphere:" + gas).get(key);
        return found == null ? 0 : found.amount();
    }

    static void build(ForgeAtmospherePrototype p, ServerLevel level) {
        int size = SIDE * 8 + 4;
        for (var pos : BlockPos.betweenClosed(0, BASE_Y * 4, 0, size - 1, BASE_Y * 4 + 11, size - 1)) level.setBlock(pos, Blocks.BEDROCK.defaultBlockState(), QUIET);
        for (var c : cases) {
            room(level, c.key);
            if (c.sheep) sheep(level, c.key, c.from, c.name);
            else level.setBlock(c.wool(), wool(c.from).defaultBlockState(), QUIET);
            gas(p, level, c.key, c.gas, PAID);
        }
        for (var e : still.entrySet()) {
            var key = e.getValue();
            room(level, key);
            if (e.getKey().contains("sheep")) sheep(level, key, e.getKey().startsWith("red") ? DyeColor.RED : DyeColor.LIME, e.getKey());
            else if (e.getKey().contains("carpet")) {
                level.setBlock(at(key, 1, 1, 1), Blocks.WHITE_CARPET.defaultBlockState(), QUIET);
                level.setBlock(at(key, 2, 1, 1), Blocks.WHITE_CONCRETE.defaultBlockState(), QUIET);
            } else if (e.getKey().contains("next cell")) level.setBlock(at(key, 4, 1, 1), Blocks.WHITE_WOOL.defaultBlockState(), QUIET);
            else if (!e.getKey().equals("hand")) level.setBlock(at(key, 1, 1, 1), wool(e.getKey().startsWith("red") ? DyeColor.RED : DyeColor.LIME).defaultBlockState(), QUIET);
            if (!e.getKey().equals("hand")) gas(p, level, key, e.getKey().startsWith("red") ? "red_essence" : "vapor", PAID);
        }
    }

    static DyeColor now(ServerLevel level, Case c) {
        if (!c.sheep) return WoolColors.color(level.getBlockState(c.wool()));
        var sheep = flock.get(c.name);
        return sheep == null || !sheep.isAlive() ? null : sheep.getColor();
    }
    static DyeColor original(ServerLevel level, Case c) {
        if (c.sheep) return WoolColors.original(flock.get(c.name));
        var records = WoolColors.records(level.getChunkAt(c.wool()));
        return records == null ? null : records.original(c.wool(), now(level, c));
    }

    /** Every tick: one link at a time, along the graph, and paid exactly when the color changes. */
    static void watch(ForgeAtmospherePrototype p, ServerLevel level) {
        var graph = AtmospherePack.current.colors();
        for (var c : cases) {
            var now = now(level, c);
            if (now == null) { fail(c.name + " is gone"); continue; }
            var goal = BOOT == 1 ? c.to : c.from;
            if (now != c.last) {
                want(now.getName().equals(graph.step(c.last.getName(), goal.getName())), c.name + " went from " + c.last + " to " + now);
                c.last = now;
                c.steps++;
            }
            int left = gas(p, c.key, BOOT == 1 ? c.gas : "vapor"), cost = BOOT == 1 ? c.cost : 4;
            want(left == PAID - cost * c.steps, c.name + (BOOT == 1 ? "" : ", restored by vapor,") + " paid " + (PAID - left) + " for " + c.steps + " links");
        }
        for (var e : still.entrySet()) if (!e.getKey().equals("hand"))
            want(gas(p, e.getValue(), e.getKey().startsWith("red") ? "red_essence" : "vapor") == PAID, e.getKey() + " was paid");
    }

    static void arrived(ForgeAtmospherePrototype p, ServerLevel level) {
        int links = 0;
        for (var c : cases) {
            links += c.steps;
            want(c.last == c.to, c.name + " stopped at " + c.last);
            want(original(level, c) == c.from, c.name + " remembers " + original(level, c));
        }
        say("ARRIVED " + cases.size() + " links=" + links);
        unchanged(level);
    }
    static void unchanged(ServerLevel level) {
        for (var e : still.entrySet()) {
            var name = e.getKey();
            var color = name.startsWith("red") ? DyeColor.RED : DyeColor.LIME;
            if (name.contains("sheep")) want(flock.get(name).getColor() == color && WoolColors.original(flock.get(name)) == null, name + " changed");
            else if (name.contains("carpet")) want(level.getBlockState(at(e.getValue(), 1, 1, 1)).is(Blocks.WHITE_CARPET)
                && level.getBlockState(at(e.getValue(), 2, 1, 1)).is(Blocks.WHITE_CONCRETE), name + " changed");
            else if (name.contains("next cell")) want(level.getBlockState(at(e.getValue(), 4, 1, 1)).is(Blocks.WHITE_WOOL), name + " changed");
            else if (!name.equals("hand")) want(level.getBlockState(at(e.getValue(), 1, 1, 1)).is(wool(color)), name + " changed");
        }
    }

    static AtmospherePack.Rule rule(String name) {
        return AtmospherePack.current.rules().stream().filter(r -> r.id().getPath().endsWith(name)).findFirst().orElseThrow();
    }

    /** Recolors one block in the "hand" cell, changes it another way, and looks at what is remembered. */
    static void byHand(ForgeAtmospherePrototype p, ServerLevel level) {
        var key = still.get("hand");
        var pos = at(key, 1, 1, 1);
        var origin = at(key, 0, 0, 0);
        var chunk = level.getChunkAt(pos);
        var changes = new LinkedHashMap<String, Runnable>();
        changes.put("broken and placed again in the same color", () -> { level.destroyBlock(pos, false); level.setBlockAndUpdate(pos, Blocks.PINK_WOOL.defaultBlockState()); });
        changes.put("replaced by the same color", () -> { level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState()); level.setBlockAndUpdate(pos, Blocks.PINK_WOOL.defaultBlockState()); });
        changes.put("replaced by another color", () -> level.setBlockAndUpdate(pos, Blocks.CYAN_WOOL.defaultBlockState()));
        changes.put("replaced by its original color", () -> level.setBlockAndUpdate(pos, Blocks.WHITE_WOOL.defaultBlockState()));
        for (var e : changes.entrySet()) {
            level.setBlockAndUpdate(pos, Blocks.WHITE_WOOL.defaultBlockState());
            want(WoolColors.recolorOne(level, origin, rule("red_essence")), "hand: no change");
            want(level.getBlockState(pos).is(Blocks.PINK_WOOL) && WoolColors.records(chunk).original(pos, DyeColor.PINK) == DyeColor.WHITE, "hand: not recorded");
            e.getValue().run();
            var records = WoolColors.records(chunk);
            want(records == null || !records.has(pos), "wool " + e.getKey() + " is still remembered");
            var after = level.getBlockState(pos);
            WoolColors.restore(p, level, chunk, rule("vapor_restores"));
            want(level.getBlockState(pos) == after, "wool " + e.getKey() + " was changed back");
        }
        // Four recorded blocks in one cell: every visit restores one of them, for one payment.
        for (var at : BlockPos.betweenClosed(pos, pos.offset(1, 0, 1))) level.setBlockAndUpdate(at, Blocks.WHITE_WOOL.defaultBlockState());
        for (int i = 0; i < 4; i++) want(WoolColors.recolorOne(level, origin, rule("red_essence")), "four in a cell: no change");
        int fours = WoolColors.records(chunk) == null ? 0 : WoolColors.records(chunk).size();
        gas(p, level, key, "vapor", PAID);
        WoolColors.restore(p, level, chunk, rule("vapor_restores"));
        int restored = fours - (WoolColors.records(chunk) == null ? 0 : WoolColors.records(chunk).size());
        want(restored <= 1 && gas(p, key, "vapor") == PAID - 4, "one visit restored " + restored + " blocks for " + (PAID - gas(p, key, "vapor")));
        gas(p, level, key, "vapor", 0);
        for (var at : BlockPos.betweenClosed(pos, pos.offset(1, 0, 1))) level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        want(WoolColors.records(chunk) == null, "four in a cell: still remembered");
        // Somebody replaces the wool at the same coordinates of the End while we recolor ours.
        var end = level.getServer().getLevel(Level.END);
        var endChunk = end.getChunkAt(pos);
        end.setBlock(pos, Blocks.WHITE_WOOL.defaultBlockState(), QUIET);
        want(WoolColors.recolorOne(end, origin, rule("red_essence")) && WoolColors.records(endChunk) != null, "the End: no change");
        level.setBlockAndUpdate(pos, Blocks.WHITE_WOOL.defaultBlockState());
        var done = new boolean[1];
        java.util.function.Consumer<net.neoforged.neoforge.event.level.BlockEvent.NeighborNotifyEvent> replace = event -> {
            if (done[0] || event.getLevel() != level || !event.getPos().equals(pos)) return;
            done[0] = true;
            end.setBlock(pos, Blocks.STONE.defaultBlockState(), QUIET);
            end.setBlock(pos, Blocks.PINK_WOOL.defaultBlockState(), QUIET);
        };
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.level.BlockEvent.NeighborNotifyEvent.class, replace);
        want(WoolColors.recolorOne(level, origin, rule("red_essence")), "beside the End: no change");
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(replace);
        want(done[0] && WoolColors.records(endChunk) == null, "wool replaced in the End is still remembered");
        end.setBlock(pos, Blocks.AIR.defaultBlockState(), QUIET);
        // A piston moves recolored wool.
        level.setBlockAndUpdate(pos, Blocks.WHITE_WOOL.defaultBlockState());
        WoolColors.recolorOne(level, origin, rule("red_essence"));
        level.setBlockAndUpdate(pos.west(), Blocks.PISTON.defaultBlockState().setValue(DirectionalBlock.FACING, Direction.EAST));
        level.setBlockAndUpdate(pos.west().above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        want(level.getBlockState(pos.west()).triggerEvent(level, pos.west(), 0, Direction.EAST.get3DDataValue()), "the piston didn't move");
        want(!level.getBlockState(pos).is(Blocks.PINK_WOOL), "the piston left the wool");
        want(WoolColors.records(chunk) == null || !WoolColors.records(chunk).has(pos), "pushed wool is still remembered");
        // A player dyes a recolored sheep with a real dye.
        var c = cases.stream().filter(x -> x.sheep && x.to != DyeColor.WHITE && x.from != DyeColor.WHITE).findFirst().orElseThrow();
        var sheep = flock.get(c.name);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level);
        want(WoolColors.original(sheep) == c.from, "dye: not remembered before");
        var dye = new ItemStack(DyeItem.byColor(DyeColor.WHITE), 1);
        dye.getItem().interactLivingEntity(dye, player, sheep, InteractionHand.MAIN_HAND);
        want(sheep.getColor() == DyeColor.WHITE, "the dye did nothing");
        want(WoolColors.original(sheep) == null, "a dyed sheep still remembers " + WoolColors.original(sheep));
        // Put it back as the rules left it, so the second boot can restore it.
        sheep.setColor(c.from);
        for (DyeColor at = c.from, next; at != c.to; at = next) {
            next = WoolColors.next(AtmospherePack.current.colors(), at, c.to.getName());
            gas(p, level, c.key, c.gas, PAID);
            WoolColors.sheepTurn(p, level, sheep, List.of(rule(c.gas)));
            want(sheep.getColor() == next, "sheepTurn went to " + sheep.getColor());
        }
        say("BY HAND done");
    }

    /** A full chunk takes no new entry and no pay; entries that fit no block go away. */
    static void limit(ForgeAtmospherePrototype p, ServerLevel level) {
        var key = still.get("hand");
        room(level, key);
        var pos = at(key, 1, 1, 1);
        var chunk = level.getChunkAt(pos);
        level.setBlockAndUpdate(pos, Blocks.WHITE_WOOL.defaultBlockState());
        want(WoolColors.recolorOne(level, at(key, 0, 0, 0), rule("red_essence")), "limit: no change");
        var records = WoolColors.records(chunk);
        for (int i = 0; !records.full(); i++) records.put(new BlockPos(i % 16, -60 + i / 256, i / 16 % 16), DyeColor.WHITE, DyeColor.PINK);
        var other = pos.above();
        level.setBlockAndUpdate(other, Blocks.LIME_WOOL.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.RED_WOOL.defaultBlockState()); // room for exactly one
        records.put(new BlockPos(15, 319, 15), DyeColor.WHITE, DyeColor.PINK);
        gas(p, level, key, "red_essence", PAID);
        p.applyCellRule(level, key, rule("red_essence"));
        want(level.getBlockState(other).is(Blocks.LIME_WOOL) && gas(p, key, "red_essence") == PAID, "a full chunk took more wool, paid " + (PAID - gas(p, key, "red_essence")));
        int before = records.size(), visits = 0;
        while (visits++ < 2000 && WoolColors.records(chunk) != null && WoolColors.records(chunk).size() > 40) WoolColors.restore(p, level, chunk, rule("vapor_restores"));
        want(visits < 2000, "stale entries stay");
        say("LIMIT " + before + " entries, stale ones gone after " + visits + " visits");
        gas(p, level, key, "red_essence", 0);
        level.setBlockAndUpdate(other, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
    }

    /** After the restart: everything is still as it was left and remembered. Then vapor takes the place of the gas. */
    static void resume(ForgeAtmospherePrototype p, ServerLevel level) {
        for (var entity : level.getAllEntities()) if (entity instanceof Sheep sheep)
            for (var tag : sheep.getTags()) flock.put(tag.replace('_', ' '), sheep);
        for (var c : cases) {
            if (c.sheep) flock.put(c.name, flock.get(c.name.replace('_', ' ')));
            var now = now(level, c);
            want(now == c.to, c.name + " is " + now + " after the restart");
            if (now == null) continue;
            want(original(level, c) == c.from, c.name + " remembers " + original(level, c) + " after the restart");
            c.last = now;
            gas(p, level, c.key, c.gas, 0);
            gas(p, level, c.key, "vapor", PAID);
        }
        for (var e : still.entrySet()) if (!e.getKey().equals("hand")) gas(p, level, e.getValue(), e.getKey().startsWith("red") ? "red_essence" : "vapor", PAID);
    }

    static void restored(ForgeAtmospherePrototype p, ServerLevel level) {
        int links = 0;
        for (var c : cases) {
            links += c.steps;
            want(c.last == c.from, c.name + " restored to " + c.last);
            want(original(level, c) == null, c.name + " is still remembered");
            if (!c.sheep) want(WoolColors.records(level.getChunkAt(c.wool())) == null, "a restored chunk still has records");
        }
        unchanged(level);
        say("RESTORED " + cases.size() + " links=" + links);
    }
}
