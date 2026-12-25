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
 * <p>{@code weathering} places, checks and clears the cells of {@link WeatheringFixture}.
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
            .then(Commands.literal("bucket")
                .then(Commands.literal("place").executes(context -> bucket(context.getSource(), "place")))
                .then(Commands.literal("check").executes(context -> bucket(context.getSource(), "check")))
                .then(Commands.literal("launch").executes(context -> bucket(context.getSource(), "launch")))
                .then(Commands.literal("finish").executes(context -> bucket(context.getSource(), "finish")))));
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
