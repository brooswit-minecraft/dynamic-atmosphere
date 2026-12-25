package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import io.github.brooswitminecraft.dynamicatmosphere.FallingCondensation;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** Throwaway: Create's own deployers, fixed and pushed by a mechanical piston, use Flowing Fluids buckets in sealed cells. */
final class CreateCheck {
    static final int DONE = 900;

    static final class Lane {
        final boolean moving, water; final int units, before, n;
        final List<String> seen = new ArrayList<>();
        String wrong = "", started = "";
        boolean travelled, poured;
        Lane(boolean moving, boolean water, int units, int before, int n) { this.moving = moving; this.water = water; this.units = units; this.before = before; this.n = n; }
        BlockPos at(int x, int up, int z) { return new BlockPos(168 + x, 90 + up, 168 + n * 8 + z); }
        LiquidBlock liquid() { return (LiquidBlock) (water ? Blocks.WATER : Blocks.LAVA); }
        String name() { return (moving ? "moving " : "fixed ") + (water ? "water " : "lava ") + units + (moving ? " over " + before : ""); }
        AABB box() { return new AABB(at(0, 4, 0)).inflate(9, 6, 3); }
    }

    static final List<Lane> LANES = new ArrayList<>();
    static {
        for (boolean moving : new boolean[] {false, true}) for (boolean water : new boolean[] {true, false}) for (int units : new int[] {8, 5, 3})
            LANES.add(new Lane(moving, water, units, moving && units == 5 ? 4 : 0, LANES.size()));
    }
    static final Lane CONTROL = new Lane(false, true, 5, 0, 12);
    static int time = -1, joined;
    static String control = "";

    static void listen(IEventBus bus) {
        bus.addListener((RegisterCommandsEvent event) -> event.getDispatcher().register(Commands.literal("createcheck").executes(context -> {
            var level = context.getSource().getLevel();
            for (String line : act(level)) context.getSource().sendSuccess(() -> Component.literal("Create " + line), false);
            return 1;
        })));
        bus.addListener((EntityJoinLevelEvent event) -> { if (event.getEntity() instanceof FallingCondensation) joined++; });
        bus.addListener((LevelTickEvent.Post event) -> {
            if (time >= 0 && event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD) tick(level);
        });
    }

    static List<String> act(ServerLevel level) {
        if (time < 0) {
            for (int n = 0; n <= 12; n++) for (int x : new int[] {-9, 9}) if (!level.isPositionEntityTicking(new Lane(false, true, 1, 0, n).at(x, 0, 0))) return List.of("not ready");
            for (var lane : LANES) build(level, lane);
            control(level);
            joined = 0;
            time = 0;
            return List.of("started");
        }
        if (time < DONE) return List.of("not ready");
        var out = new ArrayList<String>();
        int bad = 0;
        for (var lane : LANES) {
            int placed = levels(level, lane);
            var held = held(level, lane);
            String state = state(placed, held);
            if (placed + units(held) != lane.units + lane.before) lane.wrong += " [total " + (placed + units(held)) + "]";
            if (held.size() != 1) lane.wrong += " [buckets " + held + "]";
            if (!lane.started.equals("1")) lane.wrong += " [the bucket never got in]";
            // A moving lane must have been seen with its liquid out of the bucket, in the world, and have arrived at the far end.
            if (lane.moving ? !lane.travelled || !lane.poured || !level.getBlockState(lane.at(5, 5, 0)).is(block(level, "create:deployer").getBlock())
                : lane.seen.size() < 3) lane.wrong += " [it did not work: " + state + "]";
            if (!lane.wrong.isEmpty()) bad++;
            out.add((lane.wrong.isEmpty() ? "good " : "BAD ") + lane.name() + ": " + (lane.moving ? String.join(" > ", lane.seen) : String.join(" > ", lane.seen.subList(0, Math.min(4, lane.seen.size())))) + lane.wrong);
        }
        out.add("control " + control);
        out.add("result bad=" + bad + " drops=" + joined);
        return out;
    }

