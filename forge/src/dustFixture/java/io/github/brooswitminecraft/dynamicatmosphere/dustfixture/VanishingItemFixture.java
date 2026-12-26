package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import io.github.brooswitminecraft.dynamicdespawn.api.ShortLivedDrops;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/**
 * Test-only cells for this fixture's own {@code test_items} rule: two slime blocks for 32 units, gone after
 * 200 ticks, at most three such drops around. Slime blocks, because Dynamic Despawn puts an ordinary one down
 * as a block when it expires, as the gold block beside the cells shows. The numbers here repeat
 * {@code test_items.json}. {@code switched_off.json} would drop gold in every cell.
 */
final class VanishingItemFixture {
    private static final String MATERIAL = "dynamicatmosphere_dust_fixture:item_gas";
    private static final int COST = 32, COUNT = 2, LIFETIME = 200, LIMIT = 3, STEP = 8, ORDINARY = 5;
    /** Closed cells above the items, with enough gas to grow a plant and too little to settle: work due in their chunks. */
    private static final String GROWTH = "dynamicatmosphere:exhaust";
    private static final int GROWTH_START = 24, GROWTH_CELLS = 18;
    private static final String TICKS = DustFixtureMod.MOD_ID + ":ticks";
    private static final BlockPos ORIGIN = new BlockPos(160, 0, 240);
    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), WEB = Blocks.COBWEB.defaultBlockState(),
        BEDROCK = Blocks.BEDROCK.defaultBlockState(), HOPPER = Blocks.HOPPER.defaultBlockState();
    /** {@code spots} floor blocks an item can lie on, and enough gas for {@code drops} of them. */
    private record Cell(String name, int spots, int drops) { }
    private static final List<Cell> CELLS = List.of(new Cell("one drop", 8, 1), new Cell("more than fit at once", 8, 4),
        new Cell("all on one spot", 1, 3), new Cell("beside an ordinary drop", 1, 3), new Cell("picked up", 1, 1),
        new Cell("into a hopper", 1, 1), new Cell("refused", 8, 0), new Cell("no floor", 0, 0), new Cell("too thin", 8, 0));

    private static final List<String> events = new ArrayList<>();
    static int dropped, vanished, loaded, unloaded, taken, stored, refused;

    private static BlockPos origin(int cell) { return ORIGIN.offset(cell * STEP, 0, 0); }

    private static BlockPos growthOrigin(int i) { return ORIGIN.offset(i % 9 * STEP, STEP + i / 9 * STEP, 0); }

    private static AABB inside(int cell) { return new AABB(origin(cell)).expandTowards(3, 3, 3); }

    /** Where an ordinary gold block lies that is about to expire. */
    private static BlockPos ordinaryGold() { return origin(CELLS.size()); }

    private static boolean shortLived(ItemEntity item) {
        return ModList.get().isLoaded("dynamicdespawn") && ShortLivedDrops.isShortLived(item);
    }

    private static int ticksLeft(ItemEntity item) { return item.lifespan - item.getAge(); }

    /** Bedrock floor and air above for each spot, cobweb elsewhere, and two open floors above with nothing to lie on. */
    private static BlockState[] room(Cell cell) {
        var room = new BlockState[64];
        for (int i = 0; i < 16; i++) {
            boolean spot = i < cell.spots();
            room[i] = spot ? BEDROCK : WEB;
            room[16 + i] = spot ? AIR : WEB;
            room[32 + i] = room[48 + i] = AIR;
        }
        if (cell.name().equals("into a hopper")) {
            room[1] = HOPPER;
            room[17] = AIR;
        }
        return room;
    }

    private static int capacity(Cell cell) { return 8 * (int) Arrays.stream(room(cell)).filter(BlockState::isAir).count(); }

    /** The least that pays for all the drops, one unit too little for another. */
    private static int start(Cell cell) {
        int half = capacity(cell) / 2;
        return cell.name().equals("no floor") || cell.name().equals("refused") ? half + COST : half - 1 + cell.drops() * COST;
    }

    /** Looks without loading a chunk, unlike the other commands. */
    static String state(ServerLevel level) {
        int chunks = 0;
        for (int i = 0; i < CELLS.size(); i++)
            if (level.getChunkSource().getChunkNow(origin(i).getX() >> 4, origin(i).getZ() >> 4) != null) chunks++;
        return "chunks=" + chunks + " lying=" + (dropped + loaded - vanished - taken - stored - unloaded) + " unloaded=" + unloaded;
    }

    static boolean ready(ServerLevel level) {
        for (int i = 0; i < CELLS.size(); i++) if (level.getChunkSource().getChunkNow(origin(i).getX() >> 4, origin(i).getZ() >> 4) == null
            || !level.isPositionEntityTicking(origin(i))
            || WeatheringFixture.amountAndCapacity(level, origin(i).above(3 * STEP), MATERIAL)[1] == 0) return false;
        return true;
    }

    static int place(ServerLevel level) throws java.io.IOException {
        if (LayerExchangeFixture.reaches(level, ORIGIN.getZ() - 4)) throw new IllegalStateException("The layer cells reach into the item cells");
        for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-4, -4, -4), ORIGIN.offset(CELLS.size() * STEP + 4, 3 * STEP - 1, STEP)))
            level.setBlock(pos, BEDROCK, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        for (int c = 0; c < CELLS.size(); c++) {
            var cell = CELLS.get(c);
            level.getEntitiesOfClass(ItemEntity.class, inside(c)).forEach(Entity::discard);
            for (int i = 0; i < 64; i++) level.setBlock(at(c, i), room(cell)[i], Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            if (level.getBlockEntity(at(c, 1)) instanceof HopperBlockEntity hopper) hopper.clearContent();
            int[] gas = WeatheringFixture.amountAndCapacity(level, origin(c), MATERIAL);
            if (gas[1] != capacity(cell)) throw new IllegalStateException(cell.name() + " holds " + gas[1]);
            // A second round finds what the first one left.
            int missing = start(cell) - gas[0];
            if (missing != 0 && !(boolean) WeatheringFixture.call("emitPack", level, origin(c), MATERIAL, missing))
                throw new IllegalStateException("No gas accepted in " + cell.name());
            if (cell.name().equals("beside an ordinary drop")) {
                var ordinary = new ItemEntity(level, origin(c).getX() + 0.5, origin(c).getY() + 1, origin(c).getZ() + 0.5,
                    new ItemStack(Items.SLIME_BLOCK, ORDINARY), 0, 0, 0);
                level.addFreshEntity(ordinary);
            }
        }
        for (int i = 0; i < GROWTH_CELLS; i++) {
            var from = growthOrigin(i);
            // Eight holes one block wide: too small for a mob, which would use up the gas or add to it.
            for (int hole = 0; hole < 8; hole++) level.setBlock(from.offset(hole % 2 * 2, hole / 4 * 2, hole / 2 % 2 * 2), AIR,
                Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            int[] gas = WeatheringFixture.amountAndCapacity(level, from, GROWTH);
            if (gas[1] != 64) throw new IllegalStateException("A growth cell holds " + gas[1]);
            int missing = GROWTH_START - gas[0];
            if (missing != 0 && !(boolean) WeatheringFixture.call("emitPack", level, from, GROWTH, missing))
                throw new IllegalStateException("No Exhaust accepted at " + from.toShortString());
        }
        level.getEntitiesOfClass(ItemEntity.class, new AABB(ordinaryGold())).forEach(Entity::discard);
        // Two high, with a way out: gas that the gold shuts in would break it, as the only block here that can break.
        for (var pos : BlockPos.betweenClosed(ordinaryGold().offset(0, 0, -4), ordinaryGold().above()))
            level.setBlock(pos, AIR, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        var gold = new ItemEntity(level, ordinaryGold().getX() + 0.5, ordinaryGold().getY(), ordinaryGold().getZ() + 0.5,
            new ItemStack(Items.GOLD_BLOCK), 0, 0, 0);
        gold.lifespan = 20;
        level.addFreshEntity(gold);
        events.clear();
        dropped = vanished = loaded = unloaded = taken = stored = refused = 0;
        return CELLS.size();
    }

    private static BlockPos at(int cell, int i) { return origin(cell).offset(i % 4, i / 16, i / 4 % 4); }

    static void onJoin(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof ItemEntity item) || !(event.getLevel() instanceof ServerLevel) || !shortLived(item)) return;
        int left = ticksLeft(item), ticks = item.getPersistentData().getInt(TICKS);
        if (event.loadedFromDisk()) {
            loaded++;
            if (ticks + left != LIFETIME) events.add("loaded after " + ticks + " ticks with " + left + " left");
        } else if (inside(cell("refused")).contains(item.position())) {
            refused++;
            event.setCanceled(true);
        } else {
            dropped++;
            if (left != LIFETIME || !item.getItem().is(Items.SLIME_BLOCK) || item.getItem().getCount() != COUNT)
                events.add("dropped " + item.getItem() + " for " + left + " ticks");
        }
    }

    private static int cell(String name) {
        for (int c = 0; c < CELLS.size(); c++) if (CELLS.get(c).name().equals(name)) return c;
        throw new IllegalArgumentException(name);
    }

    /** Counted apart from the item's own age, and saved with it. */
    static void onTick(EntityTickEvent.Pre event) {
        if (event.getEntity() instanceof ItemEntity item && !item.level().isClientSide() && shortLived(item))
            item.getPersistentData().putInt(TICKS, item.getPersistentData().getInt(TICKS) + 1);
    }

    static void onLeave(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof ItemEntity item) || event.getLevel().isClientSide() || !shortLived(item)) return;
        // A chunk hides its items first, still without a reason, and unloads them after that.
        if (item.getRemovalReason() == null || item.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK) unloaded++;
        if (item.getRemovalReason() != Entity.RemovalReason.DISCARDED || item.getItem().isEmpty()) return;
        vanished++;
        int ticks = item.getPersistentData().getInt(TICKS);
        if (ticks != LIFETIME || item.getItem().getCount() != COUNT) events.add(item.getItem() + " vanished after " + ticks + " ticks");
    }

    /** Empty once every drop is paid for and gone, and nothing else has changed. */
    static List<String> check(ServerLevel level) {
        var problems = new ArrayList<>(events);
        for (int c = 0; c < CELLS.size(); c++) {
            var cell = CELLS.get(c);
            if (cell.name().equals("picked up")) pickUp(level, c);
            if (cell.name().equals("into a hopper")) intoHopper(level, c, problems);
            int live = level.getEntitiesOfClass(ItemEntity.class, inside(c), item -> item.isAlive() && shortLived(item)).size();
            if (live > LIMIT) events.add(cell.name() + ": " + live + " at once");
            if (live > 0) problems.add(cell.name() + ": " + live + " still there");
            compare(level, c, start(cell) - cell.drops() * COST, problems);
        }
        for (int i = 0; i < GROWTH_CELLS; i++) {
            int gas = WeatheringFixture.amountAndCapacity(level, growthOrigin(i), GROWTH)[0];
            if (gas != GROWTH_START) problems.add(gas + " Exhaust at " + growthOrigin(i).toShortString());
        }
        if (refused == 0) problems.add("no drop was refused");
        if (!level.getBlockState(ordinaryGold()).is(Blocks.GOLD_BLOCK)) problems.add("an ordinary gold block did not become a block");
        return problems;
    }

    /** What is left without Dynamic Despawn: all of the gas, and not one drop. */
    static List<String> untouched(ServerLevel level) {
        var problems = new ArrayList<>(events);
        for (int c = 0; c < CELLS.size(); c++) compare(level, c, start(CELLS.get(c)), problems);
        return problems;
    }

    private static void compare(ServerLevel level, int c, int expectedGas, List<String> problems) {
        var cell = CELLS.get(c);
        int gas = WeatheringFixture.amountAndCapacity(level, origin(c), MATERIAL)[0];
        if (gas != expectedGas) problems.add(cell.name() + ": " + gas + " gas instead of " + expectedGas);
        var room = room(cell);
        for (int i = 0; i < 64; i++) if (level.getBlockState(at(c, i)) != room[i])
            problems.add(cell.name() + ": " + level.getBlockState(at(c, i)) + " at " + at(c, i).toShortString());
        int others = level.getEntitiesOfClass(ItemEntity.class, inside(c), item -> !shortLived(item))
            .stream().mapToInt(item -> item.getItem().getCount()).sum();
        int expected = cell.name().equals("beside an ordinary drop") ? ORDINARY : 0;
        if (others != expected) problems.add(cell.name() + ": " + others + " ordinary items instead of " + expected);
    }

    private static List<ItemEntity> takeable(ServerLevel level, int cell) {
        return level.getEntitiesOfClass(ItemEntity.class, inside(cell),
            item -> item.isAlive() && shortLived(item) && !item.hasPickUpDelay());
    }

    /** What a player takes is an ordinary item, and lies there for the ordinary time when dropped again. */
    private static void pickUp(ServerLevel level, int cell) {
        for (var item : takeable(level, cell)) {
            var player = FakePlayerFactory.getMinecraft(level);
            player.getInventory().clearContent();
            player.setPos(item.position());
            item.playerTouch(player);
            var held = player.getInventory().items.stream().filter(stack -> !stack.isEmpty()).findFirst().orElse(ItemStack.EMPTY).copy();
            var again = held.isEmpty() ? null : player.drop(held, false);
            if (item.isAlive() || !isOrdinary(held) || again == null || shortLived(again) || ticksLeft(again) != 6000)
                events.add("picked up " + held + ", dropped again as " + again);
            else taken++;
            if (again != null) again.discard();
            player.getInventory().clearContent();
        }
    }

    /** Moves the drop above the hopper, which has to end up with the whole stack, as ordinary items. */
    private static void intoHopper(ServerLevel level, int cell, List<String> problems) {
        var above = at(cell, 17);
        for (var item : takeable(level, cell)) item.setPos(above.getX() + 0.5, above.getY(), above.getZ() + 0.5);
        if (!(level.getBlockEntity(at(cell, 1)) instanceof HopperBlockEntity hopper) || !isOrdinary(hopper.getItem(0)))
            problems.add("the hopper does not hold the drop");
        else stored = 1;
    }

    private static boolean isOrdinary(ItemStack stack) { return ItemStack.matches(stack, new ItemStack(Items.SLIME_BLOCK, COUNT)); }

    static void onChunkLoad(net.neoforged.neoforge.event.level.ChunkEvent.Load event) {
        if (unloaded == 0 || !(event.getLevel() instanceof ServerLevel level) || event.getChunk().getPos().x < 9 || event.getChunk().getPos().x > 17
            || event.getChunk().getPos().z < 3 || event.getChunk().getPos().z > 17) return;
        trace("chunk " + event.getChunk().getPos() + " " + level.getChunkSource().getChunkDebugData(event.getChunk().getPos()));
    }

    static void onNotify(net.neoforged.neoforge.event.level.BlockEvent.NeighborNotifyEvent event) {
        if (event.getPos().equals(ordinaryGold())) trace("gold place now " + event.getLevel().getBlockState(event.getPos()));
    }

    private static void trace(String what) {
        var out = new StringBuilder("TRACE " + what);
        for (var frame : Thread.currentThread().getStackTrace())
            if (!frame.getClassName().startsWith("net.neoforged.bus")) out.append(" < ").append(frame.getClassName().replaceAll(".*[.]", "")).append('.').append(frame.getMethodName()).append(':').append(frame.getLineNumber());
        com.mojang.logging.LogUtils.getLogger().info(out.toString());
    }

    private VanishingItemFixture() { }
}
