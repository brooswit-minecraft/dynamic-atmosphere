package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import io.github.brooswitminecraft.dynamicatmosphere.VanishingItem;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

/**
 * Test-only cells for this fixture's own {@code test_items} rule: two slime blocks for 32 units, gone after
 * 200 ticks, at most three such drops around. Slime blocks, because a mod that places expired items would
 * put one down. The numbers here repeat {@code test_items.json}.
 */
final class VanishingItemFixture {
    private static final String MATERIAL = "dynamicatmosphere:chalk_dust";
    private static final int COST = 32, COUNT = 2, LIFETIME = 200, LIMIT = 3, STEP = 8, ORDINARY = 5;
    private static final BlockPos ORIGIN = new BlockPos(160, 0, 160);
    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), WEB = Blocks.COBWEB.defaultBlockState(),
        BEDROCK = Blocks.BEDROCK.defaultBlockState();
    /** {@code spots} floor blocks an item can lie on, and enough gas for {@code drops} of them. */
    private record Cell(String name, int spots, int drops) { }
    private static final List<Cell> CELLS = List.of(new Cell("one drop", 8, 1), new Cell("more than fit at once", 8, 4),
        new Cell("all on one spot", 1, 3), new Cell("beside an ordinary drop", 1, 3), new Cell("picked up", 1, 1),
        new Cell("no floor", 0, 0), new Cell("too thin", 8, 0));

    private static final List<String> events = new ArrayList<>();
    static int dropped, vanished, loaded, taken;

    private static BlockPos origin(int cell) { return ORIGIN.offset(cell * STEP, 0, 0); }

    private static AABB inside(int cell) { return new AABB(origin(cell)).expandTowards(3, 3, 3); }

    /** Bedrock floor and air above for each spot, cobweb elsewhere, and two open floors above with nothing to lie on. */
    private static BlockState[] room(Cell cell) {
        var room = new BlockState[64];
        for (int i = 0; i < 16; i++) {
            boolean spot = i < cell.spots();
            room[i] = spot ? BEDROCK : WEB;
            room[16 + i] = spot ? AIR : WEB;
            room[32 + i] = room[48 + i] = AIR;
        }
        return room;
    }

    private static int capacity(Cell cell) { return 8 * (int) Arrays.stream(room(cell)).filter(BlockState::isAir).count(); }

    /** The least that pays for all the drops, one unit too little for another. */
    private static int start(Cell cell) {
        int half = capacity(cell) / 2;
        return cell.name().equals("no floor") ? half + COST : half - 1 + cell.drops() * COST;
    }

    static boolean ready(ServerLevel level) {
        for (int i = 0; i < CELLS.size(); i++) if (level.getChunkSource().getChunkNow(origin(i).getX() >> 4, origin(i).getZ() >> 4) == null
            || !level.isPositionEntityTicking(origin(i))
            || WeatheringFixture.amountAndCapacity(level, origin(i).above(3 * STEP), MATERIAL)[1] == 0) return false;
        return true;
    }

    static int place(ServerLevel level) {
        for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-4, -4, -4), ORIGIN.offset(CELLS.size() * STEP, STEP, STEP)))
            level.setBlock(pos, BEDROCK, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        for (int c = 0; c < CELLS.size(); c++) {
            var cell = CELLS.get(c);
            level.getEntitiesOfClass(ItemEntity.class, inside(c)).forEach(Entity::discard);
            for (int i = 0; i < 64; i++) level.setBlock(at(c, i), room(cell)[i], Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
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
        events.clear();
        dropped = vanished = loaded = taken = 0;
        return CELLS.size();
    }

    private static BlockPos at(int cell, int i) { return origin(cell).offset(i % 4, i / 16, i / 4 % 4); }

    static void onJoin(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof VanishingItem item) || !(event.getLevel() instanceof ServerLevel level)) return;
        if (event.loadedFromDisk()) {
            loaded++;
            if (item.ticksLeft() <= 0 || item.ticksLeft() >= LIFETIME) events.add("loaded with " + item.ticksLeft() + " ticks left");
        } else {
            dropped++;
            if (item.ticksLeft() != LIFETIME || !item.getItem().is(Items.SLIME_BLOCK) || item.getItem().getCount() != COUNT)
                events.add("dropped " + item.getItem() + " for " + item.ticksLeft() + " ticks");
        }
    }

    static void onLeave(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof VanishingItem item) || event.getLevel().isClientSide()) return;
        if (item.getRemovalReason() != Entity.RemovalReason.DISCARDED || item.getItem().isEmpty()) return;
        vanished++;
        if (item.ticksLeft() != 0 || item.getItem().getCount() != COUNT)
            events.add(item.getItem() + " left with " + item.ticksLeft() + " ticks to go");
    }

    /** Empty once every drop is paid for and gone, and nothing else has changed. */
    static List<String> check(ServerLevel level) {
        var problems = new ArrayList<>(events);
        for (int c = 0; c < CELLS.size(); c++) {
            var cell = CELLS.get(c);
            if (cell.name().equals("picked up")) pickUp(level, c, problems);
            var live = level.getEntitiesOfClass(VanishingItem.class, inside(c), Entity::isAlive);
            if (live.size() > LIMIT) events.add(cell.name() + ": " + live.size() + " at once");
            if (!live.isEmpty()) problems.add(cell.name() + ": " + live.size() + " still there");
            int gas = WeatheringFixture.amountAndCapacity(level, origin(c), MATERIAL)[0], left = start(cell) - cell.drops() * COST;
            if (gas != left) problems.add(cell.name() + ": " + gas + " gas instead of " + left);
            for (int i = 0; i < 64; i++) if (level.getBlockState(at(c, i)) != room(cell)[i])
                problems.add(cell.name() + ": " + level.getBlockState(at(c, i)) + " at " + at(c, i).toShortString());
            int others = level.getEntitiesOfClass(ItemEntity.class, inside(c), item -> !(item instanceof VanishingItem))
                .stream().mapToInt(item -> item.getItem().getCount()).sum();
            int expected = cell.name().equals("beside an ordinary drop") ? ORDINARY : 0;
            if (others != expected) problems.add(cell.name() + ": " + others + " ordinary items instead of " + expected);
        }
        return problems;
    }

    /** What a player takes is an ordinary item, and stays one when dropped again. */
    private static void pickUp(ServerLevel level, int cell, List<String> problems) {
        for (var item : level.getEntitiesOfClass(VanishingItem.class, inside(cell), item -> item.isAlive() && !item.hasPickUpDelay())) {
            var player = FakePlayerFactory.getMinecraft(level);
            player.getInventory().clearContent();
            player.setPos(item.position());
            item.playerTouch(player);
            int held = player.getInventory().countItem(Items.SLIME_BLOCK);
            var again = player.drop(new ItemStack(Items.SLIME_BLOCK, Math.max(1, held)), false);
            if (item.isAlive() || held != COUNT || again == null || again.getClass() != ItemEntity.class)
                events.add("picked up " + held + ", dropped again as " + again);
            else taken++;
            if (again != null) again.discard();
            player.getInventory().clearContent();
        }
    }

    private VanishingItemFixture() { }
}