    static BlockState block(ServerLevel level, String text) {
        try { return BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK), text, false).blockState(); }
        catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) { throw new IllegalStateException(text, e); }
    }

    static void solid(ServerLevel level, Lane lane) {
        for (var pos : BlockPos.betweenClosed(lane.at(-8, -1, -3), lane.at(9, 9, 3))) quiet(level, pos, Blocks.BEDROCK.defaultBlockState());
    }

    static void quiet(ServerLevel level, BlockPos pos, BlockState state) { level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE); }

    static void build(ServerLevel level, Lane lane) {
        solid(level, lane);
        var air = Blocks.AIR.defaultBlockState();
        var deployer = block(level, "create:deployer[facing=down,axis_along_first=false]");
        if (!lane.moving) {
            for (int up = 1; up <= 3; up++) quiet(level, lane.at(0, up, 0), air);
            level.setBlock(lane.at(0, 3, 0), deployer, Block.UPDATE_ALL);
            return;
        }
        for (int x = -4; x <= 7; x++) quiet(level, lane.at(x, 5, 0), air);
        for (int x = 1; x <= 5; x++) quiet(level, lane.at(x, 4, 0), air);
        for (int x = 1; x <= 5; x += 2) quiet(level, lane.at(x, 3, 0), air);
        if (lane.before > 0) quiet(level, lane.at(3, 3, 0), BucketFixture.liquid(lane.liquid(), lane.before));
        for (int x = -4; x < 0; x++) level.setBlock(lane.at(x, 5, 0), block(level, "create:piston_extension_pole[facing=east]"), Block.UPDATE_ALL);
        level.setBlock(lane.at(0, 5, 0), block(level, "create:mechanical_piston[facing=east,axis_along_first=false]"), Block.UPDATE_ALL);
        level.setBlock(lane.at(1, 5, 0), deployer, Block.UPDATE_ALL);
    }

    /** A real player in the same world: throws when throwing is on, and pours when it is off. */
    static void control(ServerLevel level) {
        solid(level, CONTROL);
        for (var pos : BlockPos.betweenClosed(CONTROL.at(-2, 1, 0), CONTROL.at(2, 3, 0))) quiet(level, pos, Blocks.AIR.defaultBlockState());
        var who = BucketFixture.player(level.getServer());
        who.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        who.absMoveTo(CONTROL.at(-2, 1, 0).getX() + 0.5, CONTROL.at(0, 1, 0).getY(), CONTROL.at(0, 0, 0).getZ() + 0.5, -90, 45);
        joined = 0;
        var result = BucketFixture.use(who, BucketFixture.bucket(CONTROL.liquid(), CONTROL.units));
        control = "thrown=" + joined + " poured=" + levels(level, CONTROL) + " " + result + " holding " + who.getMainHandItem();
    }

    static void tick(ServerLevel level) {
        time++;
        if (time == 5) for (var lane : LANES) {
            var pos = lane.moving ? lane.at(1, 5, 0) : lane.at(0, 3, 0);
            var handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
            lane.started = handler != null && ItemHandlerHelper.insertItem(handler, BucketFixture.bucket(lane.liquid(), lane.units), false).isEmpty() ? "1" : "no " + handler;
        }
        // Speed 16 turns one way toward the south and the other way toward the north; the piston needs the second to extend.
        if (time == 10) for (var lane : LANES) level.setBlock(lane.moving ? lane.at(0, 5, 1) : lane.at(0, 3, -1),
            block(level, "create:creative_motor[facing=" + (lane.moving ? "north]" : "south]")), Block.UPDATE_ALL);
        if (time > 5 && time <= DONE) for (var lane : LANES) {
            if (lane.moving) {
                var machine = level.getEntitiesOfClass(Entity.class, lane.box()).stream()
                    .filter(entity -> entity.getClass().getName().endsWith("ControlledContraptionEntity")).findFirst().orElse(null);
                lane.travelled |= machine != null;
                if (machine != null && (lane.n == 6 || lane.n == 7)) trace(lane, machine);
                int placed = levels(level, lane);
                var held = held(level, lane);
                if (machine != null) held.addAll(carried(machine));
                lane.poured |= machine != null && placed > lane.before;
                var state = (machine == null ? "still" : "x=" + String.format("%.2f", machine.getX() - lane.at(0, 0, 0).getX())) + " " + state(placed, held) + where(level, lane);
                var last = lane.seen.isEmpty() ? "" : lane.seen.getLast();
                if (!last.substring(last.indexOf(' ') + 1).equals(state.substring(state.indexOf(' ') + 1)) || last.startsWith("still") != (machine == null)) lane.seen.add(state);
                if ((placed + units(held) != lane.units + lane.before || held.size() != 1) && lane.wrong.length() < 200) lane.wrong += " [tick " + time + ": " + state + "]";
                continue;
            }
            int placed = levels(level, lane);
            var held = held(level, lane);
            var state = state(placed, held);
            if (lane.seen.isEmpty() || !lane.seen.getLast().equals(state)) lane.seen.add(state);
            if ((placed + units(held) != lane.units || held.size() != 1) && lane.wrong.length() < 200) lane.wrong += " [tick " + time + ": " + state + "]";
        }
    }

    static void trace(Lane lane, Entity machine) {
        try {
            var out = new StringBuilder("Create trace " + lane.name() + " t=" + time + " at " + machine.position().subtract(lane.at(0, 0, 0).getX(), lane.at(0, 0, 0).getY(), lane.at(0, 0, 0).getZ()) + " age " + machine.tickCount);
            var contraption = machine.getClass().getMethod("getContraption").invoke(machine);
            for (var pair : (List<?>) contraption.getClass().getMethod("getActors").invoke(contraption)) {
                var context = pair.getClass().getMethod("getRight").invoke(pair);
                if (context == null) { out.append(" no context"); continue; }
                for (var name : new String[] {"position", "motion", "firstMovement", "stall", "disabled", "blockEntityData", "data"}) out.append(" ").append(name).append("=").append(context.getClass().getField(name).get(context));
                if (context.getClass().getField("temporaryData").get(context) instanceof Player player)
                    out.append(" player ").append(player.position()).append(" look ").append(player.getXRot()).append("/").append(player.getYRot()).append(" eye ").append(player.getEyeHeight()).append(" selected ").append(player.getInventory().selected).append(" holds ").append(player.getMainHandItem()).append(" reach ").append(player.blockInteractionRange());
            }
            System.out.println(out);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** What the deployers of a moving machine hold: their own player's things once they have acted, their saved things before. */
    static List<ItemStack> carried(Entity machine) {
        var out = new ArrayList<ItemStack>();
        try {
            var contraption = machine.getClass().getMethod("getContraption").invoke(machine);
            for (var pair : (List<?>) contraption.getClass().getMethod("getActors").invoke(contraption)) {
                var context = pair.getClass().getMethod("getRight").invoke(pair);
                if (context == null) continue;
                var items = new ArrayList<ItemStack>();
                if (context.getClass().getField("temporaryData").get(context) instanceof Player player) {
                    for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) items.add(player.getInventory().getItem(slot).copy());
                } else {
                    var saved = (CompoundTag) context.getClass().getField("blockEntityData").get(context);
                    for (var tag : saved.getList("Inventory", Tag.TAG_COMPOUND)) items.add(ItemStack.parseOptional(machine.registryAccess(), (CompoundTag) tag));
                }
                items.removeIf(ItemStack::isEmpty);
                out.addAll(items);
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        return out;
    }

    /** Where the liquid of the lane lies, as x/height=levels. */
    static String where(ServerLevel level, Lane lane) {
        var out = new StringBuilder();
        for (var pos : BlockPos.betweenClosed(lane.at(-8, -1, -3), lane.at(9, 9, 3))) {
            int amount = level.getFluidState(pos).getAmount();
            if (amount > 0) out.append(" ").append(pos.getX() - 168).append("/").append(pos.getY() - 90).append("=").append(amount);
        }
        return out.toString();
    }

    static String state(int placed, List<ItemStack> held) {
        var names = new ArrayList<String>();
        for (var stack : held) names.add(stack.getCount() + "x" + stack.getItem() + " " + units(List.of(stack)));
        return placed + " placed, " + names;
    }

    static int units(List<ItemStack> held) {
        return held.stream().mapToInt(stack -> stack.is(Items.BUCKET) ? 0 : (8 - stack.getDamageValue()) * stack.getCount()).sum();
    }

    static int levels(ServerLevel level, Lane lane) {
        int sum = 0;
        for (var pos : BlockPos.betweenClosed(lane.at(-8, -1, -3), lane.at(9, 9, 3))) sum += level.getFluidState(pos).getAmount();
        return sum;
    }

    /** Everything in the machines of the lane and lying about in it. */
    static List<ItemStack> held(ServerLevel level, Lane lane) {
        var out = new ArrayList<ItemStack>();
        for (int x = -4; x <= 7; x++) for (int up : new int[] {3, 5}) {
            var handler = level.getBlockEntity(lane.at(x, up, 0)) == null ? null : level.getCapability(Capabilities.ItemHandler.BLOCK, lane.at(x, up, 0), null);
            if (handler != null) for (int slot = 0; slot < handler.getSlots(); slot++) if (!handler.getStackInSlot(slot).isEmpty()) out.add(handler.getStackInSlot(slot).copy());
        }
        for (var item : level.getEntitiesOfClass(ItemEntity.class, lane.box())) out.add(item.getItem().copy());
        return out;
    }
}
