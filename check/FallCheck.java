package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;

/** Throwaway server check, copied into a build by check/instrument.py. Never part of a release. */
final class FallCheck {
    static final String MODE = System.getProperty("fallcheck", "");
    static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE, FLOOR = 80, TOP = 96, SIDE = 14;
    static final String VAPOR = "dynamicatmosphere:vapor", FOG = "dynamicatmosphere:nether_fog";
    static final Path STATE = Path.of("fallcheck.json");
    static final LiquidBlock WATER = (LiquidBlock) Blocks.WATER, LAVA = (LiquidBlock) Blocks.LAVA;

    /** One closed 1x1 shaft in the middle of its own 8x8 column. */
    static final class Pit {
        String name, material = VAPOR;
        int x, z, units, paid, before, wantPlaced, wantBack, spawned, peakBack, landTick = -1, lowest = 1000;
        LiquidBlock liquid = WATER;
        Map<Integer, BlockState> keep = new TreeMap<>();
        boolean done, pinned;
    }
    static final List<Pit> pits = new ArrayList<>();
    static final List<String> problems = new ArrayList<>();
    static int ticks, stage, started;
    static long changes;

    static void fail(String text) { problems.add(text); if (problems.size() <= 80) say("PROBLEM " + text); }
    static void say(String text) { System.out.println("FALLCHECK " + text); }
    static void check(boolean ok, String text) { if (!ok) fail(text); }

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
        var nether = server.getLevel(Level.NETHER);
        ticks++;
        if (stage == 0) {
            say("FLOWING FLUIDS SETTER " + LiquidPlacement.usesFlowingFluids());
            check(LiquidPlacement.usesFlowingFluids(), "setter not found");
            for (int x = 0; x <= SIDE; x++) for (int z = 0; z <= SIDE; z++) level.setChunkForced(x, z, true);
            for (int x = 0; x <= 6; x++) for (int z = 0; z <= 2; z++) nether.setChunkForced(x, z, true);
            stage = 1;
        } else if (stage == 1) {
            for (int x = 0; x <= SIDE; x++) for (int z = 0; z <= SIDE; z++) if (!p.fallcheckReady(level, x, z)) return;
            for (int x = 0; x <= 6; x++) for (int z = 0; z <= 2; z++) if (!p.fallcheckReady(nether, x, z)) return;
            if (ticks < 60) return;
            started = ticks;
            stage = 2;
            switch (MODE) {
                case "land" -> { pits(level); quick(p, level); nether(p, nether); }
                case "box" -> box(p, level);
                case "verify" -> verify(level);
                case "ab" -> shafts(p, level);
                default -> throw new IllegalStateException(MODE);
            }
            say("STARTED mode=" + MODE + " pits=" + pits.size());
        } else if (stage == 2) {
            int elapsed = ticks - started;
            if (MODE.equals("ab")) { if (!ab(p, server, level, elapsed)) return; }
            else {
                watch(p, level, elapsed);
                if (MODE.equals("land")) {
                    netherWatch(p, nether, elapsed);
                    voidBack = Math.max(voidBack, gas(p, level, VAPOR, 36, 180, level.getMinBuildHeight(), level.getMinBuildHeight() + 11));
                }
                if (MODE.equals("box")) boxWatch(p, level, elapsed);
                if (elapsed < (MODE.equals("verify") ? 200 : 900)) return;
                for (var pit : pits) if (!pit.done) fail(pit.name + ": still falling or waiting after " + elapsed + " ticks");
                if (MODE.equals("land")) { netherEnd(p, nether); check(voidBack == 25, "void drop gave back " + voidBack); hang(level); }
                if (MODE.equals("box")) boxEnd(p, level);
            }
            say("STATUS " + FallingCondensation.status());
            say("RESULT " + (problems.isEmpty() ? "PASS" : "FAIL " + problems.size()));
            stage = 3;
            server.saveEverything(false, true, true);
            server.halt(false);
        }
    }

    // ---- one drop per shaft
    static Pit pit(ServerLevel level, String name, LiquidBlock liquid, int units, int paid) {
        var pit = new Pit();
        int n = pits.size();
        pit.name = name; pit.liquid = liquid; pit.units = units; pit.paid = paid;
        pit.x = 20 + n % 24 * 8; pit.z = 20 + n / 24 * 8;
        if (n / 24 > 16) throw new IllegalStateException("too many pits");
        for (var pos : BlockPos.betweenClosed(pit.x - 2, FLOOR - 2, pit.z - 2, pit.x + 2, TOP + 3, pit.z + 2))
            level.setBlock(pos, (pos.getX() == pit.x && pos.getZ() == pit.z && pos.getY() > FLOOR && pos.getY() <= TOP + 1
                ? Blocks.AIR : Blocks.BEDROCK).defaultBlockState(), QUIET);
        pit.wantPlaced = units;
        pits.add(pit);
        return pit;
    }
    static Pit with(ServerLevel level, Pit pit, int up, BlockState state) {
        level.setBlock(new BlockPos(pit.x, FLOOR + up, pit.z), state, QUIET);
        pit.keep.put(FLOOR + up, state);
        return pit;
    }
    static BlockState fluid(LiquidBlock liquid, int amount) { return FluidExchange.change(Blocks.AIR.defaultBlockState(), liquid, amount); }

    static void pits(ServerLevel level) {
        for (var liquid : List.of(WATER, LAVA)) for (int units = 1; units <= 8; units++) {
            String what = (liquid == WATER ? "water " : "lava ") + units;
            pit(level, what + " on a block", liquid, units, units * 7);
            with(level, pit(level, what + " on a bottom slab", liquid, units, units), 1, Blocks.STONE_SLAB.defaultBlockState());
            with(level, pit(level, what + " on a top slab", liquid, units, units), 1, Blocks.STONE_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP));
            with(level, pit(level, what + " on stairs", liquid, units, units), 1, Blocks.STONE_STAIRS.defaultBlockState());
            with(level, pit(level, what + " on a waterlogged slab", liquid, units, units), 1,
                Blocks.STONE_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true));
            with(level, pit(level, what + " on a fence", liquid, units, units), 1, Blocks.OAK_FENCE.defaultBlockState());
            with(level, pit(level, what + " on farmland", liquid, units, units), 1, Blocks.FARMLAND.defaultBlockState());
            with(level, pit(level, what + " on a full pool", liquid, units, units), 1, fluid(liquid, 8));
            var deep = pit(level, what + " on five deep", liquid, units, units);
            for (int up = 1; up <= 5; up++) with(level, deep, up, fluid(liquid, 8));
            for (int have = 1; have < 8; have++) with(level, pit(level, what + " into " + have, liquid, units, units), 1, fluid(liquid, have));
        }
        var layered = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("dynamicterrain:layered_dirt"));
        for (var state : layered.getStateDefinition().getPossibleStates())
            if (state.toString().contains("waterlogged=false") || !state.hasProperty(BlockStateProperties.WATERLOGGED))
                with(level, pit(level, "water 3 on " + state, WATER, 3, 9), 1, state);
        for (var block : List.of(Blocks.WHITE_CARPET, Blocks.SNOW, Blocks.LIGHT, Blocks.TORCH, Blocks.RAIL, Blocks.LEVER, Blocks.STONE_PRESSURE_PLATE, Blocks.CHEST, Blocks.HOPPER))
            with(level, pit(level, "water 5 onto " + block, WATER, 5, 15), 1, block.defaultBlockState());
        // blocked: open to a drop, closed to liquid, all the way up
        for (var liquid : List.of(WATER, LAVA)) {
            var shut = pit(level, liquid + " shut out", liquid, 6, 30);
            for (int up = 1; up <= 4; up++) with(level, shut, up, Blocks.LIGHT.defaultBlockState());
            shut.wantPlaced = 0; shut.wantBack = 30;
            var part = pit(level, liquid + " fits half", liquid, 6, 31);
            for (int up = 1; up <= 4; up++) with(level, part, up, up == 1 ? fluid(liquid, 5) : Blocks.LIGHT.defaultBlockState());
            part.wantPlaced = 3; part.wantBack = 15;
            var top = pit(level, liquid + " three onto six", liquid, 3, 31);
            for (int up = 1; up <= 4; up++) with(level, top, up, up == 1 ? fluid(liquid, 6) : Blocks.LIGHT.defaultBlockState());
            top.wantPlaced = 2; top.wantBack = 10;
        }
        // the block above takes what the pool cannot
        for (var pit : pits) {
            pit.before = held(level, pit);
            boolean ok = FallingCondensation.spawn(level, new BlockPos(pit.x, TOP, pit.z), pit.liquid, new LiquidLoad(pit.units, pit.paid), pit.material, "check:" + pit.name.hashCode());
            check(ok, pit.name + ": did not form");
            pit.spawned = 1;
        }
    }

    static int held(ServerLevel level, Pit pit) {
        int sum = 0;
        for (int y = FLOOR; y <= TOP + 1; y++) {
            var state = level.getBlockState(new BlockPos(pit.x, y, pit.z));
            if (state.is(pit.liquid)) sum += state.getFluidState().getAmount();
        }
        return sum;
    }
    static int gas(ForgeAtmospherePrototype p, ServerLevel level, String material, int x, int z, int low, int high) {
        int sum = 0;
        for (int y = Math.floorDiv(low, 4); y <= Math.floorDiv(high, 4); y++) sum += p.fallcheckAmount(level, material, x, y * 4, z);
        return sum;
    }
    static List<FallingCondensation> drops(ServerLevel level, int x, int z) {
        return level.getEntitiesOfClass(FallingCondensation.class, new AABB(x - 1, level.getMinBuildHeight() - 20, z - 1, x + 2, 320, z + 2));
    }

    static void watch(ForgeAtmospherePrototype p, ServerLevel level, int elapsed) {
        for (var pit : pits) {
            if (pit.done) continue;
            var drops = drops(level, pit.x, pit.z);
            int units = 0, paid = 0;
            for (var drop : drops) {
                units += drop.load().units(); paid += drop.load().paid();
                // Nothing may hang in the shaft while the drop is still on its way.
                if (drop.getY() > FLOOR + 8 && held(level, pit) != pit.before) fail(pit.name + ": liquid in the shaft while the drop is at " + drop.getY());
            }
            int back = gas(p, level, pit.material, pit.x, pit.z, FLOOR, TOP + 8);
            if (units > pit.units || paid + back > pit.paid) fail(pit.name + ": more held than paid, " + units + "/" + paid + "/" + back);
            if (!drops.isEmpty()) continue;
            pit.done = true;
            pit.landTick = elapsed;
            int placed = held(level, pit) - pit.before;
            boolean reacts = pit.name.startsWith("lava") && pit.name.contains("waterlogged");
            if (!reacts && placed != pit.wantPlaced) fail(pit.name + ": placed " + placed + " wanted " + pit.wantPlaced);
            if (back != pit.wantBack) fail(pit.name + ": gave back " + back + " wanted " + pit.wantBack);
            pit.keep.forEach((y, state) -> {
                var now = level.getBlockState(new BlockPos(pit.x, y, pit.z));
                if (!state.is(pit.liquid) && now != state && !(reacts || now.getBlock() == state.getBlock()))
                    fail(pit.name + ": " + state + " became " + now);
            });
        }
        if (elapsed == 899 || elapsed == 199) {
            var times = pits.stream().filter(pit -> pit.done).mapToInt(pit -> pit.landTick).summaryStatistics();
            say("LANDED " + pits.stream().filter(pit -> pit.done).count() + " of " + pits.size() + " ticks " + times);
        }
    }

    // ---- refusals, merging, void
    static void quick(ForgeAtmospherePrototype p, ServerLevel level) {
        int x = 20, z = 180; // open sky high up, removed again before they land
        var at = new BlockPos(x, 250, z);
        var load = new LiquidLoad(3, 10);
        check(FallingCondensation.spawn(level, at, WATER, load, VAPOR, "a:a"), "first drop");
        check(FallingCondensation.spawn(level, at, WATER, new LiquidLoad(4, 11), VAPOR, "a:a"), "second drop");
        check(drops(level, x, z).size() == 1 && drops(level, x, z).get(0).load().equals(new LiquidLoad(7, 21)), "same rule merges exactly");
        FallingCondensation.spawn(level, at, WATER, new LiquidLoad(2, 5), VAPOR, "a:a");
        check(drops(level, x, z).size() == 2, "nine units need two drops");
        FallingCondensation.spawn(level, at, WATER, new LiquidLoad(1, 5), VAPOR, "b:b");
        FallingCondensation.spawn(level, at, LAVA, new LiquidLoad(1, 5), VAPOR, "a:a");
        FallingCondensation.spawn(level, at, WATER, new LiquidLoad(1, 5), FOG, "a:a");
        check(drops(level, x, z).size() == 5, "another rule, liquid or material never merges: " + drops(level, x, z).size());
        int live = FallingCondensation.live(level);
        check(live == pits.size() + 5, "live count " + live + " of " + (pits.size() + 5));
        var far = new BlockPos(x + 8, 250, z);
        limit(live, true, () -> check(!FallingCondensation.spawn(level, far, WATER, load, VAPOR, "a:a"), "formed over the limit"));
        limit(9999, false, () -> check(!FallingCondensation.spawn(level, far, WATER, load, VAPOR, "a:a"), "formed while switched off"));
        limit(live + 1, true, () -> check(FallingCondensation.spawn(level, far, WATER, load, VAPOR, "a:a"), "room for one more"));
        drops(level, x, z).forEach(net.minecraft.world.entity.Entity::discard);
        drops(level, x + 8, z).forEach(net.minecraft.world.entity.Entity::discard);
        check(FallingCondensation.live(level) == pits.size(), "count after removal " + FallingCondensation.live(level));
        check(!FallingCondensation.spawn(level, new BlockPos(9000, 100, 9000), WATER, load, VAPOR, "a:a"), "formed in an unloaded chunk");
        check(!level.hasChunkAt(new BlockPos(9000, 100, 9000)), "an unloaded chunk was loaded");
        // a hole through the world
        for (int y = level.getMinBuildHeight(); y < level.getMinBuildHeight() + 12; y++) level.setBlock(new BlockPos(36, y, z), Blocks.AIR.defaultBlockState(), QUIET);
        for (int y = level.getMinBuildHeight() + 4; y < level.getMinBuildHeight() + 12; y++) for (var side : Direction.Plane.HORIZONTAL)
            level.setBlock(new BlockPos(36, y, z).relative(side), Blocks.BEDROCK.defaultBlockState(), QUIET);
        check(FallingCondensation.spawn(level, new BlockPos(36, level.getMinBuildHeight() + 8, z), WATER, new LiquidLoad(5, 25), VAPOR, "a:void"), "void drop");
    }
    static void limit(int max, boolean on, Runnable body) {
        try {
            var now = DynamicAtmosphereServerConfig.snapshot();
            var parts = DynamicAtmosphereServerConfig.Snapshot.class.getRecordComponents();
            var values = new Object[parts.length];
            var types = new Class<?>[parts.length];
            for (int i = 0; i < parts.length; i++) {
                types[i] = parts[i].getType();
                var get = parts[i].getAccessor(); get.setAccessible(true);
                values[i] = types[i] == DynamicAtmosphereServerConfig.FallingLiquid.class ? new DynamicAtmosphereServerConfig.FallingLiquid(on, max, 200) : get.invoke(now);
            }
            var make = DynamicAtmosphereServerConfig.Snapshot.class.getDeclaredConstructor(types); make.setAccessible(true);
            DynamicAtmosphereServerConfig.runWithSnapshot((DynamicAtmosphereServerConfig.Snapshot) make.newInstance(values), body);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    // ---- lava rain landings and water in the Nether
    static final int NY = 60;
    static BlockPos room(ServerLevel level, int n) { return new BlockPos(16 + n * 14, NY, 20); }
    static void nether(ForgeAtmospherePrototype p, ServerLevel level) {
        for (int n = 0; n < 6; n++) {
            var mid = room(level, n);
            for (var pos : BlockPos.betweenClosed(mid.offset(-7, -3, -8), mid.offset(6, 15, 8))) {
                int dx = Math.abs(pos.getX() - mid.getX()), dz = Math.abs(pos.getZ() - mid.getZ());
                boolean open = dx <= 5 && dz <= 6 && pos.getY() >= NY && pos.getY() < NY + 14;
                level.setBlock(pos, (open ? Blocks.AIR : Blocks.BEDROCK).defaultBlockState(), QUIET);
            }
        }
        level.setBlock(room(level, 1).offset(3, 0, 0), Blocks.LAVA.defaultBlockState(), QUIET);           // lava too near
        for (int dx = -1; dx <= 0; dx++) for (int dz = -1; dz <= 0; dz++) for (int dy = -2; dy < 0; dy++)
            level.setBlock(room(level, 2).offset(3 + dx, dy, 3 + dz), Blocks.AIR.defaultBlockState(), QUIET);       // a hole in the floor
        level.setBlock(room(level, 3), Blocks.STONE_SLAB.defaultBlockState(), QUIET);                      // no sturdy floor left after it formed
        for (int n = 0; n < 4; n++) check(FallingCondensation.spawn(level, room(level, n).above(11), LAVA, new LiquidLoad(3, 40), FOG, NetherLavaRain.DROP_RULE), "nether drop " + n);
        // two shower drops side by side: they stay apart, the first one to land stops the second
        for (int d = 0; d < 2; d++) check(FallingCondensation.spawn(level, room(level, 5).offset(d, 11, d), LAVA, new LiquidLoad(3, 40), FOG, NetherLavaRain.DROP_RULE), "competing drop " + d);
        check(drops(level, room(level, 5).getX(), 20).size() == 2, "shower drops merged");
        check(FallingCondensation.spawn(level, room(level, 4).above(11), WATER, new LiquidLoad(3, 40), VAPOR, "a:a"), "nether water drop");
    }
    static final int[] fogPeak = new int[6];
    static final boolean[] landed = new boolean[6];
    static int roomGas(ForgeAtmospherePrototype p, ServerLevel level, int n) {
        int sum = 0;
        var mid = room(level, n);
        for (int x = Math.floorDiv(mid.getX() - 5, 4); x <= Math.floorDiv(mid.getX() + 5, 4); x++) for (int z = 3; z <= 6; z++)
            for (int y = NY / 4 - 1; y <= NY / 4 + 3; y++) sum += p.fallcheckAmount(level, n == 4 ? VAPOR : FOG, x * 4, y * 4, z * 4);
        return sum;
    }
    static void netherWatch(ForgeAtmospherePrototype p, ServerLevel level, int elapsed) {
        for (int n = 0; n < 6; n++) {
            int gas = roomGas(p, level, n);
            fogPeak[n] = Math.max(fogPeak[n], gas);
            if (landed[n] || !drops(level, room(level, n).getX(), 20).isEmpty()) continue;
            landed[n] = true;
            int lava = 0, water = 0;
            for (var pos : BlockPos.betweenClosed(room(level, n).offset(-5, 0, -6), room(level, n).offset(5, 13, 6))) {
                var state = level.getBlockState(pos);
                if (state.is(Blocks.LAVA)) lava += state.getFluidState().getAmount();
                if (state.is(Blocks.WATER)) water++;
            }
            say("NETHER room " + n + " tick " + elapsed + " lava " + lava + " water " + water + " gas " + gas);
            check(water == 0, "water in the Nether");
            check(lava == (n == 0 || n == 5 ? 3 : n == 1 ? 8 : 0), "nether room " + n + " lava " + lava);
            check(gas == (n == 0 ? 0 : 40), "nether room " + n + " gas " + gas);
        }
    }
    static void netherEnd(ForgeAtmospherePrototype p, ServerLevel level) {
        for (int n = 0; n < 6; n++) check(landed[n], "nether room " + n + " never finished");
    }

    // ---- a closed box running the shipped condensation rule: vapor + drops + water never grows
    static final int BX = 60, BZ = 184, BW = 16, BY = 80, BH = 24;
    static int voidBack, boxFirst = -1, boxLow, boxDrops, hanging;
    static void box(ForgeAtmospherePrototype p, ServerLevel level) {
        for (var pos : BlockPos.betweenClosed(BX - 8, BY - 8, BZ - 8, BX + BW + 7, BY + BH + 7, BZ + BW + 7)) { // walls two gas cells thick
            boolean open = pos.getX() >= BX && pos.getX() < BX + BW && pos.getZ() >= BZ && pos.getZ() < BZ + BW && pos.getY() >= BY && pos.getY() < BY + BH;
            level.setBlock(pos, (open ? Blocks.AIR : Blocks.BEDROCK).defaultBlockState(), QUIET);
        }
        for (int x = BX; x < BX + BW; x += 4) for (int z = BZ; z < BZ + BW; z += 4) for (int y = BY; y < BY + BH; y += 4)
            p.fallcheckFill(level, x, y, z, 512);
        check(FallingCondensation.live(level) == 0, "box start");
    }
    static int[] boxTotal(ForgeAtmospherePrototype p, ServerLevel level) {
        int vapor = 0, water = 0, falling = 0, air = 0;
        for (int x = BX; x < BX + BW; x += 4) for (int z = BZ; z < BZ + BW; z += 4) for (int y = BY; y < BY + BH; y += 4) vapor += p.fallcheckAmount(level, VAPOR, x, y, z);
        for (var pos : BlockPos.betweenClosed(BX, BY, BZ, BX + BW - 1, BY + BH - 1, BZ + BW - 1)) {
            var state = level.getBlockState(pos);
            if (!state.is(Blocks.WATER)) continue;
            water += state.getFluidState().getAmount();
            if (pos.getY() > BY && level.getBlockState(pos.below()).isAir()) air++;
        }
        for (var drop : level.getEntitiesOfClass(FallingCondensation.class, new AABB(BX, BY, BZ, BX + BW, BY + BH, BZ + BW))) falling += drop.load().paid();
        return new int[] {vapor, water, falling, air};
    }
    static void boxWatch(ForgeAtmospherePrototype p, ServerLevel level, int elapsed) {
        var t = boxTotal(p, level);
        int sum = t[0] + t[1] + t[2];
        if (boxFirst < 0) boxFirst = boxLow = sum;
        if (sum > boxLow) fail("box grew from " + boxLow + " to " + sum + " at " + elapsed);
        boxLow = Math.min(boxLow, sum);
        boxDrops = Math.max(boxDrops, t[2]);
        hanging += t[3];
        if (elapsed % 150 == 0) say("BOX " + elapsed + " vapor " + t[0] + " water " + t[1] + " falling " + t[2] + " sum " + sum + " water over air " + t[3]);
    }
    static void boxEnd(ForgeAtmospherePrototype p, ServerLevel level) {
        var t = boxTotal(p, level);
        check(t[1] > 200, "hardly any water condensed: " + t[1]);
        check(boxDrops > 0, "no drop seen in the box");
        check(boxLow == boxFirst, "box lost material: " + boxFirst + " to " + boxLow);
        check(hanging == 0, "water blocks over air: " + hanging);
    }

    // ---- save in midair, load again
    static void hang(ServerLevel level) throws Exception {
        var saved = new JsonArray();
        for (int n = 0; n < 8; n++) {
            var pit = pit(level, "saved " + (n + 1), n % 2 == 0 ? WATER : LAVA, n + 1, 10 * (n + 1));
            FallingCondensation.spawn(level, new BlockPos(pit.x, TOP, pit.z), pit.liquid, new LiquidLoad(pit.units, pit.paid), VAPOR, "check:saved");
            saved.add(pits.size() - 1);
        }
        Files.writeString(STATE, saved.toString());
    }
    static void verify(ServerLevel level) throws Exception {
        for (var e : JsonParser.parseString(Files.readString(STATE)).getAsJsonArray()) {
            int n = e.getAsInt();
            var pit = new Pit();
            pit.name = "loaded " + n; pit.units = pits.size() + 1; pit.paid = 10 * pit.units; pit.wantPlaced = pit.units;
            pit.liquid = pits.size() % 2 == 0 ? WATER : LAVA;
            pit.x = 20 + n % 24 * 8; pit.z = 20 + n / 24 * 8;
            pits.add(pit);
            var drops = drops(level, pit.x, pit.z);
            int found = held(level, pit) + drops.stream().mapToInt(drop -> drop.load().units()).sum();
            say("LOADED " + pit.name + " drops " + drops.size() + " units " + found);
            check(found == pit.units, pit.name + " came back with " + found);
            for (var drop : drops) check(drop.load().paid() == pit.paid, pit.name + " paid " + drop.load().paid());
        }
    }

    // ---- before and after, in one server: old midair placement against falling drops
    static final int SHAFTS = 144, WINDOW = 1200, DROP = 40;
    static final List<int[]> shafts = new ArrayList<>();
    static final Map<String, List<double[]>> results = new LinkedHashMap<>();
    static AtmospherePack.Rule rule;
    static int phase = -1, phaseStart, made, refused, entities, latencyStart;
    static long phaseChanges, nanos;
    static final Map<Integer, Integer> waiting = new HashMap<>();
    static final List<Integer> latency = new ArrayList<>();

    static void shafts(ForgeAtmospherePrototype p, ServerLevel level) {
        for (int n = 0; n < SHAFTS; n++) shafts.add(new int[] {20 + n % 12 * 16, 20 + n / 12 * 16});
        for (var s : shafts) for (var pos : BlockPos.betweenClosed(s[0] - 1, FLOOR - 1, s[1] - 1, s[0] + 4, FLOOR + DROP + 4, s[1] + 4)) {
            boolean open = pos.getX() >= s[0] && pos.getX() < s[0] + 4 && pos.getZ() >= s[1] && pos.getZ() < s[1] + 4 && pos.getY() >= FLOOR && pos.getY() < FLOOR + DROP + 4;
            level.setBlock(pos, (open ? Blocks.AIR : Blocks.BEDROCK).defaultBlockState(), QUIET);
        }
        rule = p.fallcheckRule();
    }
    static boolean wet(ServerLevel level, int[] s, int low, int high) {
        for (var pos : BlockPos.betweenClosed(s[0], low, s[1], s[0] + 3, high, s[1] + 3)) if (level.getBlockState(pos).is(Blocks.WATER)) return true;
        return false;
    }
    static void drain(ServerLevel level) {
        long keep = changes;
        for (var s : shafts) for (var pos : BlockPos.betweenClosed(s[0], FLOOR, s[1], s[0] + 3, FLOOR + DROP + 3, s[1] + 3))
            if (level.getBlockState(pos).is(Blocks.WATER)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), QUIET);
        changes = keep;
    }
    /** Phases: one single drop per shaft (latency and block changes), then steady load, each old and new, three rounds. */
    static boolean ab(ForgeAtmospherePrototype p, MinecraftServer server, ServerLevel level, int elapsed) {
        int length = WINDOW + 100;
        int now = elapsed / length, at = elapsed % length;
        boolean falling = now % 2 == 1, single = now < 2;
        if (at == 0 && now > 0 || elapsed == 0) {
            if (now > 0) report(now - 1);
            drain(level);
            level.getEntitiesOfClass(FallingCondensation.class, new AABB(0, 0, 0, 300, 320, 300)).forEach(net.minecraft.world.entity.Entity::discard);
            made = refused = entities = 0; nanos = 0; waiting.clear(); latency.clear();
            if (now == 2 + 6 + 2) return true;
        }
        if (at == 99) { phaseChanges = changes; }
        if (at < 100) return false;
        int perTick = now >= 8 ? 0 : 4; // the last two are idle windows
        int t = at - 100;
        limit(100000, falling, () -> {
            if (single) {
                if (t == 0) for (int n = 0; n < SHAFTS; n++) if (send(level, n)) waiting.put(n, t);
            } else for (int i = 0; i < perTick; i++) send(level, (t * perTick + i) % SHAFTS);
        });
        if (single) waiting.keySet().removeIf(n -> {
            var s = shafts.get(n);
            if (!wet(level, s, FLOOR, FLOOR)) return false;
            latency.add(t);
            return true;
        });
        else if (t % 100 == 99) {
            for (long time : server.getTickTimesNanos()) nanos += time;
            drainFloor(level);
        }
        entities = Math.max(entities, FallingCondensation.live(level));
        return false;
    }
    static void drainFloor(ServerLevel level) {
        long keep = changes;
        for (var s : shafts) for (var pos : BlockPos.betweenClosed(s[0], FLOOR, s[1], s[0] + 3, FLOOR, s[1] + 3))
            if (level.getBlockState(pos).is(Blocks.WATER)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), QUIET);
        changes = keep;
    }
    static boolean send(ServerLevel level, int n) {
        var s = shafts.get(n);
        boolean ok = AtmosphereRuleRunner.perform(level, new BlockPos(s[0], FLOOR + DROP, s[1]), rule, 1);
        if (ok) made++; else refused++;
        return ok;
    }
    static void report(int phase) {
        String what = (phase < 2 ? "single" : phase < 8 ? "steady" : "idle") + (phase % 2 == 1 ? " falling" : " midair");
        var sorted = latency.stream().sorted().toList();
        say("AB " + what + " made " + made + " refused " + refused + " block changes " + (changes - phaseChanges)
            + String.format(Locale.ROOT, " per drop %.2f", made == 0 ? 0 : (changes - phaseChanges) / (double) made)
            + (phase < 2 ? " landed " + latency.size() + " of " + SHAFTS + (sorted.isEmpty() ? "" : " ticks to the floor median " + sorted.get(sorted.size() / 2) + " max " + sorted.get(sorted.size() - 1))
                : String.format(Locale.ROOT, " server tick mean %.3f ms", nanos / 1e6 / WINDOW)) + " most drops at once " + entities);
        if (phase >= 0 && phase < 8) check(made > 0, what + " made nothing");
        if (phase == 1) check(latency.size() == SHAFTS, "not every drop reached the floor");
    }
}
