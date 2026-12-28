package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * Test-only: wool and sheep that were not white are recolored over several links, the world is saved and
 * started again, and vapor leads them back. Every link has to cost exactly one payment, and wool or sheep
 * that somebody changed in between must not remember anything.
 */
final class WoolFixture {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    /** Two cells high in the air: one is left recolored over the restart, the other is for everything else. */
    private static final BlockPos LEFT = new BlockPos(100, 200, 100), OTHER = LEFT.offset(0, 8, 0);
    private static final BlockPos LIME = LEFT, PURPLE = LEFT.offset(1, 0, 0), SHEEP = LEFT.offset(2, 0, 2);
    /** A place in the End where nothing keeps the land loaded. */
    private static final BlockPos UNLOADED = new BlockPos(520, 200, 520);
    private static final String RED = "dynamicatmosphere:red_essence", VAPOR = "dynamicatmosphere:vapor", GRIT = "dynamicatmosphere:canyon_grit";

    /** Runs once, as soon as the level reports a changed block at {@link #OTHER}. */
    private static Runnable onChange;

    static void onNotify(BlockEvent.NeighborNotifyEvent event) {
        if (onChange == null || !event.getPos().equals(OTHER) || !(event.getLevel() instanceof ServerLevel level)
            || level.dimension() != Level.OVERWORLD) return;
        var change = onChange;
        onChange = null;
        change.run();
    }

    /** Runs once, while the chunk at {@link #UNLOADED} of the End is being loaded. */
    private static Consumer<LevelChunk> onLoad;

    static void onLoad(ChunkEvent.Load event) {
        if (onLoad == null || !(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.END
            || !(event.getChunk() instanceof LevelChunk chunk) || !chunk.getPos().equals(new ChunkPos(UNLOADED))) return;
        var look = onLoad;
        onLoad = null;
        look.accept(chunk);
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("woolfixture").requires(source -> source.hasPermission(2))
            .then(Commands.literal("recolor").executes(context -> run(context.getSource(), true)))
            .then(Commands.literal("restore").executes(context -> run(context.getSource(), false))));
    }

