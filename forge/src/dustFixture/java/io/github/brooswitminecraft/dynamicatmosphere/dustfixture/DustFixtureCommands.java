package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereMaterial;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/**
 * Test-only Dust probe for CI boot checks: read one Dust cell, or add Dust to it through the
 * public loaded-only producer boundary every Dust source uses. It keeps no state of its own; the
 * simulation then processes the cell exactly as it would after any other emission.
 *
 * <p>{@code weathering} places and checks the cells of {@link WeatheringFixture}, {@code layers} those of
 * {@link LayerExchangeFixture}, {@code items} those of {@link VanishingItemFixture}, and {@code drops}
 * runs the steps of {@link FallingLiquidFixture}.
 * {@code bucket} makes and checks the throws of {@link BucketFixture}.
 */
public final class DustFixtureCommands {
    public static final String ROOT = "dustfixture";
    public static final int MAX_EMIT = 1_000_000;
    private static final int OPERATOR = 2;

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal(ROOT)
            .requires(source -> source.hasPermission(OPERATOR))
            .then(Commands.literal("status")
                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                    .executes(context -> status(context.getSource(),
                        BlockPosArgument.getLoadedBlockPos(context, "pos")))))
            .then(Commands.literal("emit")
                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                    .then(Commands.argument("amount", IntegerArgumentType.integer(1, MAX_EMIT))
                        .executes(context -> emit(context.getSource(),
                            BlockPosArgument.getLoadedBlockPos(context, "pos"),
                            IntegerArgumentType.getInteger(context, "amount"))))))
            .then(Commands.literal("weathering")
                .then(Commands.literal("place").executes(context -> weathering(context.getSource(), "place")))
                .then(Commands.literal("check").executes(context -> weathering(context.getSource(), "check"))))
            .then(Commands.literal("layers")
                .then(Commands.literal("place").executes(context -> layers(context.getSource(), true)))
                .then(Commands.literal("check").executes(context -> layers(context.getSource(), false))))
            .then(Commands.literal("items")
                .then(Commands.literal("place").executes(context -> items(context.getSource(), "place")))
                .then(Commands.literal("check").executes(context -> items(context.getSource(), "check")))
                .then(Commands.literal("untouched").executes(context -> items(context.getSource(), "untouched")))
                .then(Commands.literal("state").executes(context -> items(context.getSource(), "state"))))
            .then(Commands.literal("snow").executes(context -> snow(context.getSource())))
            .then(Commands.literal("glowstone").executes(context -> glowstone(context.getSource())))
            .then(Commands.literal("bucket")
                .then(Commands.literal("place").executes(context -> bucket(context.getSource(), "place")))
                .then(Commands.literal("check").executes(context -> bucket(context.getSource(), "check")))
                .then(Commands.literal("launch").executes(context -> bucket(context.getSource(), "launch")))
                .then(Commands.literal("finish").executes(context -> bucket(context.getSource(), "finish"))))
            .then(drops()));
    }

    private static int snow(CommandSourceStack source) {
        try {
            var level = source.getServer().overworld();
            if (!SnowFixture.ready(level)) {
                source.sendFailure(Component.literal("Snow fixture not ready"));
                return 0;
            }
            int cases = SnowFixture.check(level);
            source.sendSuccess(() -> Component.literal("Snow check: " + cases + " cases, no problems"), false);
            return 1;
        } catch (ReflectiveOperationException | RuntimeException e) {
            source.sendFailure(Component.literal("Snow check failed: " + e));
            return 0;
        }
    }

    private static int glowstone(CommandSourceStack source) {
        try {
            String line = NaturalGlowstoneFixture.check(source.getServer().getLevel(net.minecraft.world.level.Level.NETHER));
            source.sendSuccess(() -> Component.literal("Natural glowstone: " + line), false);
            return 1;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("Natural glowstone failed: " + e));
            return 0;
        }
    }

    /** Each step of {@link FallingLiquidFixture}, in the order the boot check runs them. */
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> drops() {
        var drops = Commands.literal("drops");
        for (String step : new String[] {"place", "landed", "nether", "nether-landed", "edge", "hang", "restarted", "release", "released"})
            drops.then(Commands.literal(step).executes(context -> drops(context.getSource(), step)));
        return drops;
    }

    private static int drops(CommandSourceStack source, String step) {
        ServerLevel level = source.getServer().overworld();
        try {
            if (!FallingLiquidFixture.ready(level) || step.equals("nether") && !FallingLiquidFixture.hasTurns(level)) {
                source.sendFailure(Component.literal("Drop shafts are not ready"));
                return 0;
            }
            int moved = 0;
            var problems = java.util.List.<String>of();
            switch (step) {
                case "place" -> problems = FallingLiquidFixture.place(level);
                case "nether" -> problems = FallingLiquidFixture.nether(level, false);
                case "nether-landed" -> problems = FallingLiquidFixture.nether(level, true);
                case "edge" -> problems = FallingLiquidFixture.edge(level);
                case "hang" -> moved = FallingLiquidFixture.hang(level);
                case "release" -> moved = FallingLiquidFixture.release(level);
                default -> problems = FallingLiquidFixture.check(level, !step.equals("landed"), step.equals("released"));
            }
            var found = problems;
            int count = moved;
            found.stream().limit(20).forEach(problem ->
                source.sendSuccess(() -> Component.literal("Drop problem: " + problem), false));
            source.sendSuccess(() -> Component.literal("Drop step " + step + ": moved=" + count
                + ", loaded=" + FallingLiquidFixture.loaded + ", problems=" + found.size()), false);
            return 1;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("Drop step " + step + " failed: " + e));
            return 0;
        }
    }

    private static int weathering(CommandSourceStack source, String action) {
        ServerLevel level = source.getLevel();
        try {
            var cells = WeatheringFixture.cells(level);
            if (!WeatheringFixture.ready(level, cells)) {
                source.sendFailure(Component.literal("Weathering cells are not ready"));
                return 0;
            }
            String line = switch (action) {
                case "place" -> {
                    WeatheringFixture.place(level, cells);
                    yield "Weathering cells placed: " + cells.size();
                }
                default -> {
                    var report = WeatheringFixture.check(level, cells);
                    report.problems().stream().limit(20).forEach(problem ->
                        source.sendSuccess(() -> Component.literal("Weathering problem: " + problem), false));
                    yield report.line();
                }
            };
            source.sendSuccess(() -> Component.literal(line), false);
            return 1;
        } catch (java.io.IOException | RuntimeException e) {
            source.sendFailure(Component.literal("Weathering " + action + " failed: " + e));
            return 0;
        }
    }

    private static int layers(CommandSourceStack source, boolean place) {
        ServerLevel level = source.getLevel();
        try {
            var cells = LayerExchangeFixture.cells(level);
            if (!LayerExchangeFixture.ready(level, cells)) {
                source.sendFailure(Component.literal("Layer cells are not ready"));
                return 0;
            }
            if (place) LayerExchangeFixture.place(level, cells);
            var problems = place ? java.util.List.<String>of() : LayerExchangeFixture.check(level, cells);
            problems.stream().limit(20).forEach(problem ->
                source.sendSuccess(() -> Component.literal("Layer problem: " + problem), false));
            source.sendSuccess(() -> Component.literal(place ? "Layer cells placed: " + cells.size()
                : "Layer check: right=" + (cells.size() - problems.size()) + " after " + RefusingLayer.refusals
                    + " attempts, problems=" + problems.size()), false);
            return 1;
        } catch (java.io.IOException | RuntimeException e) {
            source.sendFailure(Component.literal("Layer cells failed: " + e));
            return 0;
        }
    }

    private static int items(CommandSourceStack source, String step) {
        ServerLevel level = source.getLevel();
        try {
            if (step.equals("state")) {
                String state = VanishingItemFixture.state(level);
                source.sendSuccess(() -> Component.literal("Item state: " + state), false);
                return 1;
            }
            if (!VanishingItemFixture.ready(level)) {
                source.sendFailure(Component.literal("Item cells are not ready"));
                return 0;
            }
            if (step.equals("place")) {
                int cells = VanishingItemFixture.place(level);
                source.sendSuccess(() -> Component.literal("Item cells placed: " + cells), false);
                return 1;
            }
            var problems = step.equals("check") ? VanishingItemFixture.check(level) : VanishingItemFixture.untouched(level);
            problems.stream().limit(20).forEach(problem ->
                source.sendSuccess(() -> Component.literal("Item problem: " + problem), false));
            source.sendSuccess(() -> Component.literal("Item check: dropped=" + VanishingItemFixture.dropped
                + " vanished=" + VanishingItemFixture.vanished + " taken=" + VanishingItemFixture.taken + " stored=" + VanishingItemFixture.stored
                + " loaded=" + VanishingItemFixture.loaded + " problems=" + problems.size()), false);
            return 1;
        } catch (java.io.IOException | RuntimeException e) {
            source.sendFailure(Component.literal("Item cells failed: " + e));
            return 0;
        }
    }

    private static int bucket(CommandSourceStack source, String action) {
        ServerLevel level = source.getLevel();
        try {
            if (!BucketFixture.ready(level)) {
                source.sendFailure(Component.literal("Bucket shafts are not ready"));
                return 0;
            }
            var problems = new java.util.ArrayList<String>();
            String line = switch (action) {
                case "place", "launch" -> {
                    problems.addAll(action.equals("place") ? BucketFixture.place(level) : BucketFixture.launch(level));
                    yield "Bucket throws made: " + action + ", problems=" + problems.size();
                }
                default -> BucketFixture.check(level, action.equals("finish"), problems);
            };
            problems.stream().limit(20).forEach(problem ->
                source.sendSuccess(() -> Component.literal("Bucket problem: " + problem), false));
            source.sendSuccess(() -> Component.literal(line), false);
            return 1;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("Bucket " + action + " failed: " + e));
            return 0;
        }
    }

    public static String describe(BlockPos pos, int amount, int capacity) {
        return "Dust cell at " + pos.getX() + "," + pos.getY() + "," + pos.getZ()
            + ": amount=" + amount + ", capacity=" + capacity;
    }

    private static int status(CommandSourceStack source, BlockPos pos) {
        ServerLevel level = source.getLevel();
        var state = DynamicAtmosphereMod.materialState(level, AtmosphereMaterial.DUST, pos);
        if (state.isEmpty()) {
            source.sendFailure(Component.literal("Dust cell at " + pos.toShortString() + " is not loaded"));
            return 0;
        }
        var cell = state.orElseThrow();
        source.sendSuccess(() -> Component.literal(describe(pos, cell.amount(), cell.capacity())), false);
        return 1;
    }

    private static int emit(CommandSourceStack source, BlockPos pos, int amount) {
        if (!DynamicAtmosphereMod.emitMaterial(source.getLevel(), AtmosphereMaterial.DUST, pos, amount)) {
            source.sendFailure(Component.literal("Dust emit at " + pos.toShortString() + " was not accepted"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Dust emitted " + amount + " at "
            + pos.getX() + "," + pos.getY() + "," + pos.getZ()), false);
        return 1;
    }

    private DustFixtureCommands() { }
}
