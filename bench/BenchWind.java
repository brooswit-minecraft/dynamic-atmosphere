package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

/**
 * Measurement only: real entities on a real server, dry and under water or lava, in the same wind.
 * Three stone tanks stand in chunks (0,0), (2,0) and (4,0): water, lava and air.
 */
final class BenchWind {
    private static final boolean ON = Boolean.getBoolean("dabench.wind");
    private static final BlockState[] FILL = {Blocks.WATER.defaultBlockState(), Blocks.LAVA.defaultBlockState(), Blocks.AIR.defaultBlockState()};
    private static final String[] NAME = {"water", "lava", "air"};
    private static final double SIDEWAYS = 0.6;
    private static final List<Entity> watched = new ArrayList<>();
    private static final List<Vec3> from = new ArrayList<>();
    private static int step, failures;

    static void tick(MinecraftServer server, ForgeAtmospherePrototype mod, AtmosphereGrid<ResourceKey<Level>> grid) {
        if (!ON) return;
        var level = server.overworld();
        for (int t = 0; t < 3; t++) if (level.getChunkSource().getChunkNow(t * 2, 0) == null) return;
        step++;
        try {
            if (step == 1) build(level);
            if (step >= 40 && step % 5 == 0) wind(level);
            if (step == 41) count(mod, level);
            if (step == 45) immediate(level);
            if (step == 46) release(level);
            if (step == 66) landed();
        } catch (Exception e) {
            e.printStackTrace();
            System.out.println("DAWIND FAILED " + e);
            step = 1000;
        }
    }

