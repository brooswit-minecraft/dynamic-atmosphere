package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import com.mojang.authlib.GameProfile;
import io.github.brooswitminecraft.dynamicatmosphere.FallingCondensation;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/**
 * Test-only shafts, one block wide and sealed in bedrock, into which a real survival player throws real
 * Flowing Fluids buckets. Everything is read from outside: the blocks, the buckets, the drops' save data
 * and the gas in the shaft. The layout is the same after a restart, so the same check works there.
 */
final class BucketFixture {
    /** {@code bucketThrow.maxPerDimension} while this runs. */
    static final int LIMIT = 64;
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE, SIDE = 8, STEP = 8, TOP = 16;
    private static final BlockPos ORIGIN = new BlockPos(65, -1, 65);
    /**
     * A dispenser three blocks from the end of a far forced chunk, facing a closed hall that goes on into the next
     * chunk. That one is loaded but does not run until it is forced too, and the chunk three further is not loaded.
     */
    private static final BlockPos EDGE = new BlockPos((80 << 4) + 12, 100, (80 << 4) + 8);
    private static final int EDGE_UNITS = 5, HALL = 8, HALL_HEIGHT = 4;
    private static final String VAPOR = "dynamicatmosphere:vapor", FOG = "dynamicatmosphere:nether_fog", DUST = "dynamicatmosphere:dust";
    private static final LiquidBlock WATER = (LiquidBlock) Blocks.WATER, LAVA = (LiquidBlock) Blocks.LAVA;
    private static final GameProfile THROWER = new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000007"), "Thrower");
    private static final UUID SOMEONE_ELSE = UUID.fromString("00000000-0000-4000-8000-000000000008");

    enum Kind {
        /** Lands: thrown by the player, in creative, by a dispenser, or in a place only the thrower may use. */
        LANDS, CREATIVE, DISPENSER, OWN_LAND,
        /** Ends as gas: a place only someone else may use, or no room for liquid. */
        THEIR_LAND, NO_ROOM,
        /** Fills up the liquid at the bottom, with no room above it: the rest ends as gas. */
        PART,
        /** No room for liquid or gas: waits, over the restart, until the shaft is opened, and then ends as gas. */
        CLOSED_IN,
        /** Never starts: the player's eye is in a block, or another mod refuses the new drop. */
        EYE_IN_WALL, DROP_REFUSED,
        /** Takes one level at a time until the dimension holds its limit of drops. */
        LIMIT;

        boolean starts() { return this != EYE_IN_WALL && this != DROP_REFUSED; }
        boolean lands() { return starts() && this != THEIR_LAND && this != NO_ROOM && this != PART && this != CLOSED_IN; }
    }

    /** {@code late} ones are thrown right before the server stops and land after it has started again. */
    record Shaft(Kind kind, LiquidBlock liquid, int units, int before, boolean late, BlockPos base) {
        BlockPos at(int up) { return base.above(up); }

        /** Levels that end as liquid here, and levels that end as gas. */
        int placed() { return kind.lands() ? units : kind == Kind.PART ? 8 - before : 0; }

        int returned() { return kind.starts() ? units - placed() : 0; }

        String name() { return kind + (liquid == WATER ? " water " : " lava ") + units + " onto " + before + (late ? " over a restart" : ""); }
    }

    private static ServerPlayer player;
    private static EmbeddedChannel channel;
    private static boolean refuseDrops, opened;
    private static int loadedDrops, loadedUnits;
    /** Lava in the air and the part of a fog unit still owed, as the last tick left them. */
    private static int lavaFlying, owedParts = -1;
    /** Who was asked about each block, with the level it would have, and any question that hid the liquid. */
    private static final Map<BlockPos, String> asked = new HashMap<>();
    private static final List<String> blind = new ArrayList<>(), drifted = new ArrayList<>();
    private static final Map<Long, Shaft> COLUMNS = new HashMap<>();
    static final List<Shaft> SHAFTS = shafts();

