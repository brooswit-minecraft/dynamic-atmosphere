package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGrid;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereMaterial;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.level.BlockEvent;

/**
 * Test-only: the shipped red flower rules on one patch of grass in the air, with rose bushes as the only
 * species and nothing left to chance. Each case also counts the essence, because a plant that did not
 * grow, or a flower that did not turn into grass, must cost and give nothing.
 */
final class FlowerFixture {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    /** The lower corner of the 4x4x4 cell, with the grass one block below it, high above the other test cells. */
    private static final BlockPos CELL = new BlockPos(72, 200, 72), PLANT = CELL.offset(1, 0, 1);
    private static final int AROUND = 8, START = 100;
    private static final String TALL = "#" + DustFixtureMod.MOD_ID + ":tall_flowers";
    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), GRASS = Blocks.SHORT_GRASS.defaultBlockState();
    private static final BlockState LOWER = Blocks.ROSE_BUSH.defaultBlockState(),
        UPPER = LOWER.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);

    /** While set, this block turns into {@link #intruder} as soon as it is reported. */
    private static Block rewritten;
    private static BlockState intruder = Blocks.COBWEB.defaultBlockState();

    static void onNotify(BlockEvent.NeighborNotifyEvent event) {
        if (rewritten != null && event.getState().is(rewritten) && event.getLevel() instanceof ServerLevel level) {
            rewritten = null;
            level.setBlock(event.getPos(), intruder, QUIET);
        }
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("flowerfixture").requires(source -> source.hasPermission(2)).executes(context -> {
            String line;
            int refusals = RefusingBlock.refusals;
            try {
                var fixture = new FlowerFixture(context.getSource().getLevel());
                fixture.run();
                line = fixture.cases + " cases, " + (fixture.problems.isEmpty() ? "no problems" : String.join("; ", fixture.problems));
            } catch (IOException | RuntimeException e) {
                line = "failed: " + e;
            } finally {
                rewritten = null;
                intruder = Blocks.COBWEB.defaultBlockState();
                RefusingBlock.refusals = refusals;
            }
            var text = "Flower check: " + line;
            context.getSource().sendSuccess(() -> Component.literal(text), false);
            return 1;
        }));
    }

    private final ServerLevel level;
    private final AtmosphereMaterial essence =
        (AtmosphereMaterial) hidden("AtmosphereMaterial", "fromId", null, "dynamicatmosphere:red_essence");
    private final List<String> problems = new ArrayList<>();
    private int cases;

    private FlowerFixture(ServerLevel level) { this.level = level; }

    private void run() throws IOException {
        var spread = shipped(level, "essence_to_flower/red_spread");
        spread.addProperty("species", TALL);
        spread.addProperty("chance_per_check", 1);
        spread.addProperty("grow_chance", 1);
        spread.addProperty("tries", 32);
        var idle = spread.deepCopy();
        idle.addProperty("grow_chance", 0);
        var fromGrass = shipped(level, "essence_to_flower/red_grass");
        fromGrass.addProperty("species", TALL);
        fromGrass.addProperty("chance_per_check", 1);
        var source = new JsonObject();
        source.addProperty("block", "minecraft:short_grass");
        source.addProperty("only", TALL);
        int cost = spread.get("cost_on_success").getAsInt(), grassCost = fromGrass.get("cost_on_success").getAsInt();

        check("a flower spreads", AIR, true, null, () -> cell(spread), 1, -cost);
        check("a spread that comes to nothing", AIR, true, null, () -> cell(idle), 0, -cost);
        check("the top of a child is refused", refusingAir(), true, null, () -> cell(spread), 0, 0);
        check("a child is rewritten", AIR, true, Blocks.ROSE_BUSH, () -> cell(spread), 0, 0);
        check("grass becomes a flower", AIR, false, null, () -> cell(fromGrass), 1, -grassCost);
        check("the top of a flower from grass is refused", refusingAir(), false, null, () -> cell(fromGrass), 0, 0);
        check("a flower from grass is rewritten", AIR, false, Blocks.ROSE_BUSH, () -> cell(fromGrass), 0, 0);
        check("a flower becomes grass", AIR, true, null, () -> emits(source), -1, 8);
        check("the grass from a flower is rewritten", AIR, true, Blocks.SHORT_GRASS, () -> emits(source), 0, 0);
        fill(AtmosphereGrid.MAX_STORED_AMOUNT - 7);
        check("a flower has no room for all its essence", AIR, true, null, () -> emits(source), 0, 0);
        fill(0);

        // What takes the plant's place here also refuses to be put back, so the world did change and the essence stays spent.
        intruder = DustFixtureMod.REFUSING.get().defaultBlockState();
        check("a child is replaced for good", AIR, true, Blocks.ROSE_BUSH, () -> cell(spread), 0, -cost);
        check("a flower from grass is replaced for good", AIR, false, Blocks.ROSE_BUSH, () -> cell(fromGrass), 0, -grassCost);
        check("the grass from a flower is replaced for good", AIR, true, Blocks.SHORT_GRASS, () -> emits(source), -1, 8);
        fill(0);
        lay(AIR, AIR);
    }

    /** {@code plants} is how many rose bushes there are more or fewer afterwards, each complete; nothing else may change. */
    private void check(String name, BlockState above, boolean flower, Block rewrite, Runnable action, int plants, int essence) {
        cases++;
        lay(Blocks.GRASS_BLOCK.defaultBlockState(), above);
        if (flower) {
            level.setBlock(PLANT, LOWER, QUIET);
            RefusingBlock.removable = true;
            level.setBlock(PLANT.above(), UPPER, QUIET);
            RefusingBlock.removable = false;
        } else level.setBlock(PLANT, GRASS, QUIET);
        if (amount() == 0) fill(START);
        int amount = amount();
        var before = look();
        rewritten = rewrite;
        action.run();
        if (rewrite != null && rewritten != null) problems.add(name + ": the block was never reported");
        rewritten = null;
        var changed = new HashMap<BlockPos, BlockState>();
        look().forEach((pos, state) -> { if (before.get(pos) != state) changed.put(pos, state); });
        if (!expected(changed, plants, flower)) problems.add(name + ": changed " + changed);
        if (amount() != amount + essence) problems.add(name + ": essence went from " + amount + " to " + amount() + ", expected " + essence);
        var items = level.getEntitiesOfClass(ItemEntity.class, new AABB(CELL).inflate(AROUND));
        if (!items.isEmpty()) problems.add(name + ": dropped " + items);
        items.forEach(ItemEntity::discard);
    }

    private static boolean expected(Map<BlockPos, BlockState> changed, int plants, boolean spreads) {
        if (intruder.is(DustFixtureMod.REFUSING.get()))  // it stands alone, without half a flower above it
            return changed.values().stream().filter(intruder::equals).count() == 1 && changed.size() == (plants < 0 ? 2 : 1)
                && (spreads && plants == 0 || changed.get(PLANT) == intruder) && (plants == 0 || changed.get(PLANT.above()) == AIR);
        if (plants == 0) return changed.isEmpty();
        if (changed.size() != 2) return false;
        if (plants < 0) return changed.get(PLANT) == GRASS && changed.get(PLANT.above()) == AIR;
        for (var pos : changed.keySet())
            if (changed.get(pos) == LOWER) return changed.get(pos.above()) == UPPER && (spreads || pos.equals(PLANT));
        return false;
    }

    private static BlockState refusingAir() { return DustFixtureMod.REFUSING_AIR.get().defaultBlockState(); }

    /** The patch of ground with nothing on it. {@code above} fills the layer where the tops of tall plants go. */
    private void lay(BlockState ground, BlockState above) {
        RefusingBlock.removable = true;
        for (var pos : BlockPos.betweenClosed(CELL.offset(-AROUND, 3, -AROUND), CELL.offset(AROUND, 3, AROUND)))
            for (int y = 0; y < 5; y++)
                level.setBlock(pos.below(y), y == 4 ? ground : y == 2 ? above : AIR, QUIET);
        RefusingBlock.removable = false;
    }

    private Map<BlockPos, BlockState> look() {
        var states = new HashMap<BlockPos, BlockState>();
        for (var pos : BlockPos.betweenClosed(CELL.offset(-AROUND, -1, -AROUND), CELL.offset(AROUND, 3, AROUND)))
            states.put(pos.immutable(), level.getBlockState(pos));
        return states;
    }

    private int amount() {
        return DynamicAtmosphereMod.materialState(level, essence, CELL)
            .orElseThrow(() -> new IllegalStateException("the cell is not simulated")).amount();
    }

    private void fill(int amount) {
        int now = amount();
        if (now > 0) DynamicAtmosphereMod.consumeMaterial(level, essence, CELL, now);
        if (amount > 0) DynamicAtmosphereMod.emitMaterial(level, essence, CELL, amount);
        if (amount() != amount) throw new IllegalStateException("the cell holds " + amount() + " instead of " + amount);
    }

    static JsonObject shipped(ServerLevel level, String rule) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", "atmosphere/" + rule + ".json");
        try (var in = level.getServer().getResourceManager().openAsReader(id)) {
            return JsonParser.parseReader(in).getAsJsonObject();
        }
    }

    static void consume(ServerLevel level, String gas, BlockPos pos, int amount) {
        DynamicAtmosphereMod.consumeMaterial(level, (AtmosphereMaterial) hidden("AtmosphereMaterial", "fromId", null, gas), pos, amount);
    }

    /** One visit of the running mod's own cell pass, which takes the cost first and returns it on failure. */
    private void cell(JsonObject json) {
        var rule = hidden("AtmospherePack", "parseRule", null, ResourceLocation.fromNamespaceAndPath("test", "rule"), family("ESSENCE_TO_FLOWER"), json);
        hidden("ForgeAtmospherePrototype", "applyCellRule", runtime(), level,
            hidden("ForgeAtmospherePrototype", "materialCellKey", runtime(), level, essence, CELL), rule);
    }

    private void emits(JsonObject json) {
        var change = hidden("SourceChange", "parse", null, json);
        hidden("SourceChange", "emit", change, runtime(), level, PLANT, level.getBlockState(PLANT), essence.id(), PLANT, 8);
    }

    static Object runtime() {
        try {
            var field = DynamicAtmosphereMod.class.getDeclaredField("prototype");
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    static Object family(String name) {
        try {
            for (var constant : Class.forName(PACKAGE + "AtmospherePack$Family").getEnumConstants())
                if (constant.toString().equals(name)) return constant;
            throw new IllegalStateException("no family " + name);
        } catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
    }

    private static final String PACKAGE = "io.github.brooswitminecraft.dynamicatmosphere.";

    /** The mod's own code has no public way in, and shipping one only for a test is not worth it. */
    static Object hidden(String type, String name, Object target, Object... arguments) {
        try {
            for (var method : Class.forName(PACKAGE + type).getDeclaredMethods())
                if (method.getName().equals(name) && method.getParameterCount() == arguments.length) {
                    method.setAccessible(true);
                    return method.invoke(target, arguments);
                }
            throw new NoSuchMethodException(type + "." + name);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(name + " failed: " + e.getCause(), e.getCause());
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
}