    private static void build(ServerLevel level) {
        for (int t = 0; t < 3; t++) for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) for (int y = 64; y < 96; y++) {
            boolean wall = x == 0 || z == 0 || x == 15 || z == 15 || y == 64 || y == 95;
            level.setBlock(new BlockPos(t * 32 + x, y, z), wall ? Blocks.STONE.defaultBlockState()
                : y < 80 ? FILL[t] : Blocks.AIR.defaultBlockState(), 18);
        }
    }

    /** The same stored current, pointing east, in every cell of all three tanks. */
    private static void wind(ServerLevel level) {
        for (int t = 0; t < 3; t++) {
            var chunk = level.getChunkSource().getChunkNow(t * 2, 0);
            for (int x = 0; x < 16; x += 4) for (int z = 0; z < 16; z += 4) for (int y = 64; y < 96; y += 4) {
                int index = AtmosphereMomentum.index(t * 32 + x, y, z);
                for (int i = 0; i < 400 && AtmosphereMomentum.current(chunk, index).x < SIDEWAYS; i++)
                    AtmosphereMomentum.add(chunk, index, new Vec3(1, 0, 0), 512);
            }
        }
    }

    /** Counts the liquid the way gas next to a cell does: by asking for the cell's room. */
    private static void count(ForgeAtmospherePrototype mod, ServerLevel level) throws Exception {
        var room = ForgeAtmospherePrototype.class.getDeclaredMethod("capacityAt", ServerLevel.class, AtmosphereGrid.CellKey.class);
        room.setAccessible(true);
        for (int t = 0; t < 3; t++) {
            int full = (int) room.invoke(mod, level, new AtmosphereGrid.CellKey<>(level.dimension(), t * 8 + 2, 18, 2));
            var chunk = level.getChunkSource().getChunkNow(t * 2, 0);
            var low = EffectiveCurrent.at(chunk, t * 8 + 2, 18, 2);
            for (int y = 19; y < 22; y++) room.invoke(mod, level, new AtmosphereGrid.CellKey<>(level.dimension(), t * 8 + 2, y, 2));
            System.out.printf("DAWIND cell full of %s: room %d, liquid blocks %d, air direction east %.3f up %.3f length %.3f%n",
                NAME[t], full, ForgeTerrainFacts.get(chunk).liquidBlockCount(t * 8 + 2, 18, 2), low.x, low.y, low.length());
            check("lift only over liquid", t < 2 ? low.y > 0.5 && low.x > 0 && low.length() < 1.0001 : low.y == 0 && low.x > 0);
        }
    }

    private static Entity at(Entity entity, double x, double y) {
        entity.setPos(x, y, 8.5);
        entity.setDeltaMovement(Vec3.ZERO);
        entity.setOldPosAndRot();
        return entity;
    }

    private static List<Supplier<Entity>> kinds(ServerLevel level) {
        return List.of(
            () -> new ItemEntity(level, 0, 0, 0, new ItemStack(Items.STICK)),
            () -> new ExperienceOrb(level, 0, 0, 0, 1),
            () -> EntityType.PIG.create(level), () -> EntityType.ZOMBIE.create(level), () -> EntityType.COD.create(level),
            () -> EntityType.BOAT.create(level), () -> EntityType.TNT.create(level),
            () -> { var arrow = EntityType.ARROW.create(level); return arrow; },
            () -> falling(level));
    }

    private static Entity falling(ServerLevel level) {
        return EntityType.FALLING_BLOCK.create(level);
    }

    /** What the server's own push gives each kind of entity, deep in the tank and in the air above it. */
    private static void immediate(ServerLevel level) throws Exception {
        for (int t = 0; t < 3; t++) for (double y : new double[] {74.1, 86.1}) for (var kind : kinds(level)) {
            var entity = at(kind.get(), t * 32 + 8.5, y);
            entity.xo = entity.getX() - 0.5;  // an arrow counts as flying only while it moves
            var current = current(level, entity);
            boolean submerged = EntityWindTargets.submerged(entity);
            boolean pushed = EntityWindTargets.apply(entity, current, 1);
            var got = entity.getDeltaMovement();
            boolean wet = t < 2 && y < 80;
            System.out.printf("DAWIND %s in %s: under %s, wind east %.2f up %.2f, pushed %s by east %.4f up %.4f%n",
                EntityType.getKey(entity.getType()).getPath(), wet ? NAME[t] : "air above " + NAME[t], submerged, current.x, current.y, pushed, got.x, got.y);
            check("submerged is right", submerged == wet);
            check("wind is there", current.x > 0.3);
            check("only the dry one is pushed", wet ? !pushed && got.equals(Vec3.ZERO) : pushed && got.x > 0);
        }
        // Eyes above the surface still count as in the air. The surface is just under y 80.
        for (var kind : List.<Supplier<Entity>>of(() -> EntityType.BOAT.create(level), () -> EntityType.ZOMBIE.create(level),
                () -> new ItemEntity(level, 0, 0, 0, new ItemStack(Items.STICK)))) {
            var entity = at(kind.get(), 8.5, 0);
            entity.setPos(8.5, 80.0 - entity.getEyeHeight() + 0.02, 8.5);
            boolean pushed = EntityWindTargets.apply(entity, current(level, entity), 1);
            System.out.printf("DAWIND %s with its eyes just above the water: under %s, pushed %s%n",
                EntityType.getKey(entity.getType()).getPath(), EntityWindTargets.submerged(entity), pushed);
            check("a floating one is pushed", pushed);
        }
        var target = PlayerWindSender.class.getDeclaredMethod("target",
            net.minecraft.server.level.ServerPlayer.class, ServerLevel.class, PlayerWind.Mode.class);
        target.setAccessible(true);
        for (int t = 0; t < 3; t++) for (double y : new double[] {74.1, 78.5, 86.1}) {
            var player = FakePlayerFactory.getMinecraft(level);
            player.setPos(t * 32 + 8.5, y, 8.5);
            var wind = (double[]) target.invoke(new PlayerWindSender(), player, level, PlayerWind.Mode.AIRBORNE);
            boolean wet = t < 2 && y == 74.1;
            System.out.printf("DAWIND player at %.1f in the %s tank: under %s, wind sent east %.3f%n", y, NAME[t], EntityWindTargets.submerged(player), wind[0]);
            check("player wind", wet ? wind[0] == 0 && wind[1] == 0 : wind[0] > 0.3);
        }
    }

    private static Vec3 current(ServerLevel level, Entity entity) throws Exception {
        var method = ForgeAtmospherePrototype.class.getDeclaredMethod("currentAt", Entity.class, ServerLevel.class);
        method.setAccessible(true);
        return (Vec3) method.invoke(null, entity, level);
    }

    /** The same through the game's own entity tick: one stick deep in the water, one falling in the air tank. */
    private static void release(ServerLevel level) {
        for (int t : new int[] {0, 2}) {
            var item = (ItemEntity) at(new ItemEntity(level, 0, 0, 0, new ItemStack(Items.STICK)), t * 32 + 8.5, t == 0 ? 68.1 : 92.1);
            level.addFreshEntity(item);
            watched.add(item);
            from.add(item.position());
        }
    }

    private static void landed() {
        double wet = watched.get(0).getX() - from.get(0).x, dry = watched.get(1).getX() - from.get(1).x;
        System.out.printf("DAWIND after 20 game ticks: the stick under water moved %.4f blocks east (now %.2f high, under %s), the one in air %.4f%n",
            wet, watched.get(0).getY(), EntityWindTargets.submerged(watched.get(0)), dry);
        check("a real stick under water stays, a dry one is carried", Math.abs(wet) < 1.0e-3 && dry > 0.1);
        System.out.println("DAWIND DONE failures " + failures);
    }

    private static void check(String what, boolean ok) {
        if (ok) return;
        failures++;
        System.out.println("DAWIND WRONG: " + what);
    }

    private BenchWind() { }
}
