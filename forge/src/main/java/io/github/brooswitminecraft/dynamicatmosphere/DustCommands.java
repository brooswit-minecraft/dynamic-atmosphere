package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/**
 * Operator-only Dust probe for runtime checks: read one Dust cell, or add Dust to it through the
 * same loaded-only producer boundary every Dust source uses. It keeps no state of its own; the
 * simulation then processes the cell exactly as it would after any other emission.
 */
final class DustCommands {
    static final int MAX_EMIT = 1_000_000;

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("dynamicatmosphere")
            .requires(source -> source.hasPermission(AtmosphericDumpSafety.REQUIRED_PERMISSION_LEVEL))
            .then(Commands.literal("dust")
                .then(Commands.literal("status")
                    .then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(context -> status(context.getSource(),
                            BlockPosArgument.getLoadedBlockPos(context, "pos")))))
                .then(Commands.literal("emit")
                    .then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .then(Commands.argument("amount", IntegerArgumentType.integer(1, MAX_EMIT))
                            .executes(context -> emit(context.getSource(),
                                BlockPosArgument.getLoadedBlockPos(context, "pos"),
                                IntegerArgumentType.getInteger(context, "amount"))))))));
    }

    static String describe(BlockPos pos, int amount, int capacity) {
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

    private DustCommands() { }
}
