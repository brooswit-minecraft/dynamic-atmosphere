package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereServerConfig;
import io.github.brooswitminecraft.dynamicatmosphere.FallingCondensation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

/**
 * Test-only shafts for drops of condensed water and lava, beside the real Flowing Fluids. Every shaft is
 * one block wide and closed all round, so what a drop carried can only be in three places: placed as
 * liquid, back in the shaft's air, or still in the drop. Their sum must be exact at every look.
 */
final class FallingLiquidFixture {
    /** Stays put in a closed cell, unlike Vapor and Nether Fog, so what went back can be measured exactly. */
    private static final String MATERIAL = "dynamicatmosphere:chalk_dust", FOG = "dynamicatmosphere:nether_fog";
    /** The runtime's own names for the two kinds of drop. */
    private static final String RULE = "dustfixture:drops", SHOWER = "dynamicatmosphere:nether_fog_rain";
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final int STEP = 8, ROW = 8, HEIGHT = 24, HIGH = 64, ROOF = 8, FULL = 512_000, TIMEOUT = 200;
    private static final BlockPos ORIGIN = new BlockPos(64, 0, 64);
    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), BEDROCK = Blocks.BEDROCK.defaultBlockState(),
        /** Lets a drop through, but takes no liquid and holds no gas. */
        SHUT = Blocks.LIGHT.defaultBlockState();
    private static final LiquidBlock WATER = (LiquidBlock) Blocks.WATER, LAVA = (LiquidBlock) Blocks.LAVA;
    /** A closed room, exactly one gas cell wide, for the real Nether Fog rain. */
    private static final BlockPos ROOM = new BlockPos(24, 64, 24);
    private static final int ROOM_HEIGHT = 12, SHOWER_COST = 4, SHOWER_LEVELS = 3;
    /** A far forced chunk; the chunks around it load, and those beyond must stay unloaded. */
    private static final ChunkPos FAR = new ChunkPos(60, 60);

    enum Kind { LANDS, WAITS, FULL_AIR, HANGS }

    /** {@code floor} is what the shaft holds from its bottom up; {@code back} the material that must return. */
    private record Shaft(String name, Kind kind, LiquidBlock liquid, int drops, int units, int paid,
                         List<BlockState> floor, int placed, int back) {
        int height() { return kind == Kind.HANGS ? HIGH : HEIGHT; }
    }

    private static final List<Shaft> SHAFTS = shafts();
    static final int WAITING = (int) SHAFTS.stream().filter(shaft -> shaft.kind() == Kind.WAITS || shaft.kind() == Kind.FULL_AIR).count(),
        HANGING = (int) SHAFTS.stream().filter(shaft -> shaft.kind() == Kind.HANGS).count();
    /** The server tick on which {@link #place} ran. */
    private static int placedAt;
    /** Drops read back from disk since the server started. */
    static int loaded;

    private static List<Shaft> shafts() {
        var all = new ArrayList<Shaft>();
        for (var liquid : List.of(WATER, LAVA)) {
            for (int units = 1; units <= 8; units++)
                all.add(new Shaft(units + " on a block", Kind.LANDS, liquid, 1, units, units * 7, List.of(), units, 0));
            for (int have = 1; have <= 8; have++)
                all.add(new Shaft("3 into " + have, Kind.LANDS, liquid, 1, 3, 31, List.of(levels(liquid, have)), 3, 0));
            all.add(new Shaft("8 into 5", Kind.LANDS, liquid, 1, 8, 8, List.of(levels(liquid, 5)), 8, 0));
            // The block above takes none here: two of three levels fit, and a third of 31 goes back.
            all.add(new Shaft("3 onto 6 with no room above", Kind.LANDS, liquid, 1, 3, 31,
                List.of(levels(liquid, 6), SHUT, SHUT, SHUT), 2, 10));
            all.add(new Shaft("no room at all", Kind.LANDS, liquid, 1, 6, 30, List.of(SHUT, SHUT, SHUT, SHUT), 0, 30));
            all.add(new Shaft("a full pool with no room above", Kind.LANDS, liquid, 1, 6, 30,
                List.of(levels(liquid, 8), SHUT, SHUT, SHUT), 0, 30));
            all.add(new Shaft("two drops for one place", Kind.LANDS, liquid, 2, 5, 15, List.of(), 10, 0));
            // Nowhere to land and no air to go back to, all the way up.
            all.add(new Shaft("closed in", Kind.WAITS, liquid, 1, 6, 30, Collections.nCopies(HEIGHT, SHUT), 0, 30));
            // Two blocks of air that can store one more unit, and nothing else above them.
            var tight = new ArrayList<>(List.of(SHUT, SHUT, AIR, AIR));
            tight.addAll(Collections.nCopies(HEIGHT - 4, BEDROCK));
            all.add(new Shaft("air with room for one unit", Kind.FULL_AIR, liquid, 1, 3, 10, List.copyOf(tight), 0, 10));
            for (int units = 2; units <= 8; units += 2)
                all.add(new Shaft(units + " in the air at a restart", Kind.HANGS, liquid, 1, units, units * 10 + 3, List.of(), units, 0));
        }
        all.add(new Shaft("4 on a waterlogged slab", Kind.LANDS, WATER, 1, 4, 9,
            List.of(Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.WATERLOGGED, true)), 4, 0));
        return List.copyOf(all);
    }

    private static BlockState levels(LiquidBlock liquid, int amount) {
        var fluid = liquid == WATER ? Fluids.FLOWING_WATER : Fluids.FLOWING_LAVA;
        return amount == 8 ? liquid.defaultBlockState() : fluid.getFlowing(amount, false).createLegacyBlock();
    }

    private static BlockPos bottom(int shaft) { return ORIGIN.offset(shaft % ROW * STEP + 1, 0, shaft / ROW * STEP + 1); }

    // ---- setting up

    private static ServerLevel nether(ServerLevel level) { return level.getServer().getLevel(Level.NETHER); }

    static boolean ready(ServerLevel level) {
        for (int i = 0; i < SHAFTS.size(); i++) if (!simulated(level, bottom(i), bottom(i).above(200), MATERIAL)) return false;
        // The chunks beside the room must be loaded too, or no lava may be deposited in it.
        return simulated(nether(level), ROOM, ROOM.atY(140), FOG)
            && nether(level).hasChunksAt(ROOM.getX() - 24, ROOM.getZ() - 24, ROOM.getX() + 24, ROOM.getZ() + 24)
            && level.getChunkSource().getChunkNow(FAR.x + 1, FAR.z) != null;
    }

    private static boolean simulated(ServerLevel level, BlockPos pos, BlockPos inWorld, String material) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null && level.isPositionEntityTicking(pos)
            && readable(level, inWorld, material);
    }

    /** A cell reads as 0 until its chunk is simulated, so this must be asked of open air: above the ground, or the Nether's roof. */
    private static boolean readable(ServerLevel level, BlockPos pos, String material) {
        return WeatheringFixture.amountAndCapacity(level, pos, material)[1] > 0;
    }

    static List<String> place(ServerLevel level) {
        var problems = new ArrayList<String>();
        for (int i = 0; i < SHAFTS.size(); i++) {
            var shaft = SHAFTS.get(i);
            var bottom = bottom(i);
            for (var pos : BlockPos.betweenClosed(bottom.offset(-5, -4, -5), bottom.offset(6, shaft.height() + ROOF, 6))) {
                boolean own = Math.floorDiv(pos.getX() - ORIGIN.getX(), STEP) == i % ROW && Math.floorDiv(pos.getZ() - ORIGIN.getZ(), STEP) == i / ROW;
                boolean hole = pos.getX() == bottom.getX() && pos.getZ() == bottom.getZ() && pos.getY() >= 0 && pos.getY() < shaft.height();
                if (hole) level.setBlock(pos, pos.getY() < shaft.floor().size() ? shaft.floor().get(pos.getY()) : AIR, QUIET);
                else if (own || level.getBlockState(pos).isAir() && !isHole(pos)) level.setBlock(pos, BEDROCK, QUIET);
            }
        }
        for (int i = 0; i < SHAFTS.size(); i++) {
            var shaft = SHAFTS.get(i);
            if (shaft.kind() == Kind.HANGS) continue;
            if (shaft.kind() == Kind.FULL_AIR && !(boolean) WeatheringFixture.call("emitPack", level, bottom(i).above(2), MATERIAL, FULL - 1))
                problems.add(shaft.name() + ": the air was not filled");
            for (int drop = 0; drop < shaft.drops(); drop++)
                if (!spawn(level, bottom(i).above(shaft.kind() == Kind.FULL_AIR ? 2 : HEIGHT - 4), shaft, RULE + drop))
                    problems.add(shaft.name() + ": no drop formed");
        }
        refused(level, problems);

        var nether = nether(level);
        if (Boolean.getBoolean("drops.old")) for (var pos : BlockPos.betweenClosed(ROOM.offset(-8, -8, -8), ROOM.offset(11, ROOM_HEIGHT + 7, 11))) {
            var at = pos.subtract(ROOM);
            boolean open = at.getX() >= 0 && at.getX() < 4 && at.getZ() >= 0 && at.getZ() < 4 && at.getY() >= 0 && at.getY() < ROOM_HEIGHT;
            nether.setBlock(pos, open ? AIR : BEDROCK, QUIET);
        }
        else {
        // All bedrock before the room is opened: lava that a wall replaces moves into any air beside it.
        for (var pos : BlockPos.betweenClosed(ROOM.offset(-8, -8, -8), ROOM.offset(11, ROOM_HEIGHT + 7, 11))) nether.setBlock(pos, BEDROCK, QUIET);
        for (var pos : roomBlocks()) nether.setBlock(pos, AIR, QUIET);
        }
        placedAt = level.getServer().getTickCount();
        // The very first shower of a dimension never has a deposit's turn yet; it starts the count.
        fog(nether, 40);
        rain(nether, 100_000, 1200);
        if (!drops(nether, room()).isEmpty()) problems.add("Nether: a deposit formed before its turn");
        return problems;
    }

    private static boolean isHole(BlockPos pos) {
        int i = Math.floorDiv(pos.getX() - ORIGIN.getX(), STEP) + Math.floorDiv(pos.getZ() - ORIGIN.getZ(), STEP) * ROW;
        return Math.floorMod(pos.getX() - ORIGIN.getX(), STEP) == 1 && Math.floorMod(pos.getZ() - ORIGIN.getZ(), STEP) == 1
            && i >= 0 && i < SHAFTS.size() && pos.getY() >= 0 && pos.getY() < SHAFTS.get(i).height();
    }

    /** Where no drop may form, nothing at all may change. */
    private static void refused(ServerLevel level, List<String> problems) {
        var shaft = SHAFTS.get(0);
        int live = (int) drop("live", level);
        var top = bottom(0).above(HEIGHT - 4);
        if (with(live, () -> spawn(level, top, shaft, "dustfixture:over"))) problems.add("a drop formed over the limit");
        var nowhere = new BlockPos(9000, 100, 9000);
        if (spawn(level, nowhere, shaft, RULE)) problems.add("a drop formed in an unloaded chunk");
        if (level.hasChunkAt(nowhere)) problems.add("looking for a place to form loaded a chunk");
        if ((int) drop("live", level) != live) problems.add("a refused drop was counted");
    }

    /** Sends the drops that must still be in the air when the server stops, right after this. */
    static int hang(ServerLevel level) {
        int sent = 0;
        for (int i = 0; i < SHAFTS.size(); i++)
            if (SHAFTS.get(i).kind() == Kind.HANGS && spawn(level, bottom(i).above(HIGH - 4), SHAFTS.get(i), RULE)) sent++;
        return sent;
    }

    /** Gives the waiting drops air to go back to. */
    static int release(ServerLevel level) {
        int opened = 0;
        for (int i = 0; i < SHAFTS.size(); i++) if (SHAFTS.get(i).kind() == Kind.WAITS || SHAFTS.get(i).kind() == Kind.FULL_AIR) {
            for (int y = 4; y < HEIGHT; y++) level.setBlock(bottom(i).above(y), AIR, QUIET);
            opened++;
        }
        return opened;
    }

    static void onJoin(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() && event.getEntity() instanceof FallingCondensation) loaded++;
    }

    // ---- looking

    /** {@code restarted}: the drops of {@link #hang} have landed too. {@code released}: none may wait any longer. */
    static List<String> check(ServerLevel level, boolean restarted, boolean released) {
        var problems = new ArrayList<String>();
        for (int i = 0; i < SHAFTS.size(); i++) {
            var shaft = SHAFTS.get(i);
            if (shaft.kind() == Kind.HANGS && !restarted) continue;
            var bottom = bottom(i);
            var drops = drops(level, new AABB(bottom).expandTowards(0, shaft.height(), 0));
            int units = 0, paid = 0;
            for (var drop : drops) {
                units += saved(drop).getInt("Units");
                paid += saved(drop).getInt("Paid");
            }
            boolean waits = !released && (shaft.kind() == Kind.WAITS || shaft.kind() == Kind.FULL_AIR);
            int air = shaft.kind() == Kind.FULL_AIR ? FULL - 1 : 0, taken = waits && shaft.kind() == Kind.FULL_AIR ? 1 : 0;
            String found = drops.size() + " drops with " + units + " levels for " + paid;
            if (!waits && !drops.isEmpty()) problems.add(shaft.name() + ": still " + found);
            if (waits && (drops.size() != 1 || saved(drops.getFirst()).getInt("Age") < TIMEOUT + 60 || paid != shaft.paid() - taken
                || units != (taken == 0 ? shaft.units() : 0))) problems.add(shaft.name() + ": waits as " + found);
            int gas = 0, placed = 0;
            for (int y = 0; y < shaft.height(); y += 4) gas += Math.max(0, WeatheringFixture.amountAndCapacity(level, bottom.above(y), MATERIAL)[0]);
            int wantedGas = air + (waits ? taken : shaft.back());
            if (gas != wantedGas) problems.add(shaft.name() + ": " + gas + " in the air instead of " + wantedGas);
            for (int y = 0; y < shaft.height(); y++) {
                var now = level.getBlockState(bottom.above(y));
                var before = y < shaft.floor().size() ? shaft.floor().get(y) : AIR;
                if (released && y >= 4 && (shaft.kind() == Kind.WAITS || shaft.kind() == Kind.FULL_AIR)) before = AIR;
                int had = before.is(shaft.liquid()) ? before.getFluidState().getAmount() : 0;
                if (now.is(shaft.liquid())) placed += now.getFluidState().getAmount() - had;
                else if (now != before) problems.add(shaft.name() + ": " + now + " instead of " + before + " at height " + y);
            }
            if (placed != shaft.placed()) problems.add(shaft.name() + ": " + placed + " levels placed instead of " + shaft.placed());
        }
        return problems;
    }

    // ---- the rain of Nether Fog

    /** {@link #place} leaves no turn, one comes back a tick, and {@link #nether} needs two. */
    static boolean hasTurns(ServerLevel level) { return level.getServer().getTickCount() - placedAt >= 2; }

    /**
     * The real shower code, with every chance at one. No room for a drop: the fog and the deposit's turn stay.
     * Then that same turn pays for one, and without a turn left a shower is only seen, and costs its fog.
     */
    static List<String> nether(ServerLevel overworld, boolean landed) {
        var level = nether(overworld);
        var problems = new ArrayList<String>();
        if (landed) {
            // Two deposits fell; the first to land leaves no room for the second, whose fog goes back.
            int lava = 0;
            for (var pos : roomBlocks())
                if (level.getBlockState(pos).is(LAVA)) lava += level.getBlockState(pos).getFluidState().getAmount();
            if (!drops(level, room()).isEmpty()) problems.add("Nether: " + drops(level, room()).size() + " drops still fall");
            if (lava != SHOWER_LEVELS) problems.add("Nether: " + lava + " levels of lava instead of " + SHOWER_LEVELS);
            return problems;
        }
        problems.add("DETAIL at first: " + detail(level));
        for (var pos : roomBlocks()) if (!level.getBlockState(pos).isAir()) problems.add("Nether: " + level.getBlockState(pos) + " in the room at " + pos.toShortString());
        fog(level, 100);
        shower(level, problems, "a deposit", 100_000, 1200, SHOWER_COST, 1);
        shower(level, problems, "no room for its drop", 0, 1, 0, 1);
        shower(level, problems, "the turn that was given back", 100_000, 1, SHOWER_COST, 2);
        shower(level, problems, "a shower without a turn", 100_000, 1, SHOWER_COST, 2);
        for (var drop : drops(level, room())) {
            var tag = saved(drop);
            if (tag.getInt("Units") != SHOWER_LEVELS || tag.getInt("Paid") != SHOWER_COST || !tag.getString("Rule").equals(SHOWER))
                problems.add("Nether: a deposit fell as " + tag);
        }
        return problems;
    }

    private static void shower(ServerLevel level, List<String> problems, String what, int maxDrops, int perMinute, int spent, int drops) {
        int before = WeatheringFixture.amountAndCapacity(level, ROOM.above(8), FOG)[0];
        rain(level, maxDrops, perMinute);
        int used = before - WeatheringFixture.amountAndCapacity(level, ROOM.above(8), FOG)[0], now = drops(level, room()).size();
        problems.add("DETAIL " + what + ": used " + used + ", before " + before + ", drops " + now + ", " + detail(level));
        if (used != spent) problems.add("Nether, " + what + ": used " + used + " fog instead of " + spent);
        if (now != drops) problems.add("Nether, " + what + ": " + now + " drops instead of " + drops);
    }

    private static String detail(ServerLevel level) {
        int all = 0; var where = new StringBuilder();
        for (var entity : level.getAllEntities()) if (entity instanceof FallingCondensation) { all++; where.append(entity.position()).append(entity.isAlive()); }
        var odd = new StringBuilder();
        for (var pos : BlockPos.betweenClosed(ROOM, ROOM.offset(3, ROOM_HEIGHT - 1, 3))) if (!level.getBlockState(pos).isAir()) odd.append(pos.toShortString()).append(level.getBlockState(pos)).append(' ');
        return "all " + all + " " + where + ", live " + drop("live", level) + ", " + drop("status") + ", ticking " + level.isPositionEntityTicking(ROOM.above(8)) + ", loaded " + level.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(ROOM)) + ", odd " + odd
            + ", may " + java.util.stream.IntStream.range(0, 16).mapToObj(i -> "" + WeatheringFixture.call("mayDepositLava", level, ROOM.offset(i % 4, 0, i / 4))).toList();
    }

    private static Iterable<BlockPos> roomBlocks() { return BlockPos.betweenClosed(ROOM, ROOM.offset(3, ROOM_HEIGHT - 1, 3)); }

    private static AABB room() { return new AABB(ROOM).expandTowards(3, ROOM_HEIGHT, 3); }

    private static void fog(ServerLevel level, int amount) {
        if (!(boolean) WeatheringFixture.call("emitPack", level, ROOM.above(8), FOG, amount)) throw new IllegalStateException("No Nether Fog accepted");
    }

    private static void rain(ServerLevel level, int maxDrops, int perMinute) {
        try {
            var type = Class.forName("io.github.brooswitminecraft.dynamicatmosphere.AtmosphereMaterial");
            var byId = type.getDeclaredMethod("fromId", String.class);
            byId.setAccessible(true);
            Object key = WeatheringFixture.call("materialCellKey", level, byId.invoke(null, FOG), ROOM.above(8));
            Object grid = WeatheringFixture.call("packGrid", FOG);
            int capacity = WeatheringFixture.amountAndCapacity(level, ROOM.above(8), FOG)[1];
            var now = DynamicAtmosphereServerConfig.snapshot();
            var fog = changed(now.netherFog(), Map.of("lavaRain", true, "lavaRainMinFullness", 0.0, "lavaRainChance", 1.0,
                "lavaRainCost", SHOWER_COST, "lavaDepositChance", 1.0, "maxLavaDepositsPerMinute", perMinute));
            under(changed(now, Map.of("netherFog", fog, "fallingLiquid", new DynamicAtmosphereServerConfig.FallingLiquid(true, maxDrops, TIMEOUT))),
                () -> WeatheringFixture.call("rainNetherFog", level, grid, key, (ToIntFunction<Object>) any -> capacity));
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    // ---- the edge of what is loaded

    /**
     * A drop at rest in the last column of the last loaded chunk. Its liquid could spread into the next one,
     * so it must wait there whole, however long, and never load that chunk. Once it is loaded, it lands.
     */
    static List<String> edge(ServerLevel level) {
        var problems = new ArrayList<String>();
        int cx = FAR.x, cz = FAR.z;
        while (level.hasChunk(cx + 1, cz)) if (++cx > FAR.x + 8) return List.of("Edge: no unloaded chunk beside the forced one");
        var hole = new BlockPos((cx << 4) + 15, level.getMinBuildHeight() + 1, (cz << 4) + 8);
        for (int up = 0; up < 3; up++) level.setBlock(hole.above(up), AIR, QUIET);
        if (level.getBlockState(hole.below()).isAir()) return List.of("Edge: the hole has no floor");
        if (!(boolean) drop("launch", level, Vec3.atCenterOf(hole.above(2)), Vec3.ZERO, WATER, load(5, 23), MATERIAL, RULE))
            return List.of("Edge: no drop formed");
        var drop = drops(level, new AABB(hole).expandTowards(0, 3, 0)).getFirst();
        for (int tick = 0; tick < TIMEOUT * 3; tick++) drop.tick();
        if ((int) invoke("LiquidPlacement", "place", level, hole, WATER, 5, true) != 0) problems.add("Edge: liquid was placed beside an unloaded chunk");
        var tag = saved(drop);
        if (level.hasChunk(cx + 1, cz)) problems.add("Edge: landing loaded the next chunk");
        if (drop.isRemoved() || tag.getInt("Units") != 5 || tag.getInt("Paid") != 23 || !drop.blockPosition().equals(hole))
            problems.add("Edge: the drop did not wait whole: " + tag);
        for (int up = 0; up < 3; up++) if (!level.getBlockState(hole.above(up)).isAir()) problems.add("Edge: the hole is no longer empty");
        level.getChunk(cx + 1, cz);
        for (int tick = 0; tick < 21 && !drop.isRemoved(); tick++) drop.tick();
        int placed = level.getFluidState(hole).getAmount();
        if (!drop.isRemoved() || placed != 5) problems.add("Edge: " + placed + " levels placed once the next chunk was loaded");
        drop.discard();
        return problems;
    }

    // ---- the runtime's own code, which has no public door for this

    private static List<FallingCondensation> drops(ServerLevel level, AABB box) {
        return level.getEntitiesOfClass(FallingCondensation.class, box, Entity::isAlive);
    }

    private static CompoundTag saved(Entity drop) { return drop.saveWithoutId(new CompoundTag()); }

    private static boolean spawn(ServerLevel level, BlockPos pos, Shaft shaft, String rule) {
        return (boolean) drop("spawn", level, pos, shaft.liquid(), load(shaft.units(), shaft.paid()), MATERIAL, rule);
    }

    private static Object drop(String name, Object... arguments) { return invoke("FallingCondensation", name, arguments); }

    private static Object load(int units, int paid) {
        try {
            var make = Class.forName("io.github.brooswitminecraft.dynamicatmosphere.LiquidLoad").getDeclaredConstructor(int.class, int.class);
            make.setAccessible(true);
            return make.newInstance(units, paid);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static Object invoke(String type, String name, Object... arguments) {
        try {
            for (Method method : Class.forName("io.github.brooswitminecraft.dynamicatmosphere." + type).getDeclaredMethods())
                if (method.getName().equals(name) && method.getParameterCount() == arguments.length) {
                    method.setAccessible(true);
                    return method.invoke(null, arguments);
                }
            throw new NoSuchMethodException(type + "." + name);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** Runs {@code body} with room for {@code maxDrops} drops. */
    private static boolean with(int maxDrops, java.util.function.BooleanSupplier body) {
        var result = new boolean[1];
        var now = DynamicAtmosphereServerConfig.snapshot();
        under(changed(now, Map.of("fallingLiquid", new DynamicAtmosphereServerConfig.FallingLiquid(true, maxDrops, TIMEOUT))),
            () -> result[0] = body.getAsBoolean());
        return result[0];
    }

    private static void under(DynamicAtmosphereServerConfig.Snapshot settings, Runnable body) {
        invoke("DynamicAtmosphereServerConfig", "runWithSnapshot", settings, body);
    }

    /** A copy of a settings record with some of its parts replaced by name. */
    @SuppressWarnings("unchecked")
    private static <T extends Record> T changed(T settings, Map<String, Object> parts) {
        try {
            var components = settings.getClass().getRecordComponents();
            var types = new Class<?>[components.length];
            var values = new Object[components.length];
            int found = 0;
            for (int i = 0; i < components.length; i++) {
                types[i] = components[i].getType();
                if (parts.containsKey(components[i].getName())) found++;
                values[i] = parts.containsKey(components[i].getName()) ? parts.get(components[i].getName())
                    : components[i].getAccessor().invoke(settings);
            }
            if (found != parts.size()) throw new IllegalStateException("No such settings: " + parts.keySet());
            return (T) settings.getClass().getDeclaredConstructor(types).newInstance(values);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private FallingLiquidFixture() { }
}
