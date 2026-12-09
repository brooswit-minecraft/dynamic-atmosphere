package io.github.brooswitminecraft.dynamicatmosphere;

/** Per-thread fluid-tick scope; one reusable counter, no per-mutation allocation. */
public final class AtmosphereFluidTransport {
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private static final class Receiver {
        net.minecraft.core.BlockPos pos;
        boolean tracking;
    }
    private static final ThreadLocal<Receiver> RECEIVER = ThreadLocal.withInitial(Receiver::new);

    public static void beginTick() {
        enter();
        if (DEPTH.get()[0] == 1) RECEIVER.get().tracking = true;
    }

    static void observeGain(net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState old,
                            net.minecraft.world.level.block.state.BlockState next) {
        if (DEPTH.get()[0] != 1 || !RECEIVER.get().tracking || old == null || !next.is(net.minecraft.world.level.block.Blocks.WATER)) return;
        int before = old.getFluidState().is(net.minecraft.tags.FluidTags.WATER) ? old.getFluidState().getAmount() : 0;
        if (next.getFluidState().getAmount() <= before) return;
        var receiver = RECEIVER.get();
        if (receiver.pos == null) receiver.pos = pos.immutable();
    }

    public static void endTick(net.minecraft.world.level.Level level, boolean completed) {
        boolean outer = DEPTH.get()[0] == 1;
        exit();
        if (!outer) return;
        var receiver = RECEIVER.get();
        var pos = receiver.pos;
        receiver.pos = null;
        receiver.tracking = false;
        if (completed && pos != null && level instanceof net.minecraft.server.level.ServerLevel server
            && server.getServer().isSameThread() && server.hasChunkAt(pos)) {
            DynamicAtmosphereMod.packRules().fluidFlow(server, pos);
        }
    }

    private AtmosphereFluidTransport() { }

    public static void enter() {
        DEPTH.get()[0]++;
    }

    public static void exit() {
        int[] depth = DEPTH.get();
        if (depth[0] <= 0) throw new IllegalStateException("Unbalanced fluid transport scope");
        depth[0]--;
    }

    public static boolean active() {
        return DEPTH.get()[0] != 0;
    }
}
