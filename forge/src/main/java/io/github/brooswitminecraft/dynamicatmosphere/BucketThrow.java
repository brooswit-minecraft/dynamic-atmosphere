package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.authlib.GameProfile;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.DefaultDispenseItemBehavior;
import net.minecraft.core.dispenser.DispenseItemBehavior;
import net.minecraft.core.dispenser.OptionalDispenseItemBehavior;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Throws what a filled water or lava bucket holds instead of pouring it at once. The liquid travels
 * as a {@link FallingCondensation} drop, so it is never a block in the air. The drop comes first and
 * the bucket is emptied only when it is really there; a throw that can't start changes nothing.
 */
final class BucketThrow {
    /** Marks thrown drops. They never merge, and are counted and limited apart from condensed ones. */
    static final String RULE = DynamicAtmosphereMod.MODID + ":bucket_throw";
    private static final Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private BucketThrow() { }

    /** Runs on both sides with the same answer, so a client never shows a pour the server won't do. */
    static void onUse(PlayerInteractEvent.RightClickItem event) {
        var stack = event.getItemStack();
        var liquid = liquid(stack);
        if (liquid == null || pours(event.getEntity(), event.getLevel(), stack, liquid)) return;
        boolean done = !(event.getEntity() instanceof ServerPlayer player) || launch(player, event, stack, liquid);
        event.setCancellationResult(done ? InteractionResult.sidedSuccess(event.getLevel().isClientSide()) : InteractionResult.FAIL);
        event.setCanceled(true);
    }

