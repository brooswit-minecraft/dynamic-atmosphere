package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.common.util.BlockSnapshot;

/**
 * Scope known biological/recipe consumers, then the exact FF helper and its direct write site.
 * A palette transition is captured before vanilla neighbor callbacks; neither FF's arithmetic
 * remainder nor a later reentrant same-position net difference is a consumption receipt.
 */
public final class WaterConsumptionHooks {
    private static final ThreadLocal<Integer> SCOPE = new ThreadLocal<>();
    private static final ThreadLocal<ArrayDeque<Request>> REQUESTS = new ThreadLocal<>();
    private static final ThreadLocal<ArrayDeque<Placement>> PLACEMENTS = new ThreadLocal<>();

    private static final class Credit {
        final LevelChunk chunk;
        final BlockPos pos;
        final int units;
        final BlockSnapshot snapshot;
        int restored;
        Credit(LevelChunk chunk,BlockPos pos,int units,BlockSnapshot snapshot) {
            this.chunk=chunk;this.pos=pos;this.units=units;this.snapshot=snapshot;
        }
        int outstanding() { return units-restored; }
    }
    private static final class Restore {
        final BlockSnapshot snapshot;
        boolean observed;
        Restore(BlockSnapshot snapshot) { this.snapshot=snapshot; }
    }
    private static final class Placement {
        final ServerLevel level;
        final List<Credit> staged=new ArrayList<>();
        boolean resolved,canceled;
        Restore restoring;
        Placement(ServerLevel level){this.level=level;}
    }

    private static final class Request {
        final ServerLevel level;
        final LevelChunk chunk;
        final BlockPos pos;
        Write write;
        boolean claimed;
        Request(ServerLevel level, LevelChunk chunk, BlockPos pos) {
            this.level=level; this.chunk=chunk; this.pos=pos;
        }
    }
    private record Write(BlockState expected, WaterConsumptionReceipt receipt) {}

    private WaterConsumptionHooks() {}

    public static <T> T scoped(Supplier<T> action) {
        Integer before=SCOPE.get();
        SCOPE.set(before == null ? 1 : before+1);
        try { return action.get(); }
        finally { if (before == null) SCOPE.remove(); else SCOPE.set(before); }
    }

    public static void scoped(Runnable action) { scoped(() -> { action.run(); return null; }); }

    private static int waterAmount(BlockState block) {
        var state=block.getFluidState();
        return state.is(FluidTags.WATER) ? state.getAmount() : 0;
    }

    private static Placement placement(ServerLevel level) {
        var stack=PLACEMENTS.get();
        if (stack==null || stack.isEmpty()) return null;
        var p=stack.peek();
        return p.level==level && !p.resolved ? p : null;
    }

