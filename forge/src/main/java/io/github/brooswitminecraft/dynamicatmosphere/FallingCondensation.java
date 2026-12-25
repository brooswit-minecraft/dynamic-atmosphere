package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Condensed liquid on its way down: water from Vapor, lava from Nether Fog. It carries an exact
 * amount, falls like a falling block, and becomes liquid blocks only where it lands. Nothing else
 * uses it. What cannot be placed in the end goes back into the air it came from,
 * and what the air has no room for yet stays with the drop: it never drops anything it was paid.
 */
public final class FallingCondensation extends Entity {
    private static final EntityDataAccessor<BlockState> LIQUID =
        SynchedEntityData.defineId(FallingCondensation.class, EntityDataSerializers.BLOCK_STATE);
    /** Falling block motion. */
    private static final double GRAVITY = 0.04, DRAG = 0.98;
    private static final int RETRY_TICKS = 20;
    /** Drops now in each loaded level; server thread only. */
    private static final Map<ServerLevel, int[]> LIVE = new WeakHashMap<>();
    private static long formed, merged, landed, returned;

    private LiquidLoad load = LiquidLoad.EMPTY;
    private String material = "";
    /** The rule that formed it; drops of different rules never merge. */
    private String rule = "";
    private int age;
    private int resting;
    private boolean counted;

    public FallingCondensation(EntityType<? extends FallingCondensation> type, Level level) {
        super(type, level);
        blocksBuilding = false;
    }

    /**
     * Sends {@code load} of {@code liquid} down from the middle of {@code pos}. False, with nothing
     * changed, when the place is not ticking or the dimension already holds its full number of drops.
     */
    static boolean spawn(ServerLevel level, BlockPos pos, LiquidBlock liquid, LiquidLoad load, String material, String rule) {
        var config = DynamicAtmosphereServerConfig.snapshot().fallingLiquid();
        if (load.units() == 0 || !config.enabled() || !level.isPositionEntityTicking(pos)) return false;
        var cell = new AABB(pos).inflate(1.5);
        for (var other : level.getEntitiesOfClass(FallingCondensation.class, cell, Entity::isAlive)) {
            // A lava shower's deposit stays the size it was, so those never join.
            var both = other.liquid() == liquid && other.material.equals(material) && other.rule.equals(rule)
                && !rule.equals(NetherLavaRain.DROP_RULE) ? other.load.plus(load) : null;
            if (both == null) continue;
            other.load = both;
            merged++;
            return true;
        }
        return launch(level, new Vec3(pos.getX() + 0.5, pos.getY() + 0.375, pos.getZ() + 0.5), Vec3.ZERO, liquid, load, material, rule);
    }

    /**
     * One drop of its own from {@code at}, moving at {@code velocity} blocks per tick. False, with
     * nothing changed, for an empty load or when the dimension already holds its full number of drops.
     */
    static boolean launch(ServerLevel level, Vec3 at, Vec3 velocity, LiquidBlock liquid, LiquidLoad load, String material, String rule) {
        if (load.units() == 0 || live(level) >= DynamicAtmosphereServerConfig.snapshot().fallingLiquid().maxPerDimension()) return false;
        var drop = new FallingCondensation(DynamicAtmosphereRegistry.FALLING_CONDENSATION.get(), level);
        drop.entityData.set(LIQUID, liquid.defaultBlockState());
        drop.load = load;
        drop.material = material;
        drop.rule = rule;
        drop.setPos(at);
        drop.setDeltaMovement(velocity);
        if (!level.addFreshEntity(drop)) return false;
        formed++;
        return true;
    }

    static int live(ServerLevel level) {
        var count = LIVE.get(level);
        return count == null ? 0 : count[0];
    }

    static String status() {
        return "fallingLiquid=" + LIVE.values().stream().mapToInt(count -> count[0]).sum() + ", dropsFormed=" + formed
            + ", dropsMerged=" + merged + ", dropsLanded=" + landed + ", dropsReturned=" + returned;
    }

    static void resetCounters() {
        formed = merged = landed = returned = 0;
    }

    LiquidLoad load() { return load; }

    /** The liquid block drawn and placed. */
    public BlockState liquidState() { return entityData.get(LIQUID); }

    private LiquidBlock liquid() {
        return liquidState().getBlock() instanceof LiquidBlock liquid ? liquid : (LiquidBlock) Blocks.WATER;
    }

    @Override
    public void tick() {
        if (!(level() instanceof ServerLevel level)) {
            fall();
            return;
        }
        if (load.isEmpty()) {
            discard();
            return;
        }
        count(level, true);
        age++;
        double from = getY();
        fall();
        if (getY() < level.getMinBuildHeight()) {
            setPos(getX(), level.getMinBuildHeight(), getZ());
            if (resting++ % RETRY_TICKS == 0) giveBack(level);
            return;
        }
        // Never load a chunk to look around in it: wait here until it is back.
        if (!level.hasChunkAt(blockPosition())) return;
        BlockPos rest = passedFluid(level, from);
        if (rest == null && !onGround()) {
            resting = 0;
            // Something holds it up without a floor, or it was sent up: never fall for ever.
            if (age > DynamicAtmosphereServerConfig.snapshot().fallingLiquid().timeoutTicks() + 1200 && age % RETRY_TICKS == 0) giveBack(level);
            return;
        }
        if (rest == null) rest = blockPosition();
        // At the edge of what is loaded it lies where it is, whole, until the chunk beside it is there too.
        if (load.units() > 0 && !LiquidPlacement.loadedAround(level, rest)) return;
        boolean due = resting++ % RETRY_TICKS == 0, handingBack = load.units() == 0;
        if (due && !handingBack) land(level, rest);
        if (!isRemoved() && (handingBack ? due : resting > DynamicAtmosphereServerConfig.snapshot().fallingLiquid().timeoutTicks())) giveBack(level);
    }

