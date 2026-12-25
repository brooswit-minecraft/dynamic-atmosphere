package io.github.brooswitminecraft.dynamicatmosphere.qafixture;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGridLayout;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;

/** Test-only operator commands. Nothing here is registered by, or shipped in, Dynamic Atmosphere. */
public final class QaFixtureCommands {
    public static final String ROOT = "qafixture";
    static final double DEFAULT_CROSSWIND_RADIUS = 48;
    static final double DEFAULT_MEASURE_RADIUS = 24;
    private static final int OPERATOR = 2;
    private static final int DEMO_PARTICLES = 24;
    private static final int[][] DEMO_CELL_OFFSETS = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private interface SetCrosswind {
        String set(CommandContext<CommandSourceStack> context, double x, double z, double radius)
            throws CommandSyntaxException;
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal(ROOT)
            .requires(source -> source.hasPermission(OPERATOR))
            .then(Commands.literal("illumination")
                .then(Commands.literal("prepare").executes(context -> QaIllumination.run(context.getSource(), "prepare")))
                .then(Commands.literal("probe").executes(context -> QaIllumination.run(context.getSource(), "probe")))
                .then(Commands.literal("inspect").executes(context -> QaIllumination.run(context.getSource(),"inspect")))
                .then(Commands.literal("ready").executes(context -> QaIllumination.run(context.getSource(),"ready")))
                .then(Commands.literal("door").executes(context -> QaIllumination.run(context.getSource(), "door")))
                .then(Commands.literal("seal").executes(context -> QaIllumination.run(context.getSource(), "seal")))
                .then(Commands.literal("held").executes(context -> QaIllumination.run(context.getSource(), "held")))
                .then(Commands.literal("mainheld").executes(context -> QaIllumination.run(context.getSource(), "mainheld")))
                .then(Commands.literal("switchSoul").executes(context -> QaIllumination.run(context.getSource(),"switchSoul")))
                .then(Commands.literal("switchWarm").executes(context -> QaIllumination.run(context.getSource(),"switchWarm")))
                .then(Commands.literal("move").executes(context -> QaIllumination.run(context.getSource(),"move")))
                .then(Commands.literal("wetTransition").executes(context -> QaIllumination.run(context.getSource(),"wetTransition")))
                .then(Commands.literal("unarm").executes(context -> QaIllumination.run(context.getSource(),"unarm")))
                .then(Commands.literal("heldprobe").executes(context -> QaIllumination.run(context.getSource(), "heldprobe")))
                .then(Commands.literal("wet").executes(context -> QaIllumination.run(context.getSource(), "wet")))
                .then(Commands.literal("wetprobe").executes(context -> QaIllumination.run(context.getSource(), "wetprobe")))
                .then(Commands.literal("airborne").executes(context -> QaIllumination.run(context.getSource(), "airborne")))
                .then(Commands.literal("fallprobe").executes(context -> QaIllumination.run(context.getSource(), "fallprobe")))
                .then(Commands.literal("shared").executes(context -> QaIllumination.run(context.getSource(),"shared")))
                .then(Commands.literal("sharedRemove").executes(context -> QaIllumination.run(context.getSource(),"sharedRemove")))
                .then(Commands.literal("unloadedProbe").executes(context -> QaIllumination.run(context.getSource(),"unloadedProbe")))
                .then(Commands.literal("vapor").executes(context -> QaIllumination.run(context.getSource(),"vapor")))
                .then(Commands.literal("glow").executes(context -> QaIllumination.run(context.getSource(),"glow")))
                .then(Commands.literal("remove").executes(context -> QaIllumination.run(context.getSource(), "remove"))))
            .then(Commands.literal("demo").executes(context -> demo(context.getSource())))
            .then(Commands.literal("wind")
                .then(Commands.literal("probe").executes(context -> {
                    var player = context.getSource().getPlayerOrException();
                    return feedback(context, QaPlayerWind.probe(player, player.serverLevel()));
                }))
                .then(crosswind((context, x, z, radius) -> QaPlayerWind.setCrosswind(
                    context.getSource().getPlayerOrException(), x, z, radius)))
                .then(Commands.literal("clear")
                    .executes(context -> feedback(context, QaPlayerWind.clearCrosswind())))
                .then(Commands.literal("measure")
                    .then(Commands.argument("ticks", IntegerArgumentType.integer(20, 1200))
                        .executes(context -> {
                            var player = context.getSource().getPlayerOrException();
                            return feedback(context, QaPlayerWind.startMeasure(player, player.serverLevel(),
                                IntegerArgumentType.getInteger(context, "ticks")));
                        })))
                .then(Commands.literal("entities")
                    .then(crosswind((context, x, z, radius) -> QaEntityWind.setCrosswind(
                        context.getSource().getLevel(), context.getSource().getPosition(), x, z, radius)))
                    .then(Commands.literal("clear")
                        .executes(context -> feedback(context, QaEntityWind.clearCrosswind())))
                    .then(Commands.literal("measure")
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(20, 1200))
                            .executes(context -> measureEntities(context, DEFAULT_MEASURE_RADIUS))
                            .then(Commands.argument("radius", DoubleArgumentType.doubleArg(2, 128))
                                .executes(context -> measureEntities(context,
                                    DoubleArgumentType.getDouble(context, "radius")))))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> crosswind(SetCrosswind action) {
        return Commands.literal("crosswind")
            .then(Commands.argument("x", DoubleArgumentType.doubleArg(-1, 1))
                .then(Commands.argument("z", DoubleArgumentType.doubleArg(-1, 1))
                    .executes(context -> setCrosswind(context, action, DEFAULT_CROSSWIND_RADIUS))
                    .then(Commands.argument("radius", DoubleArgumentType.doubleArg(4, 512))
                        .executes(context -> setCrosswind(context, action,
                            DoubleArgumentType.getDouble(context, "radius"))))));
    }

    private static int setCrosswind(CommandContext<CommandSourceStack> context, SetCrosswind action, double radius)
            throws CommandSyntaxException {
        return feedback(context, action.set(context, DoubleArgumentType.getDouble(context, "x"),
            DoubleArgumentType.getDouble(context, "z"), radius));
    }

    private static int measureEntities(CommandContext<CommandSourceStack> context, double radius) {
        var source = context.getSource();
        return feedback(context, QaEntityWind.startMeasure(source, source.getLevel(),
            IntegerArgumentType.getInteger(context, "ticks"), radius));
    }

    private static int feedback(CommandContext<CommandSourceStack> context, String message) {
        context.getSource().sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    /** Adds a full cell of Vapor to the player's cell and its four horizontal neighbours. */
    private static int demo(CommandSourceStack source) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        var level = player.serverLevel();
        int filled = 0;
        for (int[] offset : DEMO_CELL_OFFSETS) {
            var pos = player.blockPosition().offset(
                offset[0] * AtmosphereGridLayout.CELL_SIZE, 0, offset[1] * AtmosphereGridLayout.CELL_SIZE);
            if (DynamicAtmosphereMod.emitVapor(level, pos, AtmosphereGridLayout.FULL_CELL)) filled++;
        }
        level.sendParticles(player, ParticleTypes.CLOUD, false,
            player.getX(), player.getY() + 1.2, player.getZ(), DEMO_PARTICLES, 2.5, 0.7, 2.5, 0.02);
        int cells = filled;
        source.sendSuccess(() -> Component.literal("Vapor demo added a full cell of Vapor to " + cells
            + " loaded cells and " + DEMO_PARTICLES + " vanilla cloud particles."), false);
        return filled;
    }

    private QaFixtureCommands() { }
}