    /**
     * NeoForge snapshots item-placement mutations before firing its cancellable placement event.
     * Hold exact palette receipts during that transaction, then keep only accepted/unreverted writes.
     */
    public static <T> T placement(Level level,Supplier<T> action) {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread()) return action.get();
        // A reentrant useOn while NeoForge is already capturing shares that actual snapshot batch.
        if (server.captureBlockSnapshots && placement(server)!=null) return action.get();
        var stack=PLACEMENTS.get();
        if (stack==null){stack=new ArrayDeque<>();PLACEMENTS.set(stack);}
        var p=new Placement(server);stack.push(p);
        try {
            T result=action.get();
            // A non-consuming item result may have actual writes but NeoForge does not restore
            // its snapshots in that branch. Credit only those unreverted observed writes.
            if (!p.resolved) resolve(p);
            return result;
        } finally {
            // Even an exceptional interruption of a canceled rollback has actual per-snapshot
            // restoration receipts; retain only its unreverted direct loss, rather than inventing
            // a full rollback. Never infer a restoration from a later net source amount.
            try { if (p.canceled && !p.resolved) resolve(p); }
            finally { stack.pop(); if (stack.isEmpty()) PLACEMENTS.remove(); }
        }
    }

    /** Called exactly after the synchronous NeoForge place event returns, before restore/notifications. */
    public static void placementDecision(boolean canceled) {
        var stack=PLACEMENTS.get();
        if (stack==null || stack.isEmpty()) return;
        Placement p=stack.peek();
        if (canceled) p.canceled=true;
        else resolve(p);
    }

    private static void resolve(Placement p) {
        if (p.resolved) return;
        p.resolved=true;
        for (Credit credit:p.staged) {
            int units=credit.outstanding();
            if (units>0) DynamicAtmosphereMod.recordConsumedWater(p.level,credit.chunk,credit.pos,units);
        }
        p.staged.clear();
    }

    /** A direct palette receipt belongs to the exact BlockSnapshot the Level write appended. */
    private static BlockSnapshot capturedSnapshot(ServerLevel level,BlockPos pos,BlockState previous) {
        if (level.capturedBlockSnapshots.isEmpty()) return null;
        BlockSnapshot snapshot=level.capturedBlockSnapshots.getLast();
        return snapshot.getPos().equals(pos) && snapshot.getState()==previous ? snapshot : null;
    }

    /** Wrap the actual CommonHooks cancellation-loop restore call, not arbitrary later block writes. */
    public static boolean restorePlacementSnapshot(BlockSnapshot snapshot,BooleanSupplier original) {
        if (!(snapshot.getLevel() instanceof ServerLevel level)) return original.getAsBoolean();
        Placement p=placement(level);
        if (p==null || !p.canceled) return original.getAsBoolean();
        var previous=p.restoring;
        var restore=new Restore(snapshot);p.restoring=restore;
        // The boolean can claim success without actually restoring a block. Only the matching
        // palette receipt is a refund; a custom restore bypassing the palette path is not proof.
        try { return original.getAsBoolean(); }
        finally { p.restoring=previous; }
    }

    private static void observeRestoration(ServerLevel level,LevelChunk chunk,BlockPos pos,
                                           BlockState previous,BlockState next) {
        Placement p=placement(level);
        if (p==null || !p.canceled || p.restoring==null || p.restoring.observed
            || !p.restoring.snapshot.getPos().equals(pos)) return;
        Restore restore=p.restoring;
        restore.observed=true;
        if (restore.snapshot.getState()!=next) return;
        // The palette call is authoritative even if the enclosing restore() reports false after
        // reentrant callbacks. Count only positive water really restored by this exact snapshot.
        applyRestoration(p,restore.snapshot,chunk,Math.max(0,waterAmount(next)-waterAmount(previous)));
    }

    private static void applyRestoration(Placement p,BlockSnapshot snapshot,LevelChunk chunk,int units) {
        for (Credit credit:p.staged) {
            if (units<=0) return;
            if (credit.snapshot!=snapshot || credit.chunk!=chunk) continue;
            int refunded=Math.min(units,credit.outstanding());
            credit.restored+=refunded;units-=refunded;
        }
    }

    private static boolean accepts(ServerLevel level,LevelChunk chunk,BlockPos at,int maxActual) {
        WaterRecycleDebt debt=ForgeAtmosphereStorage.waterDebt(chunk);
        if (debt==null || level.restoringBlockSnapshots) return false;
        int cx=AtmosphereGridLayout.cellCoordinate(at.getX()),cy=AtmosphereGridLayout.cellCoordinate(at.getY()),
            cz=AtmosphereGridLayout.cellCoordinate(at.getZ());
        long outstanding=maxActual;
        if (level.captureBlockSnapshots) {
            Placement placement=placement(level);
            if (placement==null) return false; // unknown snapshot owner: never mutate unaccountably
            for (Credit credit:placement.staged) {
                BlockPos pos=credit.pos;
                if (credit.chunk==chunk && AtmosphereGridLayout.cellCoordinate(pos.getX())==cx
                    && AtmosphereGridLayout.cellCoordinate(pos.getY())==cy && AtmosphereGridLayout.cellCoordinate(pos.getZ())==cz) {
                    if (Long.MAX_VALUE-outstanding<credit.units) return false;
                    outstanding+=credit.units;
                }
            }
        }
        return debt.canAdd(cx,cy,cz,outstanding);
    }

    public static int consume(LevelAccessor accessor, BlockPos pos, Fluid fluid, int requested, IntSupplier original) {
        var stack=REQUESTS.get();
        // Reentrant helper calls during a request cannot borrow its direct-write marker. A nested
        // transport/evaporation callback is not the biological request we entered.
        if (stack != null) {
            stack.push(new Request(null,null,null));
            try { return original.getAsInt(); }
            finally { stack.pop(); }
        }
        if (SCOPE.get() == null || AtmosphereFluidTransport.active() || requested <= 0
            || !(accessor instanceof ServerLevel level) || !fluid.is(FluidTags.WATER)
            || !level.getServer().isSameThread()) return original.getAsInt();
        if (!level.isInWorldBounds(pos)) return requested;
        BlockPos at=pos.immutable();
        LevelChunk chunk=level.getChunkSource().getChunkNow(at.getX() >> 4,at.getZ() >> 4);
        if (chunk == null) return requested;
        int before=waterAmount(chunk.getBlockState(at));
        if (before==0) return requested;
        // A malformed saved ledger must not be overwritten or silently lose a new credit.
        // FF's helper returns the entire request as remainder when nothing was removed.
        if (!accepts(level,chunk,at,before)) return requested;
        var request=new Request(level,chunk,at);
        stack=new ArrayDeque<>(); stack.push(request); REQUESTS.set(stack);
        try { return original.getAsInt(); }
        finally { REQUESTS.remove(); }
    }

    /** Only invoked at the direct FF setBlock or BucketPickup call site, not beforeDestroyingBlock. */
    public static <T> T write(LevelAccessor accessor, BlockPos pos, BlockState expected, Supplier<T> original, Supplier<T> refused) {
        var stack=REQUESTS.get();
        if (stack == null || stack.isEmpty()) return original.get();
        Request request=stack.peek();
        if (request == null || request.level != accessor || !pos.equals(request.pos)
            || request.claimed || request.write != null || AtmosphereFluidTransport.active()) return original.get();
        if (request.level.getChunkSource().getChunkNow(request.pos.getX() >> 4,request.pos.getZ() >> 4) != request.chunk
            || !accepts(request.level,request.chunk,request.pos,waterAmount(request.chunk.getBlockState(request.pos)))) return refused.get();
        var receipt=new WaterConsumptionReceipt();
        request.write=new Write(expected,receipt);
        try { return original.get(); }
        finally {
            request.write=null;
            request.claimed=true;
        }
    }

    /** Called from the exact palette setter, with the original returned prior state, before callbacks. */
    public static boolean capturePalette(LevelChunk chunk, BlockPos pos, BlockState previous, BlockState next) {
        if (chunk.getLevel() instanceof ServerLevel level && level.restoringBlockSnapshots) {
            observeRestoration(level,chunk,pos,previous,next);
            return false;
        }
        if (AtmosphereFluidTransport.active()) return false;
        var stack=REQUESTS.get();
        if (stack == null || stack.isEmpty()) return false;
        Request request=stack.peek();
        if (request.chunk != chunk || !pos.equals(request.pos) || request.write == null) return false;
        Write write=request.write;
        if (write.expected() != null && write.expected() != next) {
            write.receipt().capture(0,0); return false;
        }
        boolean captured=write.receipt().capture(waterAmount(previous),waterAmount(next));
        if (captured) {
            // Retain exact direct decrement before neighbor callbacks. Normal writes credit now;
            // NeoForge's captured placement receipts await the accepted/canceled event decision.
            // A refused/no-op write has no positive receipt, regardless of FF's remainder.
            if (request.level.captureBlockSnapshots) {
                Placement placement=placement(request.level);
                if (placement==null) throw new IllegalStateException("water consumed outside recognized snapshot transaction");
                placement.staged.add(new Credit(chunk,request.pos,write.receipt().units(),capturedSnapshot(request.level,pos,previous)));
            } else DynamicAtmosphereMod.recordConsumedWater(request.level,chunk,request.pos,write.receipt().units());
        }
        return captured;
    }
}
