package io.github.brooswitminecraft.dynamicatmosphere;

import com.mojang.authlib.GameProfile;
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
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Condensed liquid on its way down: water from Vapor, lava from Nether Fog. It carries an exact
 * amount, falls like a falling block, and becomes liquid blocks only where it lands. What cannot be
 * placed in the end goes back into the air it came from. A filled bucket throws the same drop, see
 * {@link BucketThrow}: that one starts with a speed, has an owner and is never dropped for good.
 */
public final class FallingCondensation extends Entity {
    private static final Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final EntityDataAccessor<BlockState> LIQUID =
        SynchedEntityData.defineId(FallingCondensation.class, EntityDataSerializers.BLOCK_STATE);
    /** Falling block motion. */
    private static final double GRAVITY = 0.04, DRAG = 0.98;
    private static final int RETRY_TICKS = 20;
    /** Drops now in each loaded level, formed ones first and thrown ones second; server thread only. */
    private static final Map<ServerLevel, int[]> LIVE = new WeakHashMap<>();
    private static long formed, merged, thrown, landed, returned, lost;

    private LiquidLoad load = LiquidLoad.EMPTY;
    private String material = "";
    /** The rule that formed it; drops of different rules never merge. */
    private String rule = "";
    private int age;
    private int resting;
    private boolean counted;
    /** Who threw it; null for a dispenser and for condensed liquid. */
    private @Nullable GameProfile owner;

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
        if (load.isEmpty() || !config.enabled() || !level.isPositionEntityTicking(pos)) return false;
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
        return launch(level, new Vec3(pos.getX() + 0.5, pos.getY() + 0.375, pos.getZ() + 0.5), Vec3.ZERO, liquid, load, material, rule, null);
    }

    /**
     * One drop of its own from {@code at}, moving at {@code velocity} blocks per tick. Thrown drops
     * have {@code BucketThrow.RULE} and maybe an {@code owner}, and are limited apart from condensed ones.
     * False, with nothing changed, for an empty load, when the dimension already holds its full number
     * of drops, when a thrown one has no free space, or when something refused the new entity.
     */
    static boolean launch(ServerLevel level, Vec3 at, Vec3 velocity, LiquidBlock liquid, LiquidLoad load, String material, String rule, @Nullable GameProfile owner) {
        var config = DynamicAtmosphereServerConfig.snapshot();
        var drop = new FallingCondensation(DynamicAtmosphereRegistry.FALLING_CONDENSATION.get(), level);
        drop.entityData.set(LIQUID, liquid.defaultBlockState());
        drop.load = load;
        drop.material = material;
        drop.rule = rule;
        drop.owner = owner;
        drop.setPos(at);
        drop.setDeltaMovement(velocity);
        if (load.isEmpty() || (drop.isThrown() ? liveThrown(level) >= config.bucketThrow().maxPerDimension() || !level.noCollision(drop)
            : live(level) >= config.fallingLiquid().maxPerDimension()) || !level.addFreshEntity(drop)) return false;
        if (drop.isThrown()) thrown++;
        else formed++;
        return true;
    }

    static int live(ServerLevel level) {
        var count = LIVE.get(level);
        return count == null ? 0 : count[0];
    }

    static int liveThrown(ServerLevel level) {
        var count = LIVE.get(level);
        return count == null ? 0 : count[1];
    }

    static String status() {
        return "fallingLiquid=" + LIVE.values().stream().mapToInt(count -> count[0] + count[1]).sum() + ", dropsFormed=" + formed
            + ", dropsMerged=" + merged + ", dropsThrown=" + thrown + ", dropsLanded=" + landed + ", dropsReturned=" + returned + ", dropsLost=" + lost;
    }

    static void resetCounters() {
        formed = merged = thrown = landed = returned = lost = 0;
    }

    LiquidLoad load() { return load; }

    /** The liquid block drawn and placed. */
    public BlockState liquidState() { return entityData.get(LIQUID); }

    private boolean isThrown() { return rule.equals(BucketThrow.RULE); }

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
        // A throw waits at the edge of the ticking chunks and never loads one.
        if (isThrown() && !level.isPositionEntityTicking(BlockPos.containing(position().add(getDeltaMovement())))) return;
        age++;
        Vec3 start = position();
        fall();
        if (getY() < level.getMinBuildHeight()) {
            setPos(getX(), level.getMinBuildHeight(), getZ());
            giveBack(level);
            return;
        }
        BlockPos rest = isThrown() ? hitFluid(level, start) : passedFluid(level, start.y);
        if (rest == null && !onGround()) {
            resting = 0;
            // Something holds it up without a floor, or it was sent up: never fall for ever.
            if (age > DynamicAtmosphereServerConfig.snapshot().fallingLiquid().timeoutTicks() + 1200) giveBack(level);
            return;
        }
        if (rest == null) rest = blockPosition();
        if (resting++ % RETRY_TICKS == 0) land(level, rest);
        if (!isRemoved() && resting > DynamicAtmosphereServerConfig.snapshot().fallingLiquid().timeoutTicks()) giveBack(level);
    }

    private void fall() {
        setDeltaMovement(getDeltaMovement().add(0, -GRAVITY, 0));
        move(MoverType.SELF, getDeltaMovement());
        setDeltaMovement(onGround() ? Vec3.ZERO : getDeltaMovement().scale(DRAG));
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

    /** The first block of fluid on the way from {@code start}, from any side. The drop stops at its surface. */
    private @Nullable BlockPos hitFluid(ServerLevel level, Vec3 start) {
        var hit = level.clip(new ClipContext(start, position(), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, this));
        var pos = hit.getBlockPos();
        if (hit.getType() == HitResult.Type.MISS || level.getFluidState(pos).isEmpty()) return null;
        if (hit.isInside()) setPos(start.x, Math.max(start.y, pos.getY() + level.getFluidState(pos).getHeight(level, pos)), start.z);
        else setPos(hit.getLocation());
        setDeltaMovement(Vec3.ZERO);
        return pos.immutable();
    }

    private void land(ServerLevel level, BlockPos rest) {
        var liquid = liquid();
        if (liquid == Blocks.WATER && level.dimensionType().ultraWarm()) return;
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
        if (isThrown()) {
            int placed = LiquidPlacement.place(level, rest, liquid, load.units(), false,
                (pos, after) -> BucketThrow.mayPlace(level, pos, after, owner));
            if (placed > 0) level.gameEvent(this, GameEvent.FLUID_PLACE, rest);
            settle(placed);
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

    /** Returns the unplaced share to the air here or just above. An unreadable cell is tried again later. */
    private void giveBack(ServerLevel level) {
        // Thrown water is worth its own units of Vapor. Lava's fog has fractions, which the dimension carries on.
        var share = isThrown() && liquid() == Blocks.LAVA ? FogShare.of(level) : null;
        long parts = share == null ? 0 : BucketThrow.fogParts(load.units());
        int owed = share != null ? share.whole(parts) : isThrown() ? load.units() : load.paid();
        if (owed > 0) {
            boolean back = false;
            var pos = blockPosition().atY(Math.min(level.getMaxBuildHeight() - 1, Math.max(level.getMinBuildHeight(), getBlockY())));
            for (int up = 0; up <= 8 && !back; up += 4) back = DynamicAtmosphereMod.returnMaterial(level, pos.above(up), material, owed);
            if (!back) {
                if (age < 72000 || isThrown()) { // sealed in or still loading: wait here, bounded by the drop limit
                    resting = 1;
                    return;
                }
                lost++;
                load = LiquidLoad.EMPTY;
                discard();
                LOGGER.warn("Condensed {} at {} is gone: no air near it took its {} back", liquid(), pos, material);
                return;
            }
        }
        if (share != null) share.settle(parts);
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
        LIVE.computeIfAbsent(level, key -> new int[2])[isThrown() ? 1 : 0] += here ? 1 : -1;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(LIQUID, Blocks.WATER.defaultBlockState());
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(tag.getString("Liquid")));
        entityData.set(LIQUID, (block instanceof LiquidBlock ? block : Blocks.WATER).defaultBlockState());
        load = block instanceof LiquidBlock
            ? new LiquidLoad(Math.clamp(tag.getInt("Units"), 0, LiquidLoad.MAX_UNITS), Math.max(0, tag.getInt("Paid"))) : LiquidLoad.EMPTY;
        material = tag.getString("Material");
        rule = tag.getString("Rule");
        age = Math.max(0, tag.getInt("Age"));
        owner = tag.hasUUID("Owner") ? new GameProfile(tag.getUUID("Owner"), tag.getString("OwnerName")) : null;
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putString("Liquid", BuiltInRegistries.BLOCK.getKey(liquidState().getBlock()).toString());
        tag.putInt("Units", load.units());
        tag.putInt("Paid", load.paid());
        tag.putString("Material", material);
        tag.putString("Rule", rule);
        tag.putInt("Age", age);
        if (owner != null) {
            tag.putUUID("Owner", owner.getId());
            tag.putString("OwnerName", owner.getName());
        }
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