    private static int run(CommandSourceStack source, boolean before) {
        String line;
        int refusals = RefusingBlock.refusals;
        try {
            var fixture = new WoolFixture(source.getLevel());
            if (before) fixture.recolor(); else fixture.restore();
            line = fixture.cases + " cases, " + (fixture.problems.isEmpty() ? "no problems" : String.join("; ", fixture.problems));
        } catch (IOException | RuntimeException e) {
            line = "failed: " + e;
        } finally {
            onChange = null;
            onLoad = null;
            SwappingBlock.onLight = null;
            RefusingBlock.refusals = refusals;
        }
        var text = "Wool check: " + line;
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private final ServerLevel level;
    private final Object toRed, back;
    private final int redCost;
    private final List<String> problems = new ArrayList<>();
    private int cases;

    private WoolFixture(ServerLevel level) throws IOException {
        this.level = level;
        var json = FlowerFixture.shipped(level, "atmosphere_to_wool/red_essence");
        json.addProperty("chance_per_check", 1);
        redCost = json.get("cost_on_success").getAsInt();
        toRed = rule(json);
        // The boot check turns the shipped vapor rule off, so that nothing is restored before we look.
        json.addProperty("material", VAPOR);
        json.addProperty("toward", "original");
        back = rule(json);
    }

    private static Object rule(JsonObject json) {
        return FlowerFixture.hidden("AtmospherePack", "parseRule", null, ResourceLocation.fromNamespaceAndPath("test", "rule"),
            FlowerFixture.family("ATMOSPHERE_TO_WOOL"), json);
    }

    private void recolor() throws IOException {
        level.setBlock(LIME, Blocks.LIME_WOOL.defaultBlockState(), QUIET);
        level.setBlock(PURPLE, Blocks.PURPLE_WOOL.defaultBlockState(), QUIET);
        var sheep = EntityType.SHEEP.create(level);
        sheep.setNoAi(true);
        sheep.setPersistenceRequired();
        sheep.setColor(DyeColor.BLUE);
        sheep.moveTo(SHEEP.getX() + .5, SHEEP.getY(), SHEEP.getZ() + .5);
        level.addFreshEntity(sheep);

        // All the way to red, link by link, then once more for nothing.
        links("wool becomes red", RED, redCost, () -> cell(LEFT, RED, toRed), 5);
        links("a sheep becomes red", RED, redCost, () -> turn(sheep, toRed), 3);
        looks("recolored", sheep, DyeColor.RED, DyeColor.RED, DyeColor.RED, DyeColor.LIME, DyeColor.PURPLE, DyeColor.BLUE);

        byHand();
        refused();
        swapped();
        sameCoordinates();
        stillLoading();
        unticked(sheep);
        thinGrit();
        level.setBlock(OTHER, Blocks.AIR.defaultBlockState(), QUIET);
        empty(LEFT, RED);
        empty(OTHER, RED);
        empty(OTHER, GRIT);
    }

    /** After the restart. */
    private void restore() {
        var sheep = level.getEntitiesOfClass(Sheep.class, new AABB(SHEEP).inflate(2)).stream().findFirst()
            .orElseThrow(() -> new IllegalStateException("the sheep is gone"));
        looks("after the restart", sheep, DyeColor.RED, DyeColor.RED, DyeColor.RED, DyeColor.LIME, DyeColor.PURPLE, DyeColor.BLUE);
        // Both blocks are in one cell, so a visit restores one of them and is paid once.
        links("vapor restores wool", VAPOR, redCost, this::visit, 5);
        links("vapor restores a sheep", VAPOR, redCost, () -> turn(sheep, back), 3);
        looks("restored", sheep, DyeColor.LIME, DyeColor.PURPLE, DyeColor.BLUE, null, null, null);

        check("a dyed sheep remembers nothing", () -> {
            fill(LEFT, RED);
            turn(sheep, toRed);
            if (original(sheep) != DyeColor.BLUE) return false;
            var dye = new ItemStack(DyeItem.byColor(DyeColor.WHITE));
            dye.getItem().interactLivingEntity(dye, FakePlayerFactory.getMinecraft(level), sheep, InteractionHand.MAIN_HAND);
            return sheep.getColor() == DyeColor.WHITE && original(sheep) == null;
        });
        sheep.discard();
        level.setBlock(LIME, Blocks.AIR.defaultBlockState(), QUIET);
        level.setBlock(PURPLE, Blocks.AIR.defaultBlockState(), QUIET);
        empty(LEFT, RED);
    }

    /** Wool that takes the place of recolored wool is new, whatever its color. */
    private void byHand() {
        for (var next : List.of(Blocks.PINK_WOOL, Blocks.WHITE_WOOL, Blocks.CYAN_WOOL))
            check("new " + BuiltInRegistries.BLOCK.getKey(next).getPath() + " remembers nothing", () -> {
                pink(level);
                level.setBlock(OTHER, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                level.setBlock(OTHER, next.defaultBlockState(), Block.UPDATE_ALL);
                return original(level, OTHER) == null;
            });
    }

    /** Something else takes the block's place at once: put back for nothing, or gone for good and paid. */
    private void refused() {
        rewritten("wool is rewritten", Blocks.COBWEB.defaultBlockState(), Blocks.PINK_WOOL.defaultBlockState(), 0, DyeColor.WHITE);
        var refusing = DustFixtureMod.REFUSING.get().defaultBlockState();
        rewritten("wool is replaced for good", refusing, refusing, redCost, null);
        RefusingBlock.removable = true;
        level.setBlock(OTHER, Blocks.AIR.defaultBlockState(), QUIET);
        RefusingBlock.removable = false;
    }

    private void rewritten(String name, BlockState intruder, BlockState after, int paid, DyeColor remembered) {
        check(name, () -> {
            pink(level);
            int amount = amount(OTHER, RED);
            onChange = () -> level.setBlock(OTHER, intruder, QUIET);
            cell(OTHER, RED, toRed);
            return onChange == null && level.getBlockState(OTHER) == after && amount(OTHER, RED) == amount - paid
                && original(level, OTHER) == remembered;
        });
    }

    /** Somebody puts wool of the very same color there within one change, and it is still new wool. */
    private void swapped() {
        empty(OTHER, RED);
        check("wool swapped while another block replaces it", () -> {
            pink(level);
            var wool = level.getBlockState(OTHER);
            SwappingBlock.onLight = () -> level.setBlock(OTHER, wool, QUIET);
            boolean reported = level.setBlock(OTHER, DustFixtureMod.SWAPPING.get().defaultBlockState(), QUIET);
            // Without the false answer this would not be the case that a look at the result misses.
            return !reported && SwappingBlock.onLight == null && level.getBlockState(OTHER) == wool && original(level, OTHER) == null;
        });
        check("wool of our color from somebody else", () -> {
            pink(level);
            int amount = amount(OTHER, RED);
            var ours = new BlockState[1];
            onChange = () -> {
                ours[0] = level.getBlockState(OTHER);
                level.setBlock(OTHER, Blocks.STONE.defaultBlockState(), QUIET);
                level.setBlock(OTHER, ours[0], QUIET);
            };
            cell(OTHER, RED, toRed);
            return onChange == null && ours[0] != Blocks.PINK_WOOL.defaultBlockState() && level.getBlockState(OTHER) == ours[0]
                && amount(OTHER, RED) == amount - redCost && original(level, OTHER) == null;
        });
        check("wool of the old color from somebody else", () -> {
            pink(level);
            int amount = amount(OTHER, RED);
            onChange = () -> {
                level.setBlock(OTHER, Blocks.STONE.defaultBlockState(), QUIET);
                level.setBlock(OTHER, Blocks.PINK_WOOL.defaultBlockState(), QUIET);
            };
            cell(OTHER, RED, toRed);
            return onChange == null && level.getBlockState(OTHER).is(Blocks.PINK_WOOL)
                && amount(OTHER, RED) == amount && original(level, OTHER) == null;
        });
    }

    /** Land that is still being loaded may not have its blocks yet, so that is no reason to forget a color. */
    private void stillLoading() {
        var end = level.getServer().getLevel(Level.END);
        var asked = new boolean[1];
        var kept = new boolean[1];
        check("wool in land that is still loading", () -> {
            onLoad = chunk -> {
                var records = chunk.getData(NeoForgeRegistries.ATTACHMENT_TYPES.get(ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", "wool_colors")));
                FlowerFixture.hidden("WoolRecords", "put", records, UNLOADED, DyeColor.WHITE, DyeColor.PINK);
                asked[0] = end.getChunkSource().getChunkNow(chunk.getPos().x, chunk.getPos().z) == chunk;
                FlowerFixture.hidden("WoolColors", "restore", null, FlowerFixture.runtime(), end, chunk, back);
                kept[0] = (boolean) FlowerFixture.hidden("WoolRecords", "has", records, UNLOADED)
                    && !(boolean) FlowerFixture.hidden("WoolColors", "recolorOne", null, end, UNLOADED, toRed);
                FlowerFixture.hidden("WoolRecords", "remove", records, UNLOADED);
            };
            end.getChunk(UNLOADED);
            return asked[0] && kept[0];
        });
    }

    /** While we recolor a block, somebody replaces the one at the same coordinates of another dimension. */
    private void sameCoordinates() {
        var end = level.getServer().getLevel(Level.END);
        var was = end.getBlockState(OTHER);
        check("the same place in another dimension", () -> {
            pink(end);
            level.setBlock(OTHER, Blocks.WHITE_WOOL.defaultBlockState(), QUIET);
            onChange = () -> {
                end.setBlock(OTHER, Blocks.STONE.defaultBlockState(), QUIET);
                end.setBlock(OTHER, Blocks.PINK_WOOL.defaultBlockState(), QUIET);
            };
            fill(OTHER, RED);
            cell(OTHER, RED, toRed);
            return onChange == null && original(end, OTHER) == null && original(level, OTHER) == DyeColor.WHITE;
        });
        end.setBlock(OTHER, was, QUIET);
    }

    /** Loading keeps what a sheep remembers, and dyeing it before its first tick doesn't. */
    private void unticked(Sheep recolored) {
        check("a sheep dyed before its first tick", () -> {
            var sheep = EntityType.SHEEP.create(level);
            sheep.load(recolored.saveWithoutId(new CompoundTag()));
            if (sheep.tickCount != 0 || sheep.getColor() != DyeColor.RED || original(sheep) != DyeColor.BLUE) return false;
            sheep.setColor(DyeColor.WHITE);
            sheep.setColor(DyeColor.RED);
            return original(sheep) == null;
        });
    }

    /** A powder leaves wool alone while it is thin. Canyon grit, because the boot check turns the Dust rules off. */
    private void thinGrit() throws IOException {
        var json = FlowerFixture.shipped(level, "atmosphere_to_wool/canyon_grit");
        json.addProperty("chance_per_check", 1);
        var rule = rule(json);
        int cost = json.get("cost_on_success").getAsInt();
        check("a powder colors wool only when it is dense", () -> {
            level.setBlock(OTHER, Blocks.ORANGE_WOOL.defaultBlockState(), QUIET);
            empty(OTHER, GRIT);
            int least = (int) Math.ceil(json.get("min_fullness").getAsDouble() * WeatheringFixture.amountAndCapacity(level, OTHER, GRIT)[1]);
            emit(OTHER, GRIT, least - 1);
            cell(OTHER, GRIT, rule);
            if (!level.getBlockState(OTHER).is(Blocks.ORANGE_WOOL) || amount(OTHER, GRIT) != least - 1) return false;
            emit(OTHER, GRIT, 1);
            cell(OTHER, GRIT, rule);
            return level.getBlockState(OTHER).is(Blocks.BROWN_WOOL) && amount(OTHER, GRIT) == least - cost;
        });
    }

    /** White wool at {@link #OTHER} that red essence has made pink. */
    private void pink(ServerLevel in) {
        in.setBlock(OTHER, Blocks.WHITE_WOOL.defaultBlockState(), QUIET);
        if (in == level) fill(OTHER, RED);
        FlowerFixture.hidden("WoolColors", "recolorOne", null, in, OTHER, toRed);
        if (!in.getBlockState(OTHER).is(Blocks.PINK_WOOL) || original(in, OTHER) != DyeColor.WHITE)
            throw new IllegalStateException("white wool became " + in.getBlockState(OTHER) + " and remembers " + original(in, OTHER));
    }

    /** Repeats {@code step} until nothing changes. Each time but the last, one color changes and one cost is paid. */
    private void links(String name, String gas, int cost, Runnable step, int atLeast) {
        cases++;
        fill(LEFT, gas);
        for (int links = 0; links < 20; links++) {
            var before = colors();
            int amount = amount(LEFT, gas);
            step.run();
            int changed = 0, paid = amount - amount(LEFT, gas);
            var after = colors();
            for (int i = 0; i < before.size(); i++) if (before.get(i) != after.get(i)) changed++;
            if (changed > 1 || paid != cost * changed) problems.add(name + ": " + before + " became " + after + " for " + paid);
            if (changed > 0) continue;
            if (links < atLeast) problems.add(name + ": stopped after " + links + " links");
            return;
        }
        problems.add(name + ": never ends");
    }

    private List<DyeColor> colors() {
        var colors = new ArrayList<DyeColor>();
        for (var pos : List.of(LIME, PURPLE)) colors.add(color(level, pos));
        for (var sheep : level.getEntitiesOfClass(Sheep.class, new AABB(SHEEP).inflate(2))) colors.add(sheep.getColor());
        return colors;
    }

    private void looks(String name, Sheep sheep, DyeColor first, DyeColor second, DyeColor third,
                       DyeColor firstOriginal, DyeColor secondOriginal, DyeColor thirdOriginal) {
        check(name, () -> color(level, LIME) == first && color(level, PURPLE) == second && sheep.getColor() == third
            && original(level, LIME) == firstOriginal && original(level, PURPLE) == secondOriginal && original(sheep) == thirdOriginal);
    }

    private void check(String name, BooleanSupplier passes) {
        cases++;
        if (!passes.getAsBoolean()) problems.add(name);
    }

    private static DyeColor color(ServerLevel level, BlockPos pos) {
        return (DyeColor) FlowerFixture.hidden("WoolColors", "color", null, level.getBlockState(pos));
    }

    private static DyeColor original(ServerLevel level, BlockPos pos) {
        var records = FlowerFixture.hidden("WoolColors", "records", null, level.getChunkAt(pos));
        return records == null ? null : (DyeColor) FlowerFixture.hidden("WoolRecords", "original", records, pos, color(level, pos));
    }

    private static DyeColor original(Sheep sheep) { return (DyeColor) FlowerFixture.hidden("WoolColors", "original", null, sheep); }

    /** One visit of the running mod's own cell pass, which takes the cost first and returns it on failure. */
    private void cell(BlockPos origin, String gas, Object rule) {
        FlowerFixture.hidden("ForgeAtmospherePrototype", "applyCellRule", FlowerFixture.runtime(), level,
            FlowerFixture.hidden("ForgeAtmospherePrototype", "packCellKey", FlowerFixture.runtime(), level, origin, gas), rule);
    }

    private void visit() {
        FlowerFixture.hidden("WoolColors", "restore", null, FlowerFixture.runtime(), level, level.getChunkAt(LEFT), back);
    }

    private void turn(Sheep sheep, Object rule) {
        FlowerFixture.hidden("WoolColors", "sheepTurn", null, FlowerFixture.runtime(), level, sheep, List.of(rule));
    }

    private int amount(BlockPos pos, String gas) { return WeatheringFixture.amountAndCapacity(level, pos, gas)[0]; }
    private void fill(BlockPos pos, String gas) { emit(pos, gas, 100); }

    private void emit(BlockPos pos, String gas, int amount) {
        if (!(boolean) WeatheringFixture.call("emitPack", level, pos, gas, amount)) throw new IllegalStateException("No " + gas + " accepted at " + pos);
    }

    private void empty(BlockPos pos, String gas) {
        int amount = amount(pos, gas);
        if (amount > 0) FlowerFixture.consume(level, gas, pos, amount);
    }
}
