package io.github.brooswitminecraft.dynamicatmosphere;

import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Bounded Dust transformations, called only for a Dust cell already selected by the simulation. */
public final class DustTransformations {
    /** Default of the server config key {@code dust.gravelChance}, kept under its old name for existing configs. */
    static final double DEPOSIT_CHANCE = 1.0 / 16.0;

    public enum Result {
        NONE,
        MUD,
        DIRT_LAYER
    }

    static double mudChance(int amount, int capacity) {
        if (amount <= 0 || capacity <= 0) return 0;
        return Math.clamp((amount / (double) capacity - 0.5) * 2.0, 0.0, 1.0);
    }

    static int mudCost(int currentAmount) {
        return currentAmount <= 0 ? 0 : Math.floorDiv(currentAmount, 2) + Math.floorMod(currentAmount, 2);
    }

    static boolean depositsDirtLayer(int amount, int capacity, double roll) {
        return depositsDirtLayer(amount, capacity, roll, DEPOSIT_CHANCE);
    }

    static boolean depositsDirtLayer(int amount, int capacity, double roll, double chance) {
        return capacity > 0 && amount > capacity && roll >= 0 && roll < chance;
    }

    static int depositCost(int currentAmount) {
        return AtmosphereCondensation.consumedAmount(currentAmount);
    }

    /** At most one conversion and eight block reads per invocation. */
    public static Result process(ServerLevel level, BlockPos source, DoubleSupplier rolls) {
        double depositChance = DynamicAtmosphereServerConfig.snapshot().dust().gravelChance();
        Optional<AtmosphereMaterialState> stateResult =
            DynamicAtmosphereMod.materialState(level, AtmosphereMaterial.DUST, source);
        if (stateResult.isEmpty()) return Result.NONE;
        AtmosphereMaterialState state = stateResult.orElseThrow();
        BlockPos origin = cellOrigin(source);

        double mudRoll = rolls.getAsDouble();
        if (mudRoll >= 0 && mudRoll < mudChance(state.amount(), state.capacity())) {
            BlockPos water = find(origin, level, true);
            if (water != null) {
                var previous = level.getBlockState(water);
                int cost = mudCost(state.amount());
                if (cost > 0 && level.setBlock(water, Blocks.MUD.defaultBlockState(), Block.UPDATE_ALL)) {
                    if (DynamicAtmosphereMod.consumeMaterial(level, AtmosphereMaterial.DUST, source, cost)) {
                        return Result.MUD;
                    }
                    level.setBlock(water, previous, Block.UPDATE_ALL);
                }
            }
        }

        if (depositsDirtLayer(state.amount(), state.capacity(), rolls.getAsDouble(), depositChance)) {
            int cost = depositCost(state.amount());
            if (cost > 0 && depositDirtLayer(level, origin,
                () -> DynamicAtmosphereMod.consumeMaterial(level, AtmosphereMaterial.DUST, source, cost))) {
                return Result.DIRT_LAYER;
            }
        }
        return Result.NONE;
    }

    /**
     * Adds exactly one Layered Blocks dirt layer in the cell: a new one-layer stack at the first
     * supported empty position, or one more layer on the first dirt stack that has room, whichever
     * comes first in the same y, z, x order the cell has always been scanned in. Never writes over
     * any other block or fluid, and debits Dust only once the layer is in place.
     */
    private static boolean depositDirtLayer(ServerLevel level, BlockPos origin, BooleanSupplier debit) {
        Block dirtLayer = LayeredSlopesMod.LAYERED_DIRT.get();
        int size = AtmosphereMaterial.DUST.cellSize();
        Optional<DirtLayerDeposition.Choice> choice = DirtLayerDeposition.firstEligible(size * size * size,
            index -> spot(level, positionAt(origin, index, size), dirtLayer));
        if (choice.isEmpty()) return false;
        BlockPos target = positionAt(origin, choice.orElseThrow().index(), size);
        DirtLayerDeposition.Placement placement = choice.orElseThrow().placement();
        BlockState previous = level.getBlockState(target);
        BlockState base = placement.stacked() ? previous : dirtLayer.defaultBlockState();
        BlockState next = base.setValue(LayeredBlock.ANCHOR, placement.anchor())
            .setValue(LayeredBlock.LAYERS, placement.layers());
        return DirtLayerDeposition.commit(
            () -> level.setBlock(target, next, Block.UPDATE_ALL),
            debit,
            () -> level.setBlock(target, previous, Block.UPDATE_ALL));
    }

    private static DirtLayerDeposition.Spot spot(BlockGetter level, BlockPos pos, Block dirtLayer) {
        BlockState state = level.getBlockState(pos);
        if (state.is(dirtLayer)) {
            return DirtLayerDeposition.Spot.dirtLayer(state.getValue(LayeredBlock.ANCHOR), state.getValue(LayeredBlock.LAYERS));
        }
        if (!state.isAir()) return DirtLayerDeposition.Spot.other();
        return DirtLayerDeposition.Spot.air(supports(level.getBlockState(pos.below())),
            supports(level.getBlockState(pos.above())));
    }

    private static boolean supports(BlockState neighbour) {
        return DirtLayerDeposition.supports(neighbour.isAir(), !neighbour.getFluidState().isEmpty());
    }

    /** Index order matches {@link #find}: x fastest, then z, then y. */
    static BlockPos positionAt(BlockPos origin, int index, int size) {
        return origin.offset(index % size, index / (size * size), (index / size) % size);
    }

    private static BlockPos cellOrigin(BlockPos source) {
        int size = AtmosphereMaterial.DUST.cellSize();
        return new BlockPos(Math.floorDiv(source.getX(), size) * size,
            Math.floorDiv(source.getY(), size) * size, Math.floorDiv(source.getZ(), size) * size);
    }

    private static BlockPos find(BlockPos origin, ServerLevel level, boolean water) {
        int size = AtmosphereMaterial.DUST.cellSize();
        for (int y = 0; y < size; y++) {
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    BlockPos candidate = origin.offset(x, y, z);
                    var state = level.getBlockState(candidate);
                    if (water ? state.is(Blocks.WATER) : state.isAir()) return candidate;
                }
            }
        }
        return null;
    }

    private DustTransformations() { }
}