    private static List<Shaft> shafts() {
        var all = new ArrayList<Shaft>();
        for (var liquid : List.of(WATER, LAVA)) {
            for (int units = 1; units <= 8; units++) for (int before : new int[] {0, 6}) add(all, Kind.LANDS, liquid, units, before, false);
            add(all, Kind.CREATIVE, liquid, 5, 6, false);
            add(all, Kind.DISPENSER, liquid, 3, 6, false);
            add(all, Kind.OWN_LAND, liquid, 6, 6, false);
            add(all, Kind.PART, liquid, 5, 6, false);
            add(all, Kind.EYE_IN_WALL, liquid, 5, 6, false);
            add(all, Kind.DROP_REFUSED, liquid, 5, 6, false);
            add(all, Kind.LANDS, liquid, 3, 6, true);
            add(all, Kind.OWN_LAND, liquid, 5, 0, true);
        }
        add(all, Kind.THEIR_LAND, WATER, 6, 0, false);
        add(all, Kind.NO_ROOM, WATER, 5, 0, false);
        add(all, Kind.CLOSED_IN, WATER, 4, 0, false);
        add(all, Kind.THEIR_LAND, WATER, 7, 0, true);
        // One level of lava is worth 4/3 Nether Fog, so only what all of these add up to can be checked.
        add(all, Kind.THEIR_LAND, LAVA, 1, 0, false);
        add(all, Kind.NO_ROOM, LAVA, 1, 0, false);
        add(all, Kind.CLOSED_IN, LAVA, 1, 0, false);
        add(all, Kind.THEIR_LAND, LAVA, 1, 0, true);
        int others = (int) all.stream().filter(shaft -> !shaft.late() && shaft.kind().starts()).count();
        add(all, Kind.LIMIT, WATER, LIMIT - others - 1, 0, false); // the one at the edge counts too
        return List.copyOf(all);
    }

    private static void add(List<Shaft> all, Kind kind, LiquidBlock liquid, int units, int before, boolean late) {
        int n = all.size();
        var shaft = new Shaft(kind, liquid, units, before, late, ORIGIN.offset(n % SIDE * STEP, 0, n / SIDE * STEP));
        all.add(shaft);
        COLUMNS.put(shaft.base().asLong(), shaft);
    }

    static void listen(IEventBus bus) {
        bus.addListener(BucketFixture::onPlace);
        bus.addListener((EntityJoinLevelEvent event) -> {
            if (!(event.getEntity() instanceof FallingCondensation drop) || event.getLevel().isClientSide()) return;
            if (refuseDrops) event.setCanceled(true);
            if (!event.loadedFromDisk()) return;
            loadedDrops++;
            loadedUnits += units(drop);
        });
        bus.addListener((ServerTickEvent.Post event) -> {
            if (channel == null) return;
            channel.releaseOutbound();
            watchOwed(event.getServer().overworld());
        });
    }

    /** What is owed only changes when lava comes back. A drop that waits for room must not touch it at each try. */
    private static void watchOwed(ServerLevel level) {
        var area = new AABB(ORIGIN).inflate(6).expandTowards(SIDE * STEP, TOP + 2, SIDE * STEP);
        int flying = level.getEntitiesOfClass(FallingCondensation.class, area, Entity::isAlive).stream().filter(drop -> {
            var shaft = COLUMNS.get(drop.blockPosition().atY(ORIGIN.getY()).asLong());
            return shaft != null && shaft.liquid() == LAVA;
        }).mapToInt(BucketFixture::units).sum(), owed = owedParts(level);
        if (owedParts >= 0 && owed != owedParts && flying == lavaFlying && drifted.isEmpty())
            drifted.add("the fog owed went from " + owedParts + " to " + owed + " parts though no lava came back");
        lavaFlying = flying;
        owedParts = owed;
    }

