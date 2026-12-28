package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/** Throwaway server check, copied into a build by check/instrument.py. Never part of a release. */
final class FlowerCheck {
    static final String MODE = System.getProperty("flowercheck", "");
    static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE, FLOOR = 240, SIZE = 5;
    static final TagKey<Block> WILD = FlowerEcology.blockTag("#dynamicatmosphere:essence_wildflowers");
    static int problems, ticks, stage, started;
    static final Map<String, Integer> seen = new TreeMap<>();

    static void say(String text) { System.out.println("FLOWERCHECK " + text); }
    static void fail(String kind, String text) { problems++; if (seen.merge(kind, 1, Integer::sum) <= 5) say("PROBLEM " + kind + ": " + text); }
    static void want(boolean ok, String kind, String text) { if (!ok) fail(kind, text); }
    static String id(Block block) { return BuiltInRegistries.BLOCK.getKey(block).toString(); }
    static BlockState air() { return Blocks.AIR.defaultBlockState(); }
    static ColorGraph colors() { return AtmospherePack.current.colors(); }

    static void tick(ForgeAtmospherePrototype p, MinecraftServer server) {
        if (MODE.isEmpty() || stage == 99) return;
        try {
            ticks++;
            if (MODE.startsWith("edge") && stage >= 10) loading(p, server, server.overworld());
            else if (MODE.startsWith("edge")) edge(p, server, server.overworld());
            else if (MODE.equals("rules")) rules(p, server, server.overworld());
            else meadow(p, server, server.overworld());
        } catch (Throwable t) {
            t.printStackTrace();
            say("RESULT CRASH " + t);
            stage = 99;
            server.halt(false);
        }
    }

    static void end(MinecraftServer server) {
        say("RESULT " + (problems == 0 ? "PASS" : "FAIL " + problems + " " + seen));
        stage = 99;
        server.halt(false);
    }