    /** The uses that stay as they were without this class. */
    private static boolean pours(Player player, Level level, ItemStack stack, LiquidBlock liquid) {
        if (!DynamicAtmosphereServerConfig.snapshot().bucketThrow().enabled() || player.isSecondaryUseActive()
            || player.isFakePlayer() || !player.mayBuild() || boils(level, liquid) || !FlowingFluidsLink.handles(liquid)) return true;
        Vec3 eye = player.getEyePosition();
        var head = BlockPos.containing(eye);
        if (eye.y < head.getY() + level.getFluidState(head).getHeight(level, head)) return true;
        if (liquid != Blocks.WATER || units(stack) < LiquidLoad.MAX_UNITS) return false;
        // A full water bucket aimed at a block that can be waterlogged still waterlogs it.
        var hit = level.clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(player.blockInteractionRange())),
            ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, player));
        if (hit.getType() != HitResult.Type.BLOCK) return false;
        var state = level.getBlockState(hit.getBlockPos());
        return state.getBlock() instanceof LiquidBlockContainer block
            && block.canPlaceLiquid(player, level, hit.getBlockPos(), state, Fluids.WATER);
    }

    private static boolean launch(ServerPlayer player, PlayerInteractEvent.RightClickItem event, ItemStack stack, LiquidBlock liquid) {
        var level = player.serverLevel();
        Vec3 eye = player.getEyePosition();
        if (!level.mayInteract(player, BlockPos.containing(eye)) || !send(level, eye,
                player.getLookAngle().scale(speed()), liquid, units(stack), player.getGameProfile())) return false;
        player.awardStat(Stats.ITEM_USED.get(stack.getItem()));
        if (!player.hasInfiniteMaterials())
            player.setItemInHand(event.getHand(), ItemUtils.createFilledResult(stack, player, new ItemStack(Items.BUCKET)));
        sound(level, eye, liquid, SoundSource.PLAYERS);
        return true;
    }

    /** Throws {@code units} levels with the drop's middle at {@code from}. False when nothing was thrown. */
    static boolean send(ServerLevel level, Vec3 from, Vec3 motion, LiquidBlock liquid, int units, @Nullable GameProfile owner) {
        return level.isPositionEntityTicking(BlockPos.containing(from)) && FallingCondensation.launch(level,
            from.subtract(0, DynamicAtmosphereRegistry.FALLING_CONDENSATION.get().getHeight() / 2, 0), motion, liquid,
            new LiquidLoad(units, 0), gas(liquid), RULE, owner);
    }

    /** Wraps what dispensers do with filled buckets now, Flowing Fluids' own handling included. */
    static void registerDispensers() {
        for (var item : List.of(Items.WATER_BUCKET, Items.LAVA_BUCKET)) {
            var known = DispenserBlock.DISPENSER_REGISTRY.get(item);
            DispenseItemBehavior before = known == null ? new DefaultDispenseItemBehavior() : known;
            DispenserBlock.DISPENSER_REGISTRY.put(item, (source, stack) ->
                (dispenserThrows(source, stack) ? THROW : before).dispense(source, stack));
        }
    }

    private static final OptionalDispenseItemBehavior THROW = new OptionalDispenseItemBehavior() {
        @Override
        protected ItemStack execute(BlockSource source, ItemStack stack) {
            var liquid = liquid(stack);
            var from = DispenserBlock.getDispensePosition(source);
            var start = new Vec3(from.x(), from.y(), from.z());
            var way = Vec3.atLowerCornerOf(source.state().getValue(DispenserBlock.FACING).getNormal());
            setSuccess(liquid != null && send(source.level(), start, way.scale(speed()), liquid, units(stack), null));
            if (!isSuccess()) return stack;
            sound(source.level(), start, liquid, SoundSource.BLOCKS);
            return consumeWithRemainder(source, stack, new ItemStack(Items.BUCKET));
        }
    };

    /** Only into an open dry block; filling the block in front, or liquid already there, works as before. */
    private static boolean dispenserThrows(BlockSource source, ItemStack stack) {
        var config = DynamicAtmosphereServerConfig.snapshot().bucketThrow();
        var level = source.level();
        var liquid = liquid(stack);
        if (!config.enabled() || !config.dispensers() || liquid == null || boils(level, liquid) || !FlowingFluidsLink.handles(liquid)) return false;
        var front = source.pos().relative(source.state().getValue(DispenserBlock.FACING));
        var state = level.getBlockState(front);
        return state.getFluidState().isEmpty() && state.getCollisionShape(level, front).isEmpty()
            && !(state.getBlock() instanceof LiquidBlockContainer) && level.mayInteract(actor(level, null), front);
    }

    /**
     * Asks spawn protection and every listener to block placing whether the thrower may turn the block
     * at {@code pos} into {@code liquid}, before that happens. Nothing has to be undone after a no.
     */
    static boolean mayPlace(ServerLevel level, BlockPos pos, BlockState liquid, @Nullable GameProfile owner) {
        var actor = actor(level, owner);
        return level.mayInteract(actor, pos) && !NeoForge.EVENT_BUS.post(new Asked(
            BlockSnapshot.create(level.dimension(), level, pos), level.getBlockState(pos.below()), actor, liquid)).isCanceled();
    }

    /**
     * The usual place event for liquid that is not in the world yet. A player's event reads the placed
     * block from the world, which would show listeners the old block, so this one says what is to come.
     */
    static final class Asked extends BlockEvent.EntityPlaceEvent {
        private final BlockState liquid;

        private Asked(BlockSnapshot old, BlockState against, Entity actor, BlockState liquid) {
            super(old, against, actor);
            this.liquid = liquid;
        }

        @Override public BlockState getPlacedBlock() { return liquid; }
        @Override public BlockState getState() { return liquid; }
    }

    /** The thrower where present, else a stand-in with the same identity; dispensers act as the game itself. */
    private static ServerPlayer actor(ServerLevel level, @Nullable GameProfile owner) {
        if (owner == null) return FakePlayerFactory.getMinecraft(level);
        var player = level.getServer().getPlayerList().getPlayer(owner.getId());
        return player != null && player.serverLevel() == level ? player : FakePlayerFactory.get(level, owner);
    }

    private static @Nullable LiquidBlock liquid(ItemStack stack) {
        return stack.is(Items.WATER_BUCKET) ? (LiquidBlock) Blocks.WATER : stack.is(Items.LAVA_BUCKET) ? (LiquidBlock) Blocks.LAVA : null;
    }

    /** Flowing Fluids keeps a partly filled bucket's missing levels as damage. */
    static int units(ItemStack stack) { return Math.clamp(LiquidLoad.MAX_UNITS - stack.getDamageValue(), 0, LiquidLoad.MAX_UNITS); }

    private static boolean boils(Level level, LiquidBlock liquid) { return liquid == Blocks.WATER && level.dimensionType().ultraWarm(); }

    private static double speed() { return DynamicAtmosphereServerConfig.snapshot().bucketThrow().speed(); }

    private static void sound(ServerLevel level, Vec3 at, LiquidBlock liquid, SoundSource source) {
        level.playSound(null, at.x, at.y, at.z, liquid == Blocks.LAVA ? SoundEvents.BUCKET_EMPTY_LAVA : SoundEvents.BUCKET_EMPTY, source, 1, 1);
    }

    /** The gas that thrown liquid becomes when it finds no room at all. */
    static String gas(LiquidBlock liquid) {
        return liquid == Blocks.LAVA ? AtmosphereMaterial.NETHER_FOG.key() : "dynamicatmosphere:vapor";
    }

    /** What {@code units} of thrown lava are worth as Nether Fog, in {@link FogShare} parts. */
    static long fogParts(int units) {
        var fog = DynamicAtmosphereServerConfig.snapshot().netherFog();
        return FogShare.parts(units, fog.lavaRainCost(), fog.lavaRain());
    }

    /** Flowing Fluids' public API, reached without a compile-time dependency. */
    private static final class FlowingFluidsLink {
        private static final MethodHandle ENABLED, MODIFIES;

        static {
            MethodHandle enabled = null, modifies = null;
            try {
                var api = Class.forName("traben.flowing_fluids.api.FlowingFluidsAPI", true, BucketThrow.class.getClassLoader());
                var lookup = MethodHandles.publicLookup();
                Object ours = lookup.findStatic(api, "getInstance", MethodType.methodType(api, String.class)).invoke(DynamicAtmosphereMod.MODID);
                enabled = lookup.findVirtual(api, "isModEnabled", MethodType.methodType(boolean.class)).bindTo(ours);
                modifies = lookup.findVirtual(api, "doesModifyThisFluid", MethodType.methodType(boolean.class, Fluid.class)).bindTo(ours);
            } catch (Throwable missing) {
                LOGGER.info("Flowing Fluids' API was not found; buckets pour as usual");
                enabled = null;
            }
            ENABLED = enabled;
            MODIFIES = modifies;
        }

        static boolean handles(LiquidBlock liquid) {
            if (ENABLED == null) return false;
            try {
                return (boolean) ENABLED.invokeExact() && (boolean) MODIFIES.invokeExact((Fluid) (liquid == Blocks.LAVA ? Fluids.LAVA : Fluids.WATER));
            } catch (RuntimeException | Error failure) {
                throw failure;
            } catch (Throwable failure) {
                throw new IllegalStateException("Flowing Fluids refused a question", failure);
            }
        }
    }
}