    /** Parts of a fog unit, 24 to one, that the mod saves for the next lava that comes back. */
    private static int owedParts(ServerLevel level) {
        try {
            var of = Class.forName("io.github.brooswitminecraft.dynamicatmosphere.FogShare").getDeclaredMethod("of", ServerLevel.class);
            of.setAccessible(true);
            return ((SavedData) of.invoke(null, level)).save(new CompoundTag(), level.registryAccess()).getInt("Parts");
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** What a protection mod does: looks at who places which block where, and refuses strangers' liquid. */
    private static void onPlace(BlockEvent.EntityPlaceEvent event) {
        var pos = event.getPos().immutable();
        var shaft = COLUMNS.get(pos.atY(ORIGIN.getY()).asLong());
        if (shaft == null || !(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        var placed = event.getPlacedBlock();
        if (!placed.is(shaft.liquid()) || event.getState() != placed || level.getBlockState(pos) == placed)
            blind.add(shaft.name() + ": asked about " + placed + " over " + level.getBlockState(pos));
        if (!placed.is(shaft.liquid())) return;
        var who = event.getEntity();
        asked.put(pos, describe(who instanceof FakePlayer, who == null ? null : who.getUUID(), placed.getFluidState().getAmount()));
        if (shaft.kind() == Kind.OWN_LAND && (who == null || !who.getUUID().equals(THROWER.getId()))
            || shaft.kind() == Kind.THEIR_LAND && (who == null || !who.getUUID().equals(SOMEONE_ELSE))) event.setCanceled(true);
    }

    private static String describe(boolean standIn, UUID who, int amount) { return (standIn ? "stand-in " : "player ") + who + " for " + amount; }

    /** False while a chunk of the test area is not simulated yet. Above it is open sky, which has room once it is. */
    static boolean ready(ServerLevel level) {
        for (var shaft : SHAFTS) if (!level.isPositionEntityTicking(shaft.at(1))
            || level.getChunkSource().getChunkNow(shaft.base().getX() >> 4, shaft.base().getZ() >> 4) == null
            || WeatheringFixture.amountAndCapacity(level, shaft.at(TOP + 16), VAPOR)[1] <= 0) return false;
        return level.isPositionEntityTicking(EDGE) && level.hasChunk((EDGE.getX() >> 4) + 1, EDGE.getZ() >> 4);
    }

    /** Builds every shaft and makes every throw that is not {@code late}, all within one tick. */
    static List<String> place(ServerLevel level) {
        for (var shaft : SHAFTS) build(level, shaft);
        var problems = new ArrayList<String>();
        throwOverEdge(level, problems);
        for (var shaft : SHAFTS) if (!shaft.late()) throwInto(level, shaft, problems);
        return problems;
    }

    /** Makes the late throws. The server stops in the same tick or the next few, long before they land. */
    static List<String> launch(ServerLevel level) {
        var problems = new ArrayList<String>();
        for (var shaft : SHAFTS) if (shaft.late()) throwInto(level, shaft, problems);
        return problems;
    }

    private static void build(ServerLevel level, Shaft shaft) {
        // Gas moves up or aside into any cell with a single open block, so all the cells around are solid.
        for (var pos : BlockPos.betweenClosed(shaft.base().offset(-5, -3, -5), shaft.base().offset(6, TOP + 8, 6))) {
            int up = pos.getY() - shaft.base().getY();
            boolean open = pos.getX() == shaft.base().getX() && pos.getZ() == shaft.base().getZ() && up >= 1 && up <= TOP;
            level.setBlock(pos, (open ? Blocks.AIR : Blocks.BEDROCK).defaultBlockState(), QUIET);
        }
        if (shaft.before() > 0) level.setBlock(shaft.at(1), liquid(shaft.liquid(), shaft.before()), QUIET);
        // Light blocks stop nothing and are not air, so a drop gets to the bottom and finds no room there.
        // They hold no gas either.
        int blocked = shaft.kind() == Kind.CLOSED_IN ? TOP : shaft.kind() == Kind.NO_ROOM || shaft.kind() == Kind.PART ? 4 : 0;
        for (int up = shaft.kind() == Kind.PART ? 2 : 1; up <= blocked; up++) level.setBlock(shaft.at(up), Blocks.LIGHT.defaultBlockState(), QUIET);
        if (shaft.kind() == Kind.EYE_IN_WALL) level.setBlock(shaft.at(10), Blocks.GLASS.defaultBlockState(), QUIET);
    }

    private static void throwInto(ServerLevel level, Shaft shaft, List<String> problems) {
        var wrong = new ArrayList<String>();
        if (shaft.kind() == Kind.DISPENSER) dispense(level, shaft, wrong);
        else {
            var who = player(level.getServer());
            who.absMoveTo(shaft.at(0).getX() + 0.5, shaft.at(shaft.late() ? 14 : 9).getY(), shaft.at(0).getZ() + 0.5, 0, 90);
            who.gameMode.changeGameModeForPlayer(shaft.kind() == Kind.CREATIVE ? GameType.CREATIVE : GameType.SURVIVAL);
            refuseDrops = shaft.kind() == Kind.DROP_REFUSED;
            boolean limit = shaft.kind() == Kind.LIMIT;
            for (int i = 0; i < (limit ? shaft.units() : 1); i++) use(who, shaft, limit ? 1 : shaft.units(), shaft.kind().starts(), wrong);
            if (limit) use(who, shaft, 1, false, wrong); // one more than the dimension may hold
            refuseDrops = false;
        }
        int flying = drops(level, shaft).stream().mapToInt(BucketFixture::units).sum(), wanted = shaft.kind().starts() ? shaft.units() : 0;
        if (flying != wanted) wrong.add(flying + " levels in the air instead of " + wanted);
        if (levels(level, shaft) != shaft.before()) wrong.add("the throw itself changed the world");
        if (!wrong.isEmpty()) problems.add(shaft.name() + ": " + String.join("; ", wrong));
    }

    /** Uses one bucket the way a client's click does, and looks at the whole inventory afterwards. */
    private static void use(ServerPlayer who, Shaft shaft, int units, boolean starts, List<String> wrong) {
        var full = bucket(shaft.liquid(), units);
        InteractionResult result = use(who, full.copy());
        var held = new ArrayList<ItemStack>();
        for (int i = 0; i < who.getInventory().getContainerSize(); i++)
            if (!who.getInventory().getItem(i).isEmpty()) held.add(who.getInventory().getItem(i));
        var wanted = starts && shaft.kind() != Kind.CREATIVE ? new ItemStack(Items.BUCKET) : full;
        if (held.size() != 1 || !ItemStack.matches(held.get(0), wanted) || who.getMainHandItem() != held.get(0)) wrong.add("the player holds " + held);
        if (result.consumesAction() != starts) wrong.add("the use answered " + result);
    }

    static InteractionResult use(ServerPlayer who, ItemStack stack) {
        who.getInventory().clearContent();
        who.getInventory().selected = 0;
        who.setItemInHand(InteractionHand.MAIN_HAND, stack);
        return who.gameMode.useItem(who, who.serverLevel(), stack, InteractionHand.MAIN_HAND);
    }

    private static AABB hall() { return new AABB(EDGE.east()).expandTowards(HALL - 1, 1 - HALL_HEIGHT, 0); }

    private static Iterable<BlockPos> hallBlocks() { return BlockPos.betweenClosed(EDGE.offset(1, 1 - HALL_HEIGHT, 0), EDGE.east(HALL)); }

    private static void throwOverEdge(ServerLevel level, List<String> problems) {
        for (var pos : BlockPos.betweenClosed(EDGE.offset(-1, -HALL_HEIGHT, -1), EDGE.offset(HALL + 1, 1, 1)))
            level.setBlock(pos, Blocks.BEDROCK.defaultBlockState(), QUIET);
        for (var pos : hallBlocks()) level.setBlock(pos, Blocks.AIR.defaultBlockState(), QUIET);
        dispense(level, EDGE, Direction.EAST, bucket(WATER, EDGE_UNITS), problems);
    }

    /** The drop waits whole at the end of the running chunk, over the restart too, and lands once the next one runs. */
    private static void checkEdge(ServerLevel level, boolean ended, List<String> problems) {
        var drops = level.getEntitiesOfClass(FallingCondensation.class, hall().inflate(1), Entity::isAlive);
        int placed = 0;
        for (var pos : hallBlocks()) if (level.getBlockState(pos).is(WATER)) placed += level.getFluidState(pos).getAmount();
        boolean waits = drops.size() == 1 && units(drops.getFirst()) == EDGE_UNITS && drops.getFirst().getBlockX() >> 4 == EDGE.getX() >> 4
            && drops.getFirst().getX() > EDGE.getX() + 2;
        if (ended ? !drops.isEmpty() || placed != EDGE_UNITS : !waits || placed != 0)
            problems.add("At the edge: " + placed + " levels placed, drops " + drops);
        if (level.hasChunk((EDGE.getX() >> 4) + (ended ? 4 : 3), EDGE.getZ() >> 4)) problems.add("The drop at the edge loaded a chunk");
    }

    private static void dispense(ServerLevel level, Shaft shaft, List<String> wrong) {
        dispense(level, shaft.at(10), Direction.DOWN, bucket(shaft.liquid(), shaft.units()), wrong);
    }

    private static void dispense(ServerLevel level, BlockPos pos, Direction facing, ItemStack bucket, List<String> wrong) {
        level.setBlock(pos, Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, facing), QUIET);
        var dispenser = (DispenserBlockEntity) level.getBlockEntity(pos);
        dispenser.setItem(0, bucket);
        level.getBlockState(pos).tick(level, pos, level.random); // what a redstone pulse schedules
        int items = 0;
        for (int i = 0; i < dispenser.getContainerSize(); i++) items += dispenser.getItem(i).getCount();
        if (items != 1 || !dispenser.getItem(0).is(Items.BUCKET)) wrong.add("the dispenser holds " + items + " items, first " + dispenser.getItem(0));
    }

    /** {@code restarted}: also the late throws have ended, and what the first run did is still exactly there. */
    static String check(ServerLevel level, boolean restarted, List<String> problems) {
        if (restarted && !opened) {
            opened = true;
            level.setChunkForced((EDGE.getX() >> 4) + 1, EDGE.getZ() >> 4, true);
            for (var shaft : SHAFTS) if (shaft.kind() == Kind.CLOSED_IN)
                for (int up = 5; up <= TOP; up++) level.setBlock(shaft.at(up), Blocks.AIR.defaultBlockState(), QUIET);
        }
        int landed = 0, returned = 0, kept = 0, waiting = 0, vapor = 0, fog = 0, lavaBack = 0, lateDrops = 1, lateUnits = EDGE_UNITS;
        for (var shaft : SHAFTS) {
            var wrong = new ArrayList<String>();
            boolean ended = restarted || !shaft.late() && shaft.kind() != Kind.CLOSED_IN;
            var drops = drops(level, shaft);
            int held = drops.stream().mapToInt(BucketFixture::units).sum(), waits = !ended && !shaft.late() ? 1 : 0;
            waiting += drops.size();
            if (drops.size() != waits || held != waits * shaft.units()) wrong.add(drops.size() + " drops there with " + held + " levels");
            int placed = levels(level, shaft) - shaft.before(), wanted = ended ? shaft.placed() : 0, back = ended ? shaft.returned() : 0;
            if (placed != wanted) wrong.add(placed + " levels placed instead of " + wanted);
            int[] gas = {gas(level, shaft, VAPOR), gas(level, shaft, FOG), gas(level, shaft, DUST)};
            if (gas[0] != (shaft.liquid() == WATER ? back : 0)) wrong.add(gas[0] + " vapor");
            if (gas[1] > 0 && (back == 0 || shaft.liquid() != LAVA)) wrong.add(gas[1] + " fog");
            if (gas[2] > 0) wrong.add(gas[2] + " dust");
            if (shaft.liquid() == LAVA) lavaBack += back;
            vapor += gas[0];
            fog += gas[1];
            if (shaft.late() || shaft.kind() == Kind.CLOSED_IN) {
                lateDrops++;
                lateUnits += shaft.units();
            }
            // Answers given before the restart are gone with the first server.
            if (shaft.late() == restarted && shaft.kind().starts() && shaft.kind() != Kind.NO_ROOM && shaft.kind() != Kind.CLOSED_IN
                && shaft.kind() != Kind.LIMIT) {
                var who = shaft.kind() == Kind.DISPENSER ? FakePlayerFactory.getMinecraft(level).getUUID() : THROWER.getId();
                String expected = describe(restarted || shaft.kind() == Kind.DISPENSER, who, Math.min(8, shaft.before() + shaft.units()));
                if (!expected.equals(asked.get(shaft.at(1)))) wrong.add("asked " + asked.get(shaft.at(1)) + " instead of " + expected);
            }
            if (!wrong.isEmpty()) problems.add(shaft.name() + ": " + String.join("; ", wrong));
            else if (!ended || !shaft.kind().starts()) kept++;
            else if (back > 0) returned++;
            else landed++;
        }
        // Default lavaRainCost: four fog units rain three levels. The fraction left over is still owed.
        int owed = owedParts(level);
        if (fog * 24 + owed != lavaBack * 32)
            problems.add(lavaBack + " levels of lava became " + fog + " fog with " + owed + "/24 owed instead of " + lavaBack * 4 / 3 + " with " + lavaBack * 32 % 24 + "/24");
        if (restarted && (loadedDrops != lateDrops || loadedUnits != lateUnits))
            problems.add(loadedDrops + " drops with " + loadedUnits + " levels were loaded instead of " + lateDrops + " with " + lateUnits);
        checkEdge(level, restarted, problems);
        problems.addAll(blind);
        problems.addAll(drifted);
        return "Bucket check: landed=" + landed + ", returned=" + returned + ", kept=" + kept + ", vapor=" + vapor + ", fog=" + fog
            + ", loaded=" + loadedDrops + ", waiting=" + waiting + ", problems=" + problems.size();
    }

    /** A survival player through the server's own join code, on a connection that goes nowhere. */
    static ServerPlayer player(MinecraftServer server) {
        if (player != null) return player;
        var cookie = CommonListenerCookie.createInitial(THROWER, false);
        var joined = new ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        channel = new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        server.getPlayerList().placeNewPlayer(connection, joined, cookie);
        if (joined.isFakePlayer()) throw new IllegalStateException("The test player counts as a machine");
        return player = joined;
    }

    /** A bucket with this many levels, partly filled ones the way Flowing Fluids makes them. */
    static ItemStack bucket(LiquidBlock liquid, int units) {
        var full = new ItemStack(liquid == WATER ? Items.WATER_BUCKET : Items.LAVA_BUCKET);
        if (units == 8) return full;
        try {
            for (var method : full.getItem().getClass().getMethods())
                if (method.getName().equals("ff$bucketOfAmount")) return (ItemStack) method.invoke(full.getItem(), full, units);
            throw new NoSuchMethodException("ff$bucketOfAmount");
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    static BlockState liquid(LiquidBlock liquid, int amount) {
        var fluid = (FlowingFluid) liquid.defaultBlockState().getFluidState().getType();
        return (amount == 8 ? fluid.getSource(false) : fluid.getFlowing(amount, false)).createLegacyBlock();
    }

    private static int levels(ServerLevel level, Shaft shaft) {
        int sum = 0;
        for (int up = 1; up <= TOP; up++) {
            var state = level.getBlockState(shaft.at(up));
            if (state.is(shaft.liquid())) sum += state.getFluidState().getAmount();
        }
        return sum;
    }

    private static List<FallingCondensation> drops(ServerLevel level, Shaft shaft) {
        return level.getEntitiesOfClass(FallingCondensation.class, new AABB(shaft.at(0)).inflate(1).expandTowards(0, TOP + 2, 0), Entity::isAlive);
    }

    private static int units(FallingCondensation drop) { return drop.saveWithoutId(new CompoundTag()).getInt("Units"); }

    private static int gas(ServerLevel level, Shaft shaft, String material) {
        int sum = 0;
        for (int up = 1; up <= TOP; up += 4) sum += WeatheringFixture.amountAndCapacity(level, shaft.at(up), material)[0];
        return sum;
    }

    private BucketFixture() { }
}