    static boolean ready(ForgeAtmospherePrototype p, ServerLevel level, ChunkPos center, int radius) {
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++)
            if (level.getChunkSource().getChunkNow(center.x + x, center.z + z) == null || !p.checkReady(level, center.x + x, center.z + z)) return false;
        return true;
    }

    // ---- edge mode: a place whose surroundings are still being generated

    record Edge(String color, FlowerEcology.Action action, int x, int z, Block block) { }
    static final List<Edge> EDGES = List.of(
        new Edge("red", FlowerEcology.Action.FLOWER_FROM_GRASS, 13, 9, Blocks.SHORT_GRASS),   // looks 4 around: 9 to 17
        new Edge("blue", FlowerEcology.Action.FLOWER_FROM_GRASS, 9, 8, Blocks.SHORT_GRASS),   // looks 8 around: 1 to 17
        new Edge("red", FlowerEcology.Action.SPREAD, 15, 9, Blocks.CORNFLOWER),               // every spot within 3 looks past 15
        new Edge("blue", FlowerEcology.Action.SPREAD, 11, 8, Blocks.POPPY),
        new Edge("source", null, 15, 8, Blocks.POPPY),                                        // turns to grass as it emits
        new Edge("exact", null, 15, 8, Blocks.WHITE_WOOL));                                   // the change wool uses
    static final int TRIALS = 18, LOADS = 6;
    static int scans, load;
    static boolean seenLoading, listening;
    static int trial, waits, unfinished, stalls;
    static double worst;

    static boolean all(ServerLevel level, int x, int z) {
        for (int dz = -1; dz <= 1; dz++) if (level.getChunkSource().getChunkNow(x, z + dz) == null) return false;
        return true;
    }

    /** Runs the real cell rule once with real gas. Returns what changed in the finished land. */
    static Map<BlockPos, BlockState> once(ForgeAtmospherePrototype p, ServerLevel level, Edge e, BlockPos pos, BlockPos corner, int spent) {
        var before = new HashMap<BlockPos, BlockState>();
        for (var at : BlockPos.betweenClosed(corner.offset(0, 0, 0), corner.offset(15, 4, 15))) before.put(at.immutable(), level.getBlockState(at));
        if (e.action == null) {
            long start = System.nanoTime();
            var red = "dynamicatmosphere:red_essence";
            var state = level.getBlockState(pos);
            boolean done = e.color.equals("source") ? new SourceChange(Blocks.SHORT_GRASS, 1, WILD).emit(p, level, pos, state, red, pos, 4)
                : ExactChange.apply(level, pos, Blocks.RED_WOOL.defaultBlockState(), null);
            if (spent == 0) worst = Math.max(worst, (System.nanoTime() - start) / 1e6);
            want(done == (spent > 0), "cost", e + " said " + done);
            if (e.color.equals("source")) {
                want(gas(p, red, pos) == (done ? 4 : 0), "cost", e + " gave off " + gas(p, red, pos));
                p.checkGrid(red).remove(p.checkKey(pos));
            }
            return changes(level, before);
        }
        var rule = rule(e.color, e.action);
        var grid = p.checkGrid(rule.material());
        var key = p.checkKey(pos);
        grid.set(key, 300, p.checkTick(), p.checkCapacity(level, key));
        long start = System.nanoTime();
        p.applyCellRule(level, key, rule);
        worst = Math.max(worst, spent == 0 ? (System.nanoTime() - start) / 1e6 : 0);
        int left = gas(p, rule.material(), pos);
        want(left == 300 - spent, "cost", e + " left " + left + " instead of " + (300 - spent));
        grid.remove(key);
        return changes(level, before);
    }

    static void edge(ForgeAtmospherePrototype p, MinecraftServer server, ServerLevel level) {
        var e = EDGES.get(trial % EDGES.size());
        int cx = 400, cz = 24 * trial + 100;                       // forced chunk; the last finished one is two further
        var corner = new BlockPos((cx + 2) * 16, FLOOR, cz * 16);
        var pos = corner.offset(e.x, 1, e.z);
        if (stage == 0) {
            level.setChunkForced(cx, cz, true);
            stage = 1;
            waits = 0;
        } else if (stage == 1) {
            for (int x = 0; x <= 2; x++) if (!all(level, cx + x, cz)) return;
            if (waits++ == 0) {
                for (var at : BlockPos.betweenClosed(corner.offset(1, 0, 1), corner.offset(15, 0, 14))) level.setBlock(at, Blocks.GRASS_BLOCK.defaultBlockState(), QUIET);
                plant(level, pos, e.block);
            }
            if (waits < 40) return;
            if (e.action != null) want(level.getRawBrightness(pos, 0) >= 8, "light", "" + level.getRawBrightness(pos, 0));
            // the next chunk has no ticket
            want(level.getChunkSource().getChunkNow(cx + 3, cz) == null, "edge", "the next chunk is already finished");
            want(once(p, level, e, pos, corner, 0).isEmpty(), "no ticket", e + " grew");
            want(level.getChunkSource().getChunkNow(cx + 3, cz) == null, "no ticket", "the look finished the chunk");
            // a ticket alone: setChunkForced would finish the chunk before it returns
            var next = new ChunkPos(cx + 3, cz);
            level.getChunkSource().addRegionTicket(net.minecraft.server.level.TicketType.FORCED, next, 2, next);
            stage = 2;
            waits = unfinished = 0;
        } else if (stage == 2) {
            boolean done = all(level, cx + 3, cz);
            if (!done && level.getChunkSource().getChunkNow(cx + 3, cz) == null) {
                // it has its ticket, so hasChunksAt says yes, but it isn't finished
                if (level.hasChunksAt(pos.offset(-8, 0, -8), pos.offset(8, 0, 8))) {
                    unfinished++;
                    var changed = once(p, level, e, pos, corner, 0);
                    want(changed.isEmpty(), "unfinished grew", e + " " + changed);
                    if (level.getChunkSource().getChunkNow(cx + 3, cz) != null) { stalls++; fail(e.action == null ? "unfinished change waited" : "unfinished waited", e + " finished the chunk on the spot"); stage = 4; }
                }
                return;
            }
            if (!done || ++waits < 40) return;
            stage = 3;
        } else if (stage == 3) {
            var changed = once(p, level, e, pos, corner, 2);
            // a child may land in the chunk that is finished now, so there only the cost counts
            if (e.action != FlowerEcology.Action.SPREAD) want(changed.containsKey(pos), "finished", e + " didn't grow");
            say("EDGE " + e.color + " " + e.action + " looks=" + (e.color.equals("red") ? 4 : 8) + " ticks_with_an_unfinished_chunk=" + unfinished + " then_grew=" + !changed.isEmpty() + " longest_ms=" + String.format("%.2f", worst));
            want(unfinished > 0, "witness", "never saw the unfinished chunk");
            stage = 4;
        } else {
            level.setChunkForced(cx, cz, false);
            var next = new ChunkPos(cx + 3, cz);
            level.getChunkSource().removeRegionTicket(net.minecraft.server.level.TicketType.FORCED, next, 2, next);
            stage = 0;
            if (++trial < TRIALS) return;
            say("EDGE stalls=" + stalls + " of " + TRIALS + " longest_ms=" + String.format("%.2f", worst));
            stage = 10;
        }
    }

    // ---- the cell's own chunk is still being loaded: getChunkNow gives it out already, its future isn't done

    static Edge loadEdge() { return EDGES.get(load % 4 == 1 || load % 4 == 3 ? 3 : 1); }
    static ChunkPos loadChunk() { return new ChunkPos(700 + 12 * load, 100); }

    static void onLoad(ForgeAtmospherePrototype p, net.neoforged.neoforge.event.level.ChunkEvent.Load event) {
        if (stage != 11 || seenLoading || !(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
            || !event.getChunk().getPos().equals(loadChunk())) return;
        seenLoading = true;
        var e = loadEdge();
        var at = loadChunk();
        var corner = at.getBlockAt(0, FLOOR, 0);
        var pos = corner.offset(9, 1, 9);
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) event.getChunk().setBlockState(corner.offset(x, 0, z), Blocks.GRASS_BLOCK.defaultBlockState(), false);
        event.getChunk().setBlockState(pos, e.block.defaultBlockState(), false);
        want(level.getChunkSource().getChunkNow(at.x, at.z) == event.getChunk(), "witness", "the loading chunk isn't given out");
        want(!level.getChunkSource().chunkMap.getVisibleChunkIfPresent(at.toLong()).getFullChunkFuture().isDone(), "witness", "the chunk was finished");
        scans = 0;
        want(once(p, level, e, pos, corner, 0).isEmpty(), "loading grew", e.toString());
        int through = scans;
        var rule = rule(e.color, e.action);
        want(!rule.flowers().attempt(level, new BlockPos(pos.getX() & ~3, pos.getY() & ~3, pos.getZ() & ~3), colors(), rule.material()), "loading paid", e.toString());
        want(scans == 0, "loading read", scans + " blocks read, " + through + " of them through the cell rule");
        say("LOADING " + e.color + " " + e.action + " blocks_read_while_loading=" + scans);
    }

    static void loading(ForgeAtmospherePrototype p, MinecraftServer server, ServerLevel level) {
        if (!listening) {
            listening = true;
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,
                (net.neoforged.neoforge.event.level.ChunkEvent.Load event) -> onLoad(p, event));
        }
        var at = loadChunk();
        if (stage == 10) {
            seenLoading = false;
            waits = 0;
            stage = 11;
            level.getChunkSource().addRegionTicket(net.minecraft.server.level.TicketType.FORCED, at, 3, at);
        } else if (seenLoading && all(level, at.x - 1, at.z) && all(level, at.x, at.z) && all(level, at.x + 1, at.z) && ++waits >= 40) {
            var e = loadEdge();
            var corner = at.getBlockAt(0, FLOOR, 0);
            scans = 0;
            boolean grew = !once(p, level, e, corner.offset(9, 1, 9), corner, 2).isEmpty();
            want(grew && scans > 0, "loaded", e + " grew=" + grew + " read=" + scans);
            level.getChunkSource().removeRegionTicket(net.minecraft.server.level.TicketType.FORCED, at, 3, at);
            stage = 10;
            if (++load == LOADS) end(server);
        } else if (++waitedLoading > 6000) { fail("witness", "the chunk never loaded"); end(server); }
    }
    static int waitedLoading;

    // ---- rules mode: every rule driven thousands of times on a small stage, then real gas in a closed room

    static final BlockPos STAGE = new BlockPos(8, FLOOR, 8);              // floor block under the cell's corner
    static final BlockPos ORIGIN = STAGE.above();                         // the cell is 4x4x4 from here, block aligned to 4
    static final BlockPos ROOM = new BlockPos(40, FLOOR, 40), DARK = new BlockPos(72, FLOOR, 8);

    static void rules(ForgeAtmospherePrototype p, MinecraftServer server, ServerLevel level) {
        if (stage == 0) {
            for (int x = -1; x <= 6; x++) for (int z = -1; z <= 6; z++) level.setChunkForced(x, z, true);
            stage = 1;
        } else if (stage == 1) {
            for (int x = 0; x <= 5; x++) for (int z = 0; z <= 5; z++)
                if (level.getChunkSource().getChunkNow(x, z) == null || !p.checkReady(level, x, z)) return;
            platform(level, Blocks.GRASS_BLOCK);
            // a sealed dark box, and a closed glass room of 2x2 cells
            for (var pos : BlockPos.betweenClosed(DARK.offset(-6, -1, -6), DARK.offset(9, 5, 9))) level.setBlock(pos, Blocks.BEDROCK.defaultBlockState(), 3);
            for (var pos : BlockPos.betweenClosed(DARK.offset(-4, 1, -4), DARK.offset(7, 3, 7))) level.setBlock(pos, air(), 3);
            for (var pos : BlockPos.betweenClosed(DARK.offset(-4, 0, -4), DARK.offset(7, 0, 7))) level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
            // gas goes through one block of anything, so whole cells around the room are filled, with glass above for the light
            for (var pos : BlockPos.betweenClosed(ROOM.offset(-4, -4, -4), ROOM.offset(11, 7, 11)))
                level.setBlock(pos, (pos.getY() < FLOOR + 4 ? Blocks.BEDROCK : Blocks.GLASS).defaultBlockState(), 3);
            for (var pos : BlockPos.betweenClosed(ROOM.offset(0, 1, 0), ROOM.offset(7, 3, 7))) level.setBlock(pos, air(), 3);
            for (var pos : BlockPos.betweenClosed(ROOM, ROOM.offset(7, 0, 7))) level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
            started = ticks;
            stage = 2;
        } else if (stage == 2) {
            if (ticks - started < 200) return;
            say("STARTED light=" + level.getRawBrightness(ORIGIN, 0) + " dark=" + level.getRawBrightness(DARK.above(), 0) + " room=" + level.getRawBrightness(ROOM.above(), 0));
            spreads(level);
            grass(level); // before any opaque block is laid: light only catches up between ticks
            refusals(level);
            sources(p, level);
            timing(level);
            want(level.getEntitiesOfClass(ItemEntity.class, new AABB(STAGE).inflate(40)).isEmpty(), "drops", "items lie around");
            platform(level, Blocks.GRASS_BLOCK);
            openRoom(p, level);
            started = ticks;
            stage = 3;
            server.tickRateManager().requestGameToSprint(24000);
        } else if (stage == 3) {
            watchRoom(p, level);
            if (ticks - started == 8000) server.reloadResources(server.getPackRepository().getSelectedIds());
            if (ticks - started < 24000) return;
            closeRoom();
            end(server);
        }
    }

    static void platform(ServerLevel level, Block floor) {
        DynamicAtmosphereMod.packRules().quietly(() -> { lay(level, floor); return true; });
    }
    static void lay(ServerLevel level, Block floor) {
        for (var pos : BlockPos.betweenClosed(STAGE.offset(-SIZE - 2, 0, -SIZE - 2), STAGE.offset(3 + SIZE + 2, 6, 3 + SIZE + 2)))
            if (pos.getY() == FLOOR ? !level.getBlockState(pos).is(floor) : !level.getBlockState(pos).isAir())
                level.setBlock(pos, pos.getY() == FLOOR ? floor.defaultBlockState() : air(), QUIET);
    }

    static Map<BlockPos, BlockState> snapshot(ServerLevel level) {
        var all = new HashMap<BlockPos, BlockState>();
        for (var pos : BlockPos.betweenClosed(STAGE.offset(-SIZE - 2, -1, -SIZE - 2), STAGE.offset(3 + SIZE + 2, 6, 3 + SIZE + 2)))
            all.put(pos.immutable(), level.getBlockState(pos));
        return all;
    }

    static Map<BlockPos, BlockState> changes(ServerLevel level, Map<BlockPos, BlockState> before) {
        var changed = new HashMap<BlockPos, BlockState>();
        before.forEach((pos, state) -> { var now = level.getBlockState(pos); if (now != state) changed.put(pos, now); });
        return changed;
    }

    static void plant(ServerLevel level, BlockPos pos, Block block) {
        level.setBlock(pos, block.defaultBlockState(), QUIET);
        if (block instanceof DoublePlantBlock) level.setBlock(pos.above(), block.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER), QUIET);
    }

    static void restore(ServerLevel level, Map<BlockPos, BlockState> before, Set<BlockPos> changed) {
        DynamicAtmosphereMod.packRules().quietly(() -> {
            changed.stream().sorted(Comparator.comparingInt(p -> -p.getY())).forEach(p -> { if (before.get(p).isAir()) level.setBlock(p, air(), QUIET | Block.UPDATE_SUPPRESS_DROPS); });
            changed.stream().sorted(Comparator.comparingInt(p -> p.getY())).forEach(p -> { if (!before.get(p).isAir()) level.setBlock(p, before.get(p), QUIET | Block.UPDATE_SUPPRESS_DROPS); });
            return true;
        });
    }

    static String colorOf(BlockState state) {
        return colors().colors().stream().filter(c -> state.is(FlowerEcology.flowersOf(c))).findFirst().orElse(null);
    }

    static AtmospherePack.Rule rule(String color, FlowerEcology.Action action) {
        return AtmospherePack.current.rules().stream().filter(r -> r.flowers() != null && r.flowers().action() == action
            && r.material().equals(colors().essence(color))).findFirst().orElseThrow();
    }

    /** One plant and nothing else, of a permitted species. Returns its color. */
    static String grown(String kind, Map<BlockPos, BlockState> before, Map<BlockPos, BlockState> changed, Block mayReplace) {
        var bottom = changed.entrySet().stream().filter(e -> !FlowerEcology.upperHalf(e.getValue())).toList();
        if (bottom.size() != 1) { fail(kind, "changed " + changed); return null; }
        var pos = bottom.getFirst().getKey();
        var state = bottom.getFirst().getValue();
        want(mayReplace == null ? before.get(pos).isAir() : before.get(pos).is(mayReplace), kind + " overwrote", before.get(pos) + " became " + state);
        want(state.is(WILD), kind, "grew " + state + ", which takes no part");
        if (state.getBlock() instanceof DoublePlantBlock) want(changed.size() == 2 && FlowerEcology.upperHalf(changed.getOrDefault(pos.above(), air()))
            && before.get(pos.above()).isAir(), kind, "half a plant: " + changed);
        else want(changed.size() == 1, kind, "changed " + changed);
        return colorOf(state);
    }

    static void spreads(ServerLevel level) {
        int paid = 0, grew = 0, pairs = 0, empty = 0;
        var species = new TreeSet<String>();
        var parents = new ArrayList<Block>();
        BuiltInRegistries.BLOCK.getTagOrEmpty(WILD).forEach(h -> parents.add(h.value()));
        want(parents.size() == 19, "spread", "species: " + parents.size());
        for (var parent : parents) {
            platform(level, Blocks.GRASS_BLOCK);
            plant(level, ORIGIN.offset(1, 0, 2), parent);
            var before = snapshot(level);
            var from = colorOf(parent.defaultBlockState());
            for (var influence : colors().colors()) {
                pairs++;
                var rule = rule(influence, FlowerEcology.Action.SPREAD);
                var expected = colors().step(from, influence);
                boolean possible = parents.stream().anyMatch(b -> expected.equals(colorOf(b.defaultBlockState())));
                if (!possible) empty++;
                int grewHere = 0;
                for (int i = 0; i < 40; i++) {
                    boolean spent = perform(level, ORIGIN, rule);
                    var changed = changes(level, before);
                    if (spent) paid++;
                    want(spent || changed.isEmpty(), "spread unpaid", parent + " " + influence);
                    want(spent == possible, "spread", id(parent) + " by " + influence + " spent=" + spent + " but possible=" + possible);
                    if (changed.isEmpty()) continue;
                    grew++; grewHere++;
                    var color = grown("spread", before, changed, null);
                    want(expected.equals(color), "spread color", from + " by " + influence + " gave " + color + ", not " + expected);
                    changed.values().forEach(s -> species.add(id(s.getBlock())));
                    restore(level, before, changed.keySet());
                }
                want(!possible || grewHere > 3 && grewHere < 37, "spread chance", id(parent) + " by " + influence + " grew " + grewHere + " of 40");
            }
        }
        double share = grew / (double) paid;
        want(Math.abs(share - 0.5) < 0.025, "spread chance", "share " + share);
        want(species.size() == 19, "spread", "only grew " + species);
        say("SPREAD pairs=" + pairs + " without_species=" + empty + " paid=" + paid + " grew=" + grew + " share=" + String.format("%.4f", share) + " species=" + species.size());
    }

    static void none(ServerLevel level, String kind, BlockPos origin, FlowerEcology.Action action) {
        var before = snapshot(level);
        for (var influence : colors().colors()) for (int i = 0; i < 25; i++) {
            boolean spent = perform(level, origin, rule(influence, action));
            want(!spent, "refusal " + kind, "spent " + influence);
            var changed = changes(level, before);
            if (!changed.isEmpty()) { fail("refusal " + kind, influence + " changed " + changed.values()); restore(level, before, changed.keySet()); }
        }
        say("REFUSED " + kind);
    }

    static void refusals(ServerLevel level) {
        var spread = FlowerEcology.Action.SPREAD;
        for (var other : List.of(Blocks.BLUE_ORCHID, Blocks.SUNFLOWER, Blocks.TORCHFLOWER, Blocks.WITHER_ROSE, Blocks.PINK_PETALS, Blocks.PITCHER_PLANT, Blocks.POTTED_POPPY)) {
            platform(level, Blocks.GRASS_BLOCK);
            plant(level, ORIGIN.offset(1, 0, 1), other);
            none(level, "parent " + id(other), ORIGIN, spread);
        }
        // every free spot is taken by something else
        for (var filler : List.of(Blocks.SHORT_GRASS, Blocks.FERN, Blocks.BLUE_ORCHID, Blocks.SNOW, Blocks.WATER)) {
            platform(level, Blocks.GRASS_BLOCK);
            for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-6, 0, -6), ORIGIN.offset(9, 0, 9))) level.setBlock(pos, filler.defaultBlockState(), QUIET);
            plant(level, ORIGIN.offset(1, 0, 1), Blocks.POPPY);
            none(level, "taken by " + id(filler), ORIGIN, spread);
        }
        for (var floor : List.of(Blocks.STONE, Blocks.SAND)) {
            platform(level, floor);
            level.setBlock(ORIGIN.offset(1, -1, 1), Blocks.DIRT.defaultBlockState(), QUIET);
            plant(level, ORIGIN.offset(1, 0, 1), Blocks.POPPY);
            none(level, "floor " + id(floor), ORIGIN, spread);
        }
        platform(level, Blocks.GRASS_BLOCK);
        for (int i = 0; i < 4; i++) plant(level, ORIGIN.offset(1 + i % 2, 0, 1 + i / 2), Blocks.POPPY);
        var before = snapshot(level);
        for (int i = 0; i < 400; i++) {
            perform(level, ORIGIN, rule("red", spread));
            for (var pos : changes(level, before).keySet()) {
                int near = 0;
                for (int k = 0; k < 4; k++) if (Math.abs(pos.getX() - ORIGIN.getX() - 1 - k % 2) <= 4 && Math.abs(pos.getZ() - ORIGIN.getZ() - 1 - k / 2) <= 4) near++;
                want(near < 4, "refusal crowded", "grew with " + near + " around");
            }
            restore(level, before, changes(level, before).keySet());
        }
        say("REFUSED crowded");
        level.setBlock(DARK.offset(1, 1, 1), Blocks.POPPY.defaultBlockState(), QUIET);
        for (int i = 0; i < 200; i++) want(!perform(level, DARK.above(), rule("red", spread)), "refusal dark", "grew in the dark");
        int dark = 0;
        for (var pos : BlockPos.betweenClosed(DARK.offset(-4, 1, -4), DARK.offset(7, 3, 7))) if (!level.getBlockState(pos).isAir()) dark++;
        want(dark == 1, "refusal dark", dark + " plants");
        say("REFUSED dark");
        platform(level, Blocks.GRASS_BLOCK);
        for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-6, 0, -6), ORIGIN.offset(9, 0, 9))) level.setBlock(pos, Blocks.STONE.defaultBlockState(), QUIET);
        plant(level, ORIGIN.offset(1, 0, 1), Blocks.POPPY);
        none(level, "taken by stone", ORIGIN, spread);
    }

    static void grass(ServerLevel level) {
        var action = FlowerEcology.Action.FLOWER_FROM_GRASS;
        int grew = 0;
        for (var color : colors().colors()) {
            platform(level, Blocks.GRASS_BLOCK);
            plant(level, ORIGIN.offset(2, 0, 1), Blocks.SHORT_GRASS);
            plant(level, ORIGIN.offset(0, 0, 1), Blocks.FERN);
            plant(level, ORIGIN.offset(0, 0, 3), Blocks.TALL_GRASS);
            plant(level, ORIGIN.offset(3, 0, 3), Blocks.BLUE_ORCHID);
            plant(level, ORIGIN.offset(-1, 0, 1), Blocks.SHORT_GRASS); // in the next cell
            var before = snapshot(level);
            boolean possible = !Set.of("black", "gray", "light_blue").contains(color);
            for (int i = 0; i < 40; i++) {
                boolean spent = perform(level, ORIGIN, rule(color, action));
                var changed = changes(level, before);
                want(spent == possible && spent == !changed.isEmpty(), "grass", color + " spent=" + spent + " changed=" + changed);
                if (changed.isEmpty()) continue;
                grew++;
                want(color.equals(grown("grass", before, changed, Blocks.SHORT_GRASS)), "grass color", color);
                want(changed.containsKey(ORIGIN.offset(2, 0, 1)), "grass", "grew in another cell");
                restore(level, before, changed.keySet());
            }
        }
        for (var other : List.of(Blocks.FERN, Blocks.TALL_GRASS, Blocks.BLUE_ORCHID, Blocks.POPPY)) {
            platform(level, Blocks.GRASS_BLOCK);
            plant(level, ORIGIN.offset(1, 0, 1), other);
            none(level, "grass rule on " + id(other), ORIGIN, action);
        }
        say("GRASS grew=" + grew);
    }

    /** What one attempt costs in a meadow that is as full as the limit allows, so every spot is looked at in vain. */
    static void timing(ServerLevel level) {
        for (int step : new int[] {3, 4, 5, 6}) {
            platform(level, Blocks.GRASS_BLOCK);
            for (int x = -7; x <= 10; x++) for (int z = -7; z <= 10; z++)
                if (Math.floorMod(x, step) == 1 && Math.floorMod(z, step) == 1) plant(level, ORIGIN.offset(x, 0, z), Blocks.POPPY);
            for (var action : FlowerEcology.Action.values()) {
                if (action == FlowerEcology.Action.FLOWER_FROM_GRASS)
                    for (int i = 0; i < 16; i++) if (level.getBlockState(ORIGIN.offset(i % 4, 0, i / 4)).isAir()) plant(level, ORIGIN.offset(i % 4, 0, i / 4), Blocks.SHORT_GRASS);
                var before = snapshot(level);
                var rule = rule("red", action);
                long spentNanos = 0, worst = 0;
                int vain = 0;
                for (int i = 0; i < 6000; i++) {
                    long began = System.nanoTime();
                    boolean spent = perform(level, ORIGIN, rule);
                    long took = System.nanoTime() - began;
                    if (spent) { restore(level, before, changes(level, before).keySet()); continue; }
                    if (i < 2000) continue;
                    spentNanos += took; worst = Math.max(worst, took); vain++;
                }
                say(String.format("TIMING one flower every %d blocks, %s: %d of 4000 attempts found no spot, %.1f us each, worst %.1f us", step, action, vain, vain == 0 ? 0 : spentNanos / 1e3 / vain, worst / 1e3));
            }
        }
        platform(level, Blocks.GRASS_BLOCK);
    }

    static int gas(ForgeAtmospherePrototype p, String material, BlockPos pos) {
        var cell = p.checkGrid(material).get(p.checkKey(pos));
        return cell == null ? 0 : cell.amount();
    }

    /** Every flower gives off its puff many times: eligible ones become short grass half the time, the others never do. */
    static void sources(ForgeAtmospherePrototype p, ServerLevel level) {
        int emitted = 0, turned = 0, others = 0;
        platform(level, Blocks.GRASS_BLOCK);
        p.checkGrid("dynamicatmosphere:pollen").remove(p.checkKey(ORIGIN));
        for (var color : colors().colors()) {
            var source = AtmospherePack.current.recurring().stream().filter(r -> r.material().equals(colors().essence(color))).findFirst().orElseThrow();
            for (var holder : BuiltInRegistries.BLOCK.getTagOrEmpty(FlowerEcology.flowersOf(color))) {
                var flower = holder.value();
                boolean eligible = holder.is(WILD);
                platform(level, Blocks.GRASS_BLOCK);
                var pos = ORIGIN.offset(1, 0, 1);
                plant(level, pos, flower);
                plant(level, pos.east(), Blocks.BLUE_ORCHID);
                var before = snapshot(level);
                int turnedHere = 0;
                for (int i = 0; i < 400; i++) {
                    p.checkGrid(source.material()).remove(p.checkKey(pos));
                    RecurringSourcePass.emit(p, level, pos, level.getBlockState(pos), source, source.amount());
                    int amount = gas(p, source.material(), pos);
                    var changed = changes(level, before);
                    want(amount == 0 || amount == 8, "source", "gave off " + amount);
                    want(changed.isEmpty() || amount == 8, "source unpaid", id(flower) + " changed without giving off essence");
                    if (amount == 8) emitted++;
                    if (changed.isEmpty()) continue;
                    turnedHere++;
                    want(eligible, "source other", id(flower) + " turned into " + changed.values());
                    want(changed.get(pos) != null && changed.get(pos).is(Blocks.SHORT_GRASS), "source", id(flower) + " became " + changed);
                    want(changed.size() == (flower instanceof DoublePlantBlock ? 2 : 1), "source", id(flower) + " changed " + changed);
                    if (flower instanceof DoublePlantBlock) want(changed.getOrDefault(pos.above(), Blocks.STONE.defaultBlockState()).isAir(), "source", "left the upper half");
                    restore(level, before, changed.keySet());
                }
                p.checkGrid(source.material()).remove(p.checkKey(pos));
                if (eligible) { turned += turnedHere; want(turnedHere > 150 && turnedHere < 250, "source chance", id(flower) + " turned " + turnedHere + " of 400"); }
                else others += 400;
            }
        }
        want(gas(p, "dynamicatmosphere:pollen", ORIGIN) == 0, "source event", "a flower that became grass also gave off pollen");
        want(emitted == 25 * 400, "source", "gave off " + emitted + " puffs");
        double share = turned / (19 * 400.0);
        want(Math.abs(share - 0.5) < 0.03, "source chance", "share " + share);
        say("SOURCE puffs=" + emitted + " eligible_turned=" + String.format("%.4f", share) + " others_kept=" + others);
    }

    // a closed room with planted flowers, blue essence that doesn't fade, and the real scheduler
    static final Map<BlockPos, BlockState> room = new HashMap<>();
    static int roomGas, roomSpent, roomGrown;
    static final Map<String, Integer> roomColors = new TreeMap<>();
    static final Set<BlockPos> inert = Set.of(ROOM.offset(1, 1, 1), ROOM.offset(6, 1, 6));

    static int roomGas(ForgeAtmospherePrototype p) {
        int sum = 0;
        for (var cell : p.checkGrid("dynamicatmosphere:blue_essence").cells()) sum += cell.amount(); // gas passes walls: count the world's
        return sum;
    }
    static void openRoom(ForgeAtmospherePrototype p, ServerLevel level) {
        plant(level, ROOM.offset(1, 1, 1), Blocks.BLUE_ORCHID);
        plant(level, ROOM.offset(6, 1, 6), Blocks.SUNFLOWER);
        plant(level, ROOM.offset(2, 1, 2), Blocks.DANDELION);
        plant(level, ROOM.offset(5, 1, 2), Blocks.SHORT_GRASS);
        for (var pos : BlockPos.betweenClosed(ROOM, ROOM.offset(7, 4, 7))) room.put(pos.immutable(), level.getBlockState(pos));
        for (int x : new int[] {0, 4}) for (int z : new int[] {0, 4}) {
            var key = p.checkKey(ROOM.offset(x, 1, z));
            p.checkGrid("dynamicatmosphere:blue_essence").set(key, 300, p.checkTick(), p.checkCapacity(level, key));
        }
        roomGas = roomGas(p);
        say("ROOM gas=" + roomGas + " biome=" + level.getBiome(ROOM).unwrapKey().orElseThrow().location());
        want(roomGas == 1200, "room", "gas " + roomGas);
    }
    static void watchRoom(ForgeAtmospherePrototype p, ServerLevel level) {
        int now = roomGas(p), plants = 0;
        for (var e : room.entrySet()) {
            var state = level.getBlockState(e.getKey());
            if (state == e.getValue()) continue;
            var old = e.getValue();
            e.setValue(state);
            want(old.isAir() || old.is(Blocks.SHORT_GRASS), "room overwrote", old + " became " + state);
            if (FlowerEcology.upperHalf(state)) continue;
            plants++;
            want(state.is(WILD), "room", "grew " + state);
            var color = colorOf(state);
            if (color != null) roomColors.merge(color, 1, Integer::sum);
            want(color != null && Set.of("green", "cyan", "blue").contains(color), "room color", "grew " + state);
        }
        int spent = roomGas - now;
        want(spent >= 0 && spent % 2 == 0 && plants * 2 <= spent, "room unpaid", "spent " + spent + " for " + plants + " plants");
        roomSpent += Math.max(0, spent);
        roomGrown += plants;
        roomGas = now;
    }
    static void closeRoom() {
        for (var pos : inert) want(room.get(pos).is(Blocks.BLUE_ORCHID) || room.get(pos).is(Blocks.SUNFLOWER), "room inert", "lost an unrelated flower");
        want(room.get(ROOM.offset(2, 1, 2)).is(Blocks.DANDELION), "room", "the parent changed");
        want(roomGrown >= 2 && roomColors.containsKey("green"), "room", "grew " + roomColors);
        say("ROOM spent=" + roomSpent + " left=" + roomGas + " grew=" + roomGrown + " " + roomColors);
    }

    // ---- meadow and flower_forest modes: untouched land with every rule on

    static final int OUT = 4, IN = 3, DAY = 24000;
    static ChunkPos center;
    static final Map<BlockPos, BlockState> unrelated = new HashMap<>();
    static final Map<BlockPos, BlockState> ground = new HashMap<>();
    static int low = 999, high = -999, area, day;
    static long clock;

    static void meadow(ForgeAtmospherePrototype p, MinecraftServer server, ServerLevel level) {
        int days = Integer.getInteger("flowercheck.days", 40);
        if (stage == 0) {
            var biome = MODE.equals("meadow") ? Biomes.MEADOW : Biomes.FLOWER_FOREST;
            var spawn = new BlockPos(2000, 90, 2000);
            // the middle of a patch: take the best of the places around the nearest one
            var found = level.findClosestBiome3d(h -> h.is(biome), spawn, 6400, 32, 64).getFirst();
            int best = -1;
            for (int cx = -10; cx <= 10; cx++) for (int cz = -10; cz <= 10; cz++) {
                var c = new ChunkPos((found.getX() >> 4) + cx, (found.getZ() >> 4) + cz);
                int score = 0;
                for (int x = -IN; x <= IN; x++) for (int z = -IN; z <= IN; z++)
                    if (level.getChunkSource().getGenerator().getBiomeSource().getNoiseBiome((c.x + x) * 4 + 2, found.getY() >> 2, (c.z + z) * 4 + 2, level.getChunkSource().randomState().sampler()).is(biome)) score++;
                if (score > best) { best = score; center = c; }
            }
            say("PLACE " + center + " chunks_of_the_biome=" + best + " of " + (2 * IN + 1) * (2 * IN + 1));
            for (int x = -OUT; x <= OUT; x++) for (int z = -OUT; z <= OUT; z++) level.setChunkForced(center.x + x, center.z + z, true);
            stage = 1;
        } else if (stage == 1) {
            if (!ready(p, level, center, OUT)) return;
            for (int x = center.getMinBlockX() - IN * 16; x < center.getMinBlockX() + (IN + 1) * 16; x++) for (int z = center.getMinBlockZ() - IN * 16; z < center.getMinBlockZ() + (IN + 1) * 16; z++) {
                int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                low = Math.min(low, top - 3);
                high = Math.max(high, top + 2);
            }
            for (var pos : land()) {
                var state = level.getBlockState(pos);
                if (state.is(BlockTags.FLOWERS) && !state.is(WILD) && !(state.getBlock() instanceof LeavesBlock)) unrelated.put(pos.immutable(), state);
                if (state.is(WILD) && !FlowerEcology.upperHalf(state) || state.is(Blocks.SHORT_GRASS)) ground.put(pos.below().immutable(), level.getBlockState(pos.below()));
            }
            started = ticks;
            stage = 2;
            clock = System.nanoTime();
            report(level, 0);
            server.tickRateManager().requestGameToSprint(days * DAY + 100);
        } else {
            if ((ticks - started) % DAY != 0) return;
            day++;
            if (day <= 5 || day % 5 == 0) report(level, day);
            if (day < days) return;
            int lost = 0;
            for (var e : unrelated.entrySet()) if (level.getBlockState(e.getKey()) != e.getValue()) { lost++; if (lost < 5) say("UNRELATED " + e.getValue() + " -> " + level.getBlockState(e.getKey())); }
            var swaps = new TreeMap<String, Integer>();
            for (var e : ground.entrySet()) { var now = level.getBlockState(e.getKey()); if (!now.is(e.getValue().getBlock())) swaps.merge(id(e.getValue().getBlock()) + ">" + id(now.getBlock()), 1, Integer::sum); }
            say("GROUND under " + ground.size() + " plants, changed " + swaps + "; unrelated flowers " + unrelated.size() + ", lost " + lost);
            want(lost == 0, "unrelated", lost + " unrelated flowers changed");
            end(server);
        }
    }
    static Iterable<BlockPos> land() {
        return BlockPos.betweenClosed(center.getMinBlockX() - IN * 16, low, center.getMinBlockZ() - IN * 16, center.getMinBlockX() + (IN + 1) * 16 - 1, high, center.getMinBlockZ() + (IN + 1) * 16 - 1);
    }
    static void report(ServerLevel level, int day) {
        int flowers = 0, grass = 0, tall = 0, half = 0;
        var byColor = new TreeMap<String, Integer>();
        var species = new TreeSet<Block>(Comparator.comparing(FlowerCheck::id));
        for (var pos : land()) {
            var state = level.getBlockState(pos);
            if (state.is(Blocks.SHORT_GRASS)) grass++;
            if (state.is(Blocks.TALL_GRASS) && !FlowerEcology.upperHalf(state)) tall++;
            if (!state.is(WILD)) continue;
            if (state.getBlock() instanceof DoublePlantBlock) {
                var other = level.getBlockState(FlowerEcology.upperHalf(state) ? pos.below() : pos.above());
                if (!other.is(state.getBlock())) half++;
            }
            if (FlowerEcology.upperHalf(state)) continue;
            flowers++;
            species.add(state.getBlock());
            byColor.merge(String.valueOf(colorOf(state)), 1, Integer::sum);
        }
        want(half == 0, "half plants", "day " + day + ": " + half);
        double chunks = (2 * IN + 1) * (2 * IN + 1);
        say(String.format("DAY %d flowers=%d per_chunk=%.1f species=%d colors=%d short_grass=%d tall_grass=%d ms_per_tick=%.3f %s", day, flowers, flowers / chunks,
            species.size(), byColor.size(), grass, tall, ticks == started ? 0 : (System.nanoTime() - clock) / 1e6 / (ticks - started), byColor));
    }

    private static boolean perform(ServerLevel level, BlockPos origin, AtmospherePack.Rule rule) {
        return AtmosphereRuleRunner.perform(level, origin, rule, 0);
    }
}