    private void fall() {
        setDeltaMovement(getDeltaMovement().add(0, -GRAVITY, 0));
        move(MoverType.SELF, getDeltaMovement());
        setDeltaMovement(getDeltaMovement().multiply(DRAG, onGround() ? 0 : DRAG, DRAG));
    }

    /** The highest block holding fluid that this tick's fall reached; a fast drop must not dive past it. */
    private BlockPos passedFluid(ServerLevel level, double from) {
        int x = getBlockX(), z = getBlockZ(), bottom = getBlockY();
        var probe = new BlockPos.MutableBlockPos();
        for (int y = Math.max(bottom, net.minecraft.util.Mth.floor(from)); y >= bottom; y--) {
            var fluid = level.getFluidState(probe.set(x, y, z));
            if (fluid.isEmpty() || y == bottom && getY() > y + fluid.getHeight(level, probe)) continue;
            // Float on it, so a drop that has to wait never sinks below the surface it can fill.
            setPos(getX(), Math.max(getY(), y + fluid.getHeight(level, probe)), getZ());
            setDeltaMovement(0, 0, 0);
            return probe.immutable();
        }
        return null;
    }

    private void land(ServerLevel level, BlockPos rest) {
        var liquid = liquid();
        if (liquid == Blocks.WATER && level.dimensionType().ultraWarm() || !LiquidPlacement.ready(level, rest)) return;
        if (rule.equals(NetherLavaRain.DROP_RULE)) {
            if (!level.getBlockState(rest).isAir()) rest = rest.above();
            // A lava deposit keeps its own strict landing policy, checked again where it really landed.
            if (!DynamicAtmosphereMod.mayDepositLava(level, rest)) {
                giveBack(level);
                return;
            }
            settle(LiquidPlacement.fill(level, rest, liquid, load.units(), false));
            return;
        }
        settle(LiquidPlacement.place(level, rest, liquid, load.units(), !rule.equals(NetherLavaRain.SOURCE_RULE)));
    }

    private void settle(int placed) {
        if (placed == 0) return;
        load = load.without(placed);
        if (!load.isEmpty()) return;
        landed++;
        discard();
    }

    /**
     * Returns the unplaced share to the air here or just above, exactly as much as those cells can store.
     * What none of them takes (sealed in, full, or still loading) stays in the drop, which is saved with
     * its chunk and tries again. Once any of it went back the liquid is gone, so it can't be placed as well.
     */
    private void giveBack(ServerLevel level) {
        int back = 0;
        var pos = blockPosition().atY(Math.min(level.getMaxBuildHeight() - 1, Math.max(level.getMinBuildHeight(), getBlockY())));
        for (int up = 0; up <= 8 && back < load.paid(); up += 4)
            back += DynamicAtmosphereMod.returnMaterial(level, pos.above(up), material, load.paid() - back);
        if (back < load.paid()) {
            load = load.owing(back);
            resting = 1;
            return;
        }
        returned++;
        load = LiquidLoad.EMPTY;
        discard();
    }

    @Override
    public void onAddedToLevel() {
        super.onAddedToLevel();
        if (level() instanceof ServerLevel level) count(level, true);
    }

    @Override
    public void onRemovedFromLevel() {
        super.onRemovedFromLevel();
        if (level() instanceof ServerLevel level) count(level, false);
    }

    private void count(ServerLevel level, boolean here) {
        if (counted == here) return;
        counted = here;
        LIVE.computeIfAbsent(level, key -> new int[1])[0] += here ? 1 : -1;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(LIQUID, Blocks.WATER.defaultBlockState());
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(tag.getString("Liquid")));
        entityData.set(LIQUID, (block instanceof LiquidBlock ? block : Blocks.WATER).defaultBlockState());
        // The liquid of a mod that is gone can't be placed any more, but its price still goes back.
        load = new LiquidLoad(block instanceof LiquidBlock ? Math.clamp(tag.getInt("Units"), 0, LiquidLoad.MAX_UNITS) : 0,
            Math.max(0, tag.getInt("Paid")));
        material = tag.getString("Material");
        rule = tag.getString("Rule");
        age = Math.max(0, tag.getInt("Age"));
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putString("Liquid", BuiltInRegistries.BLOCK.getKey(liquidState().getBlock()).toString());
        tag.putInt("Units", load.units());
        tag.putInt("Paid", load.paid());
        tag.putString("Material", material);
        tag.putString("Rule", rule);
        tag.putInt("Age", age);
    }

    /** Small, but seen as far as a falling block. */
    @Override public boolean shouldRenderAtSqrDistance(double distance) { return distance < 4096 * getViewScale() * getViewScale(); }
    /** Pressure plates and tripwires stay as they are. */
    @Override public boolean isIgnoringBlockTriggers() { return true; }
    @Override public boolean ignoreExplosion(net.minecraft.world.level.Explosion explosion) { return true; }
    @Override public boolean isPickable() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean isPushedByFluid() { return false; }
    @Override public boolean isAttackable() { return false; }
    @Override public boolean canUsePortal(boolean allowPassengers) { return false; }
    @Override public PushReaction getPistonPushReaction() { return PushReaction.IGNORE; }
    @Override protected MovementEmission getMovementEmission() { return MovementEmission.NONE; }
}
