package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.*;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Throwaway server check, copied into a build by check/instrument.py. Never part of a release. */
final class BucketCheck {
    static final String MODE = System.getProperty("bucketcheck", "");
    static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE, FLOOR = 80, TOP = 96, SIDE = 14;
    static final String VAPOR = "dynamicatmosphere:vapor", FOG = "dynamicatmosphere:nether_fog", DUST = "dynamicatmosphere:dust";
    static final Path STATE = Path.of("bucketcheck.json");
    static final LiquidBlock WATER = (LiquidBlock) Blocks.WATER, LAVA = (LiquidBlock) Blocks.LAVA;
    static final GameProfile GONE = new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000042"), "Gone");

    static final class Pit {
        String name;
        int x, z, before, wantPlaced, wantBack, drops, landTick = -1;
        LiquidBlock liquid = WATER;
        boolean done;
        String asker; // who must be asked about the landing
    }
    static final List<Pit> pits = new ArrayList<>();
    static final List<String> problems = new ArrayList<>();
    static final Set<BlockPos> denied = new HashSet<>();
    static final Map<BlockPos, String> asked = new HashMap<>();
    static boolean refuseEntity, refuseUse;
    static int ticks, stage, started;
    static ServerPlayer player;
    static EmbeddedChannel channel;

    static void fail(String text) { problems.add(text); if (problems.size() <= 80) say("PROBLEM " + text); }
    static void say(String text) { System.out.println("BUCKETCHECK " + text); }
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
        if (channel != null) channel.releaseOutbound();
        if (stage == 0) {
            check(LiquidPlacement.usesFlowingFluids(), "setter not found");
            for (int x = 0; x <= SIDE; x++) for (int z = 0; z <= SIDE; z++) level.setChunkForced(x, z, true);
            for (int x = 0; x <= 6; x++) for (int z = 0; z <= 2; z++) nether.setChunkForced(x, z, true);
            level.setChunkForced(60, 60, true);
            NeoForge.EVENT_BUS.addListener((EntityJoinLevelEvent e) -> { if (refuseEntity && e.getEntity() instanceof FallingCondensation) e.setCanceled(true); });
            NeoForge.EVENT_BUS.addListener((PlayerInteractEvent.RightClickItem e) -> { if (refuseUse) e.setCanceled(true); });
            NeoForge.EVENT_BUS.addListener((BlockEvent.EntityPlaceEvent e) -> {
                asked.put(e.getPos().immutable(), (e.getEntity() instanceof FakePlayer ? "stand-in " : "player ") + (e.getEntity() == null ? "nobody" : e.getEntity().getUUID()));
                if (denied.contains(e.getPos())) e.setCanceled(true);
            });
            player = join(server);
            stage = 1;
        } else if (stage == 1) {
            for (int x = 0; x <= SIDE; x++) for (int z = 0; z <= SIDE; z++) if (!p.bucketcheckReady(level, x, z)) return;
            for (int x = 0; x <= 6; x++) for (int z = 0; z <= 2; z++) if (!p.bucketcheckReady(nether, x, z)) return;
            if (ticks < 60 || !p.bucketcheckReady(level, 60, 60)) return;
            started = ticks;
            stage = 2;
            switch (MODE) {
                case "throw" -> { players(level); refusals(server, level); vanilla(level); dispensers(level); landings(level); rooms(level); voids(level); nether(nether); edge(level); }
                case "verify" -> verify(level);
                case "cost-pour", "cost-throw" -> shafts(level);
                default -> throw new IllegalStateException(MODE);
            }
            say("STARTED mode=" + MODE + " pits=" + pits.size());
        } else if (stage == 2) {
            int elapsed = ticks - started;
            if (MODE.startsWith("cost-")) { if (!cost(server, level, elapsed)) return; }
            else {
                watch(p, level, elapsed);
                if (MODE.equals("throw")) {
                    roomWatch(level, elapsed);
                    voidWatch(p, level);
                    netherWatch(p, nether, elapsed);
                    edgeWatch(level, elapsed);
                    if (elapsed == 896) hang(level);
                }
                if (elapsed < (MODE.equals("verify") ? 300 : 900)) return;
                for (var pit : pits) if (!pit.done && !pit.name.startsWith("saved")) fail(pit.name + ": still falling or waiting after " + elapsed + " ticks");
                if (MODE.equals("throw")) ends();
            }
            say("STATUS " + FallingCondensation.status());
            say("RESULT " + (problems.isEmpty() ? "PASS" : "FAIL " + problems.size()));
            stage = 3;
            server.saveEverything(false, true, true);
            server.halt(false);
        }
    }

    /** A real survival player through the server's own join code, on a connection that goes nowhere. */
    static ServerPlayer join(MinecraftServer server) {
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000007"), "Thrower"), false);
        var joined = new ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        channel = new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        server.getPlayerList().placeNewPlayer(connection, joined, cookie);
        joined.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        check(!joined.isFakePlayer(), "the test player counts as a machine");
        return joined;
    }

    // ---- shafts
    static Pit pit(ServerLevel level, String name, LiquidBlock liquid, int have, int placed) {
        var pit = new Pit();
        int n = pits.size();
        pit.name = name; pit.liquid = liquid; pit.before = have; pit.wantPlaced = placed;
        pit.x = 20 + n % 24 * 8; pit.z = 20 + n / 24 * 8;
        if (n / 24 > 9) throw new IllegalStateException("too many pits");
        for (var pos : BlockPos.betweenClosed(pit.x - 2, FLOOR - 2, pit.z - 2, pit.x + 2, TOP + 3, pit.z + 2))
            level.setBlock(pos, (pos.getX() == pit.x && pos.getZ() == pit.z && pos.getY() > FLOOR && pos.getY() <= TOP + 1
                ? Blocks.AIR : Blocks.BEDROCK).defaultBlockState(), QUIET);
        for (int up = 1, left = have; left > 0; up++, left -= 8) level.setBlock(at(pit, up), fluid(liquid, Math.min(8, left)), QUIET);
        pits.add(pit);
        return pit;
    }
    static BlockPos at(Pit pit, int up) { return new BlockPos(pit.x, FLOOR + up, pit.z); }
    static BlockState fluid(LiquidBlock liquid, int amount) { return FluidExchange.change(Blocks.AIR.defaultBlockState(), liquid, amount); }
    static String word(LiquidBlock liquid) { return liquid == WATER ? "water " : "lava "; }
    static ItemStack bucket(LiquidBlock liquid, int units) {
        var stack = new ItemStack(liquid == WATER ? Items.WATER_BUCKET : Items.LAVA_BUCKET);
        if (units < 8) try { // Flowing Fluids' own way to fill one partly
            for (var m : stack.getItem().getClass().getMethods()) if (m.getName().equals("ff$bucketOfAmount")) stack = (ItemStack) m.invoke(stack.getItem(), stack, units);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        if (BucketThrow.units(stack) != units) throw new IllegalStateException("bucket of " + units + " holds " + BucketThrow.units(stack));
        return stack;
    }
    static void stand(ServerLevel level, Pit pit, int up, float pitch) { player.absMoveTo(pit.x + 0.5, FLOOR + up, pit.z + 0.5, 0, pitch); }
    static InteractionResult use(ServerPlayer who, ItemStack stack) {
        who.getInventory().clearContent();
        who.getInventory().selected = 0;
        who.setItemInHand(InteractionHand.MAIN_HAND, stack);
        return who.gameMode.useItem(who, who.serverLevel(), stack, InteractionHand.MAIN_HAND);
    }
    static List<ItemStack> held(ServerPlayer who) {
        var all = new ArrayList<ItemStack>();
        for (int i = 0; i < who.getInventory().getContainerSize(); i++) if (!who.getInventory().getItem(i).isEmpty()) all.add(who.getInventory().getItem(i));
        return all;
    }
    static boolean onlyEmpty(ServerPlayer who) { var all = held(who); return all.size() == 1 && all.get(0).is(Items.BUCKET) && all.get(0).getCount() == 1 && who.getMainHandItem().is(Items.BUCKET); }
    static boolean only(ServerPlayer who, ItemStack same) { var all = held(who); return all.size() == 1 && ItemStack.matches(all.get(0), same); }
    static int levels(ServerLevel level, Pit pit) {
        int sum = 0;
        for (int y = FLOOR; y <= TOP + 1; y++) {
            var state = level.getBlockState(new BlockPos(pit.x, y, pit.z));
            if (state.is(pit.liquid)) sum += state.getFluidState().getAmount();
        }
        return sum;
    }
    static List<FallingCondensation> drops(ServerLevel level, int x, int z) {
        return level.getEntitiesOfClass(FallingCondensation.class, new AABB(x - 1, level.getMinBuildHeight() - 20, z - 1, x + 2, 320, z + 2));
    }
    static int gas(ForgeAtmospherePrototype p, ServerLevel level, String material, int x, int z, int low, int high) {
        int sum = 0;
        for (int y = Math.floorDiv(low, 4); y <= Math.floorDiv(high, 4); y++) sum += p.bucketcheckAmount(level, material, x, y * 4, z);
        return sum;
    }
    static void flying(ServerLevel level, Pit pit, int... units) {
        var now = drops(level, pit.x, pit.z);
        check(now.size() == units.length, pit.name + ": " + now.size() + " drops, wanted " + units.length);
        for (int i = 0; i < Math.min(units.length, now.size()); i++) check(now.get(i).load().units() == units[i], pit.name + ": drop holds " + now.get(i).load().units());
        check(levels(level, pit) == pit.before, pit.name + ": the world changed at the throw");
        pit.drops = units.length;
    }

    static void players(ServerLevel level) {
        String me = "player " + player.getUUID();
        for (var liquid : List.of(WATER, LAVA)) for (int units = 1; units <= 8; units++) for (int have : new int[] {0, 6}) {
            var pit = pit(level, "survival " + word(liquid) + units + " onto " + have, liquid, have, units);
            pit.asker = me;
            stand(level, pit, 9, 90);
            var result = use(player, bucket(liquid, units));
            check(result.consumesAction(), pit.name + ": " + result);
            check(onlyEmpty(player), pit.name + ": holds " + held(player));
            flying(level, pit, units);
        }
        var up = pit(level, "straight up into a ceiling", WATER, 0, 7);
        stand(level, up, 9, -90);
        use(player, bucket(WATER, 7));
        flying(level, up, 7);
        var two = pit(level, "two throws together", WATER, 6, 10);
        stand(level, two, 9, 90);
        use(player, bucket(WATER, 5));
        use(player, bucket(WATER, 5));
        flying(level, two, 5, 5);
        player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
        for (var liquid : List.of(WATER, LAVA)) for (int units : new int[] {3, 8}) {
            var pit = pit(level, "creative " + word(liquid) + units, liquid, 6, units);
            stand(level, pit, 9, 90);
            var full = bucket(liquid, units);
            check(use(player, full.copy()).consumesAction(), pit.name);
            check(only(player, full), pit.name + ": holds " + held(player));
            flying(level, pit, units);
        }
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
    }

    // ---- throws that must change nothing
    static void nothing(ServerLevel level, String name, Consumer<Pit> prepare) {
        for (var liquid : List.of(WATER, LAVA)) {
            var pit = pit(level, name + " " + word(liquid), liquid, 6, 0);
            stand(level, pit, 9, 90);
            prepare.accept(pit);
            var full = bucket(liquid, 5);
            var result = use(player, full.copy());
            check(!result.consumesAction(), pit.name + ": " + result);
            check(only(player, full), pit.name + ": holds " + held(player));
            flying(level, pit);
            refuseEntity = refuseUse = false;
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        }
    }
    static void refusals(MinecraftServer server, ServerLevel level) {
        nothing(level, "eye in a wall", pit -> level.setBlock(at(pit, 10), Blocks.GLASS.defaultBlockState(), QUIET));
        nothing(level, "drop refused by a mod", pit -> refuseEntity = true);
        nothing(level, "use refused by a mod", pit -> refuseUse = true);
        nothing(level, "adventure", pit -> player.gameMode.changeGameModeForPlayer(GameType.ADVENTURE));
        config(true, true, Math.max(1, FallingCondensation.liveThrown(level)), () -> nothing(level, "over the limit", pit -> { }));
        // real spawn protection of a dedicated server, radius 3
        server.getPlayerList().op(new GameProfile(UUID.randomUUID(), "Operator"));
        nothing(level, "inside spawn protection", pit -> level.setDefaultSpawnPos(at(pit, 9), 0));
        var land = pit(level, "lands in spawn protection", WATER, 0, 0);
        level.setDefaultSpawnPos(at(land, 9), 0);
        check(server.isUnderSpawnProtection(level, at(land, 1), player), "spawn protection is not on");
        check(BucketThrow.send(level, Vec3.atCenterOf(at(land, 9)), Vec3.ZERO, WATER, 6, player.getGameProfile()), land.name);
        land.wantBack = 6;
        flying(level, land, 6);
    }

    // ---- uses that stay as they were
    static void vanilla(ServerLevel level) {
        var pour = pit(level, "sneaking pours", WATER, 0, 5);
        stand(level, pour, 1, 90);
        player.setShiftKeyDown(true);
        use(player, bucket(WATER, 5));
        player.setShiftKeyDown(false);
        check(drops(level, pour.x, pour.z).isEmpty() && levels(level, pour) == 5 && onlyEmpty(player), pour.name + ": " + levels(level, pour) + " " + held(player));
        var off = pit(level, "switched off", LAVA, 0, 5);
        stand(level, off, 1, 90);
        config(false, true, 256, () -> use(player, bucket(LAVA, 5)));
        check(drops(level, off.x, off.z).isEmpty() && levels(level, off) == 5 && onlyEmpty(player), off.name + ": " + levels(level, off));
        var slab = Blocks.STONE_SLAB.defaultBlockState();
        var log = pit(level, "full bucket waterlogs", WATER, 0, 0);
        level.setBlock(at(log, 1), slab, QUIET);
        stand(level, log, 2, 90);
        use(player, bucket(WATER, 8));
        check(level.getBlockState(at(log, 1)).getValue(BlockStateProperties.WATERLOGGED) && drops(level, log.x, log.z).isEmpty() && onlyEmpty(player), log.name + ": " + level.getBlockState(at(log, 1)));
        var part = pit(level, "part bucket over a slab", WATER, 0, 5);
        level.setBlock(at(part, 1), slab, QUIET);
        stand(level, part, 2, 90);
        use(player, bucket(WATER, 5));
        flying(level, part, 5);
        var pick = pit(level, "picking up", WATER, 8, -8);
        stand(level, pick, 2, 90);
        use(player, new ItemStack(Items.BUCKET));
        check(player.getMainHandItem().is(Items.WATER_BUCKET) && BucketThrow.units(player.getMainHandItem()) == 8 && drops(level, pick.x, pick.z).isEmpty(), pick.name + ": " + held(player));
        var fish = pit(level, "fish bucket", WATER, 0, 0);
        stand(level, fish, 9, 90); // too far to pour, so nothing at all happens
        use(player, new ItemStack(Items.COD_BUCKET));
        check(player.getMainHandItem().is(Items.COD_BUCKET) && drops(level, fish.x, fish.z).isEmpty(), fish.name);
        var pot = pit(level, "cauldron", WATER, 0, 0);
        level.setBlock(at(pot, 1), Blocks.CAULDRON.defaultBlockState(), QUIET);
        stand(level, pot, 2, 90);
        player.getInventory().clearContent();
        var full = bucket(WATER, 8);
        player.setItemInHand(InteractionHand.MAIN_HAND, full);
        player.gameMode.useItemOn(player, level, full, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at(pot, 1)), Direction.UP, at(pot, 1), false));
        check(level.getBlockState(at(pot, 1)).is(Blocks.WATER_CAULDRON) && drops(level, pot.x, pot.z).isEmpty() && onlyEmpty(player), pot.name);
        var machine = pit(level, "machine player pours", WATER, 0, 8);
        var fake = FakePlayerFactory.get(level, GONE);
        fake.absMoveTo(machine.x + 0.5, FLOOR + 1, machine.z + 0.5, 0, 90);
        use(fake, bucket(WATER, 8));
        check(drops(level, machine.x, machine.z).isEmpty() && levels(level, machine) == 8, machine.name + ": " + levels(level, machine));
    }

    // ---- dispensers
    static DispenserBlockEntity dispenser(ServerLevel level, Pit pit, int up, ItemStack stack) {
        level.setBlock(at(pit, up), Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.DOWN), QUIET);
        var be = (DispenserBlockEntity) level.getBlockEntity(at(pit, up));
        be.setItem(0, stack);
        level.getBlockState(at(pit, up)).tick(level, at(pit, up), level.random); // what a redstone pulse schedules
        return be;
    }
    static boolean onlyEmpty(DispenserBlockEntity be) {
        int items = 0;
        for (int i = 0; i < be.getContainerSize(); i++) items += be.getItem(i).getCount();
        return items == 1 && be.getItem(0).is(Items.BUCKET);
    }
    static void dispensers(ServerLevel level) {
        for (var liquid : List.of(WATER, LAVA)) for (int units : new int[] {3, 8}) {
            var pit = pit(level, "dispenser " + word(liquid) + units + " onto 6", liquid, 6, units);
            pit.asker = "stand-in " + FakePlayerFactory.getMinecraft(level).getUUID();
            var be = dispenser(level, pit, 10, bucket(liquid, units));
            check(onlyEmpty(be), pit.name + ": holds " + be.getItem(0));
            flying(level, pit, units);
        }
        var refused = pit(level, "dispenser drop refused", WATER, 0, 0);
        refuseEntity = true;
        var full = bucket(WATER, 5);
        var be = dispenser(level, refused, 10, full.copy());
        refuseEntity = false;
        check(ItemStack.matches(be.getItem(0), full), refused.name + ": holds " + be.getItem(0));
        check(level.getEntitiesOfClass(ItemEntity.class, new AABB(at(refused, 5)).inflate(1, 8, 1)).isEmpty(), refused.name + ": threw an item");
        flying(level, refused);
        var wet = pit(level, "dispenser over water fills it", WATER, 6, 2);
        be = dispenser(level, wet, 2, bucket(WATER, 3));
        check(drops(level, wet.x, wet.z).isEmpty() && levels(level, wet) == 8, wet.name + ": " + levels(level, wet) + " left " + be.getItem(0));
        var off = pit(level, "dispensers switched off", WATER, 0, 8);
        config(true, false, 256, () -> dispenser(level, off, 2, bucket(WATER, 8)));
        check(drops(level, off.x, off.z).isEmpty() && levels(level, off) == 8, off.name + ": " + levels(level, off));
    }

    // ---- landings that can't, or only partly
    static void landings(ServerLevel level) {
        for (var liquid : List.of(WATER, LAVA)) {
            int three = liquid == WATER ? 3 : 4, six = liquid == WATER ? 6 : 8, eight = liquid == WATER ? 8 : 10;
            var no = pit(level, word(liquid) + "not allowed to land", liquid, 0, 0);
            for (int up = 1; up < 16; up++) denied.add(at(no, up));
            stand(level, no, 9, 90);
            use(player, bucket(liquid, 8));
            flying(level, no, 8);
            no.wantBack = eight;
            var half = pit(level, word(liquid) + "allowed in one block only", liquid, 6, 2);
            denied.add(at(half, 2));
            stand(level, half, 9, 90);
            use(player, bucket(liquid, 5));
            flying(level, half, 5);
            half.wantBack = three;
            var full = pit(level, word(liquid) + "no room", liquid, 0, 0);
            for (int up = 1; up <= 4; up++) level.setBlock(at(full, up), Blocks.LIGHT.defaultBlockState(), QUIET);
            stand(level, full, 9, 90);
            use(player, bucket(liquid, 6));
            flying(level, full, 6);
            full.wantBack = six;
        }
        var gone = pit(level, "thrower left the server", WATER, 0, 4);
        gone.asker = "stand-in " + GONE.getId();
        BucketThrow.send(level, Vec3.atCenterOf(at(gone, 9)), Vec3.ZERO, WATER, 4, GONE);
        flying(level, gone, 4);
        check(!BucketThrow.send(level, new Vec3(9000, 100, 9000), Vec3.ZERO, WATER, 4, null), "threw in an unloaded chunk");
        check(!level.hasChunkAt(new BlockPos(9000, 100, 9000)), "a throw loaded a chunk");
    }
    static void config(boolean on, boolean dispensers, int max, Runnable body) {
        try {
            var now = DynamicAtmosphereServerConfig.snapshot();
            var parts = DynamicAtmosphereServerConfig.Snapshot.class.getRecordComponents();
            var values = new Object[parts.length];
            var types = new Class<?>[parts.length];
            for (int i = 0; i < parts.length; i++) {
                types[i] = parts[i].getType();
                var get = parts[i].getAccessor(); get.setAccessible(true);
                values[i] = types[i] == DynamicAtmosphereServerConfig.BucketThrowing.class ? new DynamicAtmosphereServerConfig.BucketThrowing(on, dispensers, 0.75, max) : get.invoke(now);
            }
            var make = DynamicAtmosphereServerConfig.Snapshot.class.getDeclaredConstructor(types); make.setAccessible(true);
            DynamicAtmosphereServerConfig.runWithSnapshot((DynamicAtmosphereServerConfig.Snapshot) make.newInstance(values), body);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    static void watch(ForgeAtmospherePrototype p, ServerLevel level, int elapsed) {
        for (var pit : pits) {
            if (pit.done || pit.name.startsWith("saved")) continue;
            for (var drop : drops(level, pit.x, pit.z)) if (drop.getY() > FLOOR + 5 && pit.drops == 1 && levels(level, pit) != pit.before && !pit.name.contains("together"))
                fail(pit.name + ": liquid in the shaft while the drop is at " + drop.getY());
            if (!drops(level, pit.x, pit.z).isEmpty()) continue;
            pit.done = true;
            pit.landTick = elapsed;
            int placed = levels(level, pit) - pit.before, back = gas(p, level, pit.liquid == WATER ? VAPOR : FOG, pit.x, pit.z, FLOOR, TOP + 8);
            if (placed != pit.wantPlaced) fail(pit.name + ": placed " + placed + " wanted " + pit.wantPlaced);
            if (back != pit.wantBack && pit.drops == 0) say("NOTE " + pit.name + ": gas " + back + " without any throw"); // the mod's own water rules
            else if (back != pit.wantBack) fail(pit.name + ": gave back " + back + " wanted " + pit.wantBack);
            int dust = gas(p, level, DUST, pit.x, pit.z, FLOOR, TOP + 8);
            if (dust != 0) fail(pit.name + ": raised dust " + dust);
            if (pit.asker != null) {
                String who = asked.get(at(pit, 1));
                if (!pit.asker.equals(who)) fail(pit.name + ": asked for " + who + " wanted " + pit.asker);
            }
        }
        if (elapsed == 295 || elapsed == 895) say("LANDED " + pits.stream().filter(pit -> pit.done).count() + " of " + pits.size());
    }

    // ---- level throws in four directions, in closed rooms
    static final int RZ = 130;
    static final boolean[] roomDone = new boolean[4];
    static BlockPos roomAt(int n) { return new BlockPos(40 + n * 28, FLOOR + 1, RZ); }
    static void rooms(ServerLevel level) {
        for (int n = 0; n < 4; n++) {
            var mid = roomAt(n);
            for (var pos : BlockPos.betweenClosed(mid.offset(-13, -2, -13), mid.offset(13, 6, 13))) {
                boolean open = Math.abs(pos.getX() - mid.getX()) <= 11 && Math.abs(pos.getZ() - mid.getZ()) <= 11 && pos.getY() > FLOOR && pos.getY() < FLOOR + 6;
                level.setBlock(pos, (open ? Blocks.AIR : Blocks.BEDROCK).defaultBlockState(), QUIET);
            }
            player.absMoveTo(mid.getX() + 0.5, mid.getY(), mid.getZ() + 0.5, n * 90, 0);
            check(use(player, bucket(n % 2 == 0 ? WATER : LAVA, 8 - n)).consumesAction() && onlyEmpty(player), "room " + n);
        }
    }
    static void roomWatch(ServerLevel level, int elapsed) {
        for (int n = 0; n < 4; n++) {
            var mid = roomAt(n);
            var box = new AABB(mid).inflate(12, 6, 12);
            if (roomDone[n] || !level.getEntitiesOfClass(FallingCondensation.class, box).isEmpty()) continue;
            roomDone[n] = true;
            int sum = 0; double ahead = 0, aside = 0;
            var way = Direction.fromYRot(n * 90);
            for (var pos : BlockPos.betweenClosed(mid.offset(-11, 0, -11), mid.offset(11, 4, 11))) {
                int here = level.getFluidState(pos).getAmount();
                sum += here;
                var d = pos.subtract(mid);
                ahead += here * (d.getX() * way.getStepX() + d.getZ() * way.getStepZ());
                aside += here * Math.abs(d.getX() * way.getStepZ() + d.getZ() * way.getStepX());
            }
            say(String.format(Locale.ROOT, "ROOM %s levels %d landed %.1f blocks ahead, %.1f aside, after %d ticks", way, sum, ahead / sum, aside / sum, elapsed));
            check(sum == 8 - n, "room " + n + " holds " + sum);
            check(ahead / sum > 4 && aside / sum < 1, "room " + n + " landed in the wrong place");
        }
    }

    // ---- holes through the world
    static final int[] voidBack = new int[2];
    static void voids(ServerLevel level) {
        for (int n = 0; n < 2; n++) {
            int x = 36 + n * 16, z = 190, low = level.getMinBuildHeight();
            for (int y = low; y < low + 12; y++) level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), QUIET);
            for (int y = low + 4; y < low + 12; y++) for (var side : Direction.Plane.HORIZONTAL) level.setBlock(new BlockPos(x, y, z).relative(side), Blocks.BEDROCK.defaultBlockState(), QUIET);
            check(BucketThrow.send(level, new Vec3(x + 0.5, low + 8.5, z + 0.5), Vec3.ZERO, n == 0 ? WATER : LAVA, 8, null), "void " + n);
        }
    }
    static void voidWatch(ForgeAtmospherePrototype p, ServerLevel level) {
        for (int n = 0; n < 2; n++) voidBack[n] = Math.max(voidBack[n], gas(p, level, n == 0 ? VAPOR : FOG, 36 + n * 16, 190, level.getMinBuildHeight(), level.getMinBuildHeight() + 11));
    }

    // ---- the Nether
    static final int NY = 60;
    static int netherVapor;
    static BlockPos netherRoom(int n) { return new BlockPos(20 + n * 24, NY, 20); }
    static void nether(ServerLevel level) {
        for (int n = 0; n < 3; n++) {
            var mid = netherRoom(n);
            for (var pos : BlockPos.betweenClosed(mid.offset(-11, -3, -8), mid.offset(11, 10, 8))) {
                boolean open = Math.abs(pos.getX() - mid.getX()) <= 9 && Math.abs(pos.getZ() - mid.getZ()) <= 6 && pos.getY() >= NY && pos.getY() < NY + 8;
                level.setBlock(pos, (open ? Blocks.AIR : Blocks.BEDROCK).defaultBlockState(), QUIET);
            }
        }
        check(BucketThrow.send(level, Vec3.atCenterOf(netherRoom(2).above(4)), Vec3.ZERO, WATER, 5, null), "water drop in the Nether");
    }
    static int netherLevels(ServerLevel level, int n) {
        int sum = 0;
        for (var pos : BlockPos.betweenClosed(netherRoom(n).offset(-9, 0, -6), netherRoom(n).offset(9, 7, 6))) sum += level.getFluidState(pos).getAmount();
        return sum;
    }
    static boolean netherThrown, netherDone;
    static void netherWatch(ForgeAtmospherePrototype p, ServerLevel level, int elapsed) {
        int vapor = 0;
        var mid = netherRoom(2);
        for (int x = -12; x <= 12; x += 4) for (int z = -8; z <= 8; z += 4) for (int y = -4; y <= 12; y += 4) vapor += p.bucketcheckAmount(level, VAPOR, mid.getX() + x, NY + y, mid.getZ() + z);
        netherVapor = Math.max(netherVapor, vapor);
        if (netherLevels(level, 2) != 0) fail("water in the Nether");
        if (elapsed == 500) {
            var home = netherRoom(0);
            player.teleportTo(level, home.getX() + 0.5, NY, home.getZ() + 0.5, 0, 90);
            use(player, bucket(WATER, 8));
            check(FallingCondensation.liveThrown(level) == 0 && netherLevels(level, 0) == 0, "a water bucket was thrown in the Nether");
            say("NETHER WATER BUCKET left " + held(player));
            home = netherRoom(1);
            player.absMoveTo(home.getX() + 0.5, NY, home.getZ() + 0.5, -90, 0);
            check(use(player, bucket(LAVA, 8)).consumesAction() && onlyEmpty(player) && FallingCondensation.liveThrown(level) == 1, "lava throw in the Nether");
            netherThrown = true;
        } else if (netherThrown && !netherDone && FallingCondensation.liveThrown(level) == 0) {
            netherDone = true;
            check(netherLevels(level, 1) == 8, "Nether lava " + netherLevels(level, 1));
        }
    }

    // ---- a chunk that stops running with a throw in it
    static int edgeState;
    static double edgeX;
    static void edge(ServerLevel level) {
        check(BucketThrow.send(level, new Vec3(972, 250, 968.5), new Vec3(1.9, 0, 0), WATER, 7, player.getGameProfile()), "edge throw");
        check(!level.isPositionEntityTicking(new BlockPos(978, 250, 968)), "the next chunk already runs");
    }
    static List<FallingCondensation> edgeDrops(ServerLevel level) { return level.getEntitiesOfClass(FallingCondensation.class, new AABB(940, -70, 940, 1180, 330, 1000)); }
    static void edgeWatch(ServerLevel level, int elapsed) {
        var drops = edgeDrops(level);
        if (elapsed == 20) edgeX = drops.isEmpty() ? -1 : drops.get(0).getX();
        if (elapsed == 150) {
            check(drops.size() == 1 && drops.get(0).load().units() == 7 && drops.get(0).getX() == edgeX && edgeX < 976, "edge drop " + drops);
            check(!level.isPositionEntityTicking(new BlockPos(978, 250, 968)) && level.getChunkSource().getChunkNow(64, 60) == null, "the throw loaded chunks");
            level.setChunkForced(60, 60, false);
        }
        if (elapsed == 400) {
            check(level.getChunkSource().getChunkNow(60, 60) == null && drops.isEmpty(), "chunk still loaded");
            for (int x = 60; x <= 72; x++) level.setChunkForced(x, 60, true);
        }
        if (elapsed > 400 && edgeState == 0 && !drops.isEmpty()) { edgeState = 1; check(drops.size() == 1 && drops.get(0).load().units() == 7, "loaded again as " + drops); }
        if (edgeState == 1 && drops.isEmpty()) {
            edgeState = 2;
            int sum = 0;
            for (var pos : BlockPos.betweenClosed(960, -64, 960, 1167, -50, 975)) sum += level.getFluidState(pos).getAmount();
            say("EDGE landed at " + elapsed + " levels " + sum);
            check(sum == 7, "edge throw landed " + sum);
        }
    }

    static void ends() {
        check(voidBack[0] == 8 && voidBack[1] == 10, "void gave back " + voidBack[0] + " and " + voidBack[1]);
        check(netherVapor == 5, "Nether water drop gave back " + netherVapor);
        check(netherDone, "Nether lava never landed");
        check(edgeState == 2, "edge throw state " + edgeState);
        for (int n = 0; n < 4; n++) check(roomDone[n], "room " + n + " never landed");
    }

    // ---- save in midair, load again
    static void hang(ServerLevel level) throws Exception {
        var saved = new JsonArray();
        for (int n = 0; n < 16; n++) {
            var pit = pit(level, "saved " + n, n % 2 == 0 ? WATER : LAVA, 6, n / 2 + 1);
            check(BucketThrow.send(level, Vec3.atCenterOf(at(pit, 15)), Vec3.ZERO, pit.liquid, pit.wantPlaced, GONE), pit.name);
            saved.add(pits.size() - 1);
        }
        Files.writeString(STATE, saved.toString());
    }
    static void verify(ServerLevel level) throws Exception {
        for (var e : JsonParser.parseString(Files.readString(STATE)).getAsJsonArray()) {
            int n = e.getAsInt();
            var pit = new Pit();
            pit.name = "loaded " + n; pit.wantPlaced = pits.size() / 2 + 1; pit.liquid = pits.size() % 2 == 0 ? WATER : LAVA; pit.before = 6;
            pit.x = 20 + n % 24 * 8; pit.z = 20 + n / 24 * 8;
            pit.asker = "stand-in " + GONE.getId();
            pits.add(pit);
            var drops = drops(level, pit.x, pit.z);
            int found = levels(level, pit) + drops.stream().mapToInt(drop -> drop.load().units()).sum();
            say("LOADED " + pit.name + " drops " + drops.size() + " levels " + found);
            check(found == 6 + pit.wantPlaced, pit.name + " came back with " + found);
        }
        // Loading takes 60 ticks, so some may have landed before this looked: those were asked about all the same.
    }

    // ---- cost: the same buckets poured or thrown by the same player in the same places
    static final int SHAFTS = 144, WINDOW = 1200;
    static final List<int[]> shafts = new ArrayList<>();
    static final String[] PHASES = {"warmup", "idle", "burst", "steady", "settle"};
    static int made, refused, most;
    static long useNanos;
    static final List<Long> times = new ArrayList<>();
    static void shafts(ServerLevel level) {
        for (int n = 0; n < SHAFTS; n++) shafts.add(new int[] {20 + n % 12 * 16, 20 + n / 12 * 16});
        for (var s : shafts) for (var pos : BlockPos.betweenClosed(s[0] - 1, FLOOR - 1, s[1] - 1, s[0] + 4, FLOOR + 10, s[1] + 4)) {
            boolean open = pos.getX() >= s[0] && pos.getX() < s[0] + 4 && pos.getZ() >= s[1] && pos.getZ() < s[1] + 4 && pos.getY() >= FLOOR && pos.getY() < FLOOR + 10;
            level.setBlock(pos, (open ? Blocks.AIR : Blocks.BEDROCK).defaultBlockState(), QUIET);
        }
    }
    static void one(int n) {
        var s = shafts.get(n % SHAFTS);
        player.absMoveTo(s[0] + 1.5, FLOOR + 2.5, s[1] + 1.5, 0, 90);
        var stack = bucket(WATER, 8);
        player.setShiftKeyDown(MODE.equals("cost-pour"));
        long began = System.nanoTime();
        boolean ok = use(player, stack).consumesAction();
        useNanos += System.nanoTime() - began;
        if (ok) made++; else refused++;
    }
    static boolean cost(MinecraftServer server, ServerLevel level, int elapsed) {
        int now = elapsed / WINDOW, t = elapsed % WINDOW;
        if (t == 0) {
            if (now > 0) {
                var sorted = times.stream().sorted().toList();
                say("COST " + MODE + " " + PHASES[now - 1] + " made " + made + " refused " + refused + String.format(Locale.ROOT,
                    " server tick mean %.3f ms p99 %.3f ms max %.3f ms, uses %.1f us each, most drops at once %d", sorted.stream().mapToLong(v -> v).average().orElse(0) / 1e6,
                    sorted.get(sorted.size() * 99 / 100) / 1e6, sorted.get(sorted.size() - 1) / 1e6, made == 0 ? 0 : useNanos / 1e3 / made, most));
                if (now == 4) check(made == 4 * WINDOW, "made " + made);
            }
            made = refused = most = 0; useNanos = 0; times.clear();
            if (now == PHASES.length) {
                long units = 0;
                for (var s : shafts) for (var pos : BlockPos.betweenClosed(s[0], FLOOR, s[1], s[0] + 3, FLOOR + 9, s[1] + 3)) units += level.getFluidState(pos).getAmount();
                say("COST " + MODE + " water levels at the end " + units);
                return true;
            }
        }
        if (now == 0 && t % 10 == 0) one(t / 10);
        if (now == 2 && t == 100) for (int n = 0; n < SHAFTS; n++) one(n);
        if (now == 3) for (int i = 0; i < 4; i++) one(t * 4 + i);
        most = Math.max(most, FallingCondensation.liveThrown(level));
        if (t % 100 == 99) for (long time : server.getTickTimesNanos()) times.add(time);
        return false;
    }
}
