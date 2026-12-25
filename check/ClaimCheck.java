package io.github.brooswitminecraft.dynamicatmosphere.dustfixture;

import com.mojang.brigadier.context.CommandContext;
import io.github.brooswitminecraft.dynamicatmosphere.FallingCondensation;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Throwaway: throws from open land into chunks that Open Parties and Claims says belong to somebody. */
final class ClaimCheck {
    static final UUID ME = UUID.fromString("00000000-0000-4000-8000-000000000007"), OTHER = UUID.fromString("00000000-0000-4000-8000-000000000008");
    record Lane(String land, boolean water, int units, int before, boolean late, int n) {
        BlockPos at(int x, int up) { return new BlockPos(160 + x, -1 + up, 165 + n * 16); }
        LiquidBlock liquid() { return (LiquidBlock) (water ? Blocks.WATER : Blocks.LAVA); }
        boolean lands() { return !land.equals("theirs") || before > 0; }
    }
    static final List<Lane> LANES = new ArrayList<>();
    static {
        for (String land : List.of("mine", "theirs", "open")) {
            add(land, true, 5, 0, false); add(land, false, 3, 0, false); add(land, true, 4, 0, true); add(land, false, 6, 0, true);
        }
        add("theirs", true, 2, 3, false); // topping up what is there: this mod is expected to allow it
    }
    static void add(String land, boolean water, int units, int before, boolean late) { LANES.add(new Lane(land, water, units, before, late, LANES.size())); }

    static void listen(IEventBus bus) {
        bus.addListener((RegisterCommandsEvent event) -> {
            var root = Commands.literal("claimcheck");
            for (String action : List.of("place", "launch", "check", "finish")) root.then(Commands.literal(action).executes(context -> run(context, action)));
            event.getDispatcher().register(root);
        });
    }

    static int run(CommandContext<CommandSourceStack> context, String action) {
        var source = context.getSource();
        try {
            for (String line : act(source.getLevel(), action)) source.sendSuccess(() -> Component.literal("Claims " + line), false);
        } catch (Exception e) { source.sendFailure(Component.literal("Claims " + action + " failed: " + e)); e.printStackTrace(); }
        return 1;
    }

    static List<String> act(ServerLevel level, String action) throws Exception {
        var out = new ArrayList<String>();
        for (var lane : LANES) if (!level.isPositionEntityTicking(lane.at(1, 1)) || !level.isPositionEntityTicking(lane.at(-2, 1))
            || WeatheringFixture.amountAndCapacity(level, lane.at(1, 40), "dynamicatmosphere:vapor")[1] <= 0) return List.of("not ready");
        if (action.equals("place")) {
            for (var lane : LANES) {
                for (var pos : BlockPos.betweenClosed(lane.at(-5, -2), lane.at(3, 15).offset(0, 0, 0))) for (int z = -2; z <= 2; z++) {
                    int x = pos.getX() - 160, up = pos.getY() + 1;
                    boolean open = z == 0 && (x == 1 && up >= 1 && up <= 12 || x >= -3 && x <= 1 && up >= 10 && up <= 12);
                    level.setBlock(pos.offset(0, 0, z), (open ? Blocks.AIR : Blocks.BEDROCK).defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
                if (lane.before() > 0) level.setBlock(lane.at(1, 1), BucketFixture.liquid(lane.liquid(), lane.before()), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                if (!lane.land().equals("open")) claim(level, lane.land().equals("mine") ? ME : OTHER, lane);
            }
        }
        if (action.equals("place") || action.equals("launch")) {
            var who = BucketFixture.player(level.getServer());
            who.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            for (var lane : LANES) if (lane.late() == action.equals("launch")) {
                who.absMoveTo(lane.at(-2, 0).getX() + 0.5, lane.at(0, 10).getY(), lane.at(0, 0).getZ() + 0.5, -90, 0);
                var result = BucketFixture.use(who, BucketFixture.bucket(lane.liquid(), lane.units()));
                out.add("throw " + lane + " " + result + " holding " + who.getMainHandItem() + " drops " + drops(level, lane));
            }
            out.add("throws made");
            return out;
        }
        int bad = 0;
        for (var lane : LANES) {
            boolean ended = action.equals("finish") || !lane.late();
            int levels = 0, gas = 0;
            for (int up = 1; up <= 12; up++) for (int x = -3; x <= 1; x++) if (level.getBlockState(lane.at(x, up)).is(lane.liquid())) levels += level.getBlockState(lane.at(x, up)).getFluidState().getAmount();
            for (int up = 1; up <= 9; up += 4) for (int x : new int[] {-3, 1}) gas += WeatheringFixture.amountAndCapacity(level, lane.at(x, up), lane.water() ? "dynamicatmosphere:vapor" : "dynamicatmosphere:nether_fog")[0];
            int placed = levels - lane.before(), wanted = ended && lane.lands() ? lane.units() : 0;
            int back = !ended || lane.lands() ? 0 : lane.water() ? lane.units() : lane.units() * 4 / 3;
            boolean good = placed == wanted && gas == back && drops(level, lane) == 0;
            if (!good) bad++;
            out.add((good ? "good " : "BAD ") + lane + " placed=" + placed + " gas=" + gas + " drops=" + drops(level, lane));
        }
        out.add("result bad=" + bad);
        return out;
    }

    static int drops(ServerLevel level, Lane lane) { return level.getEntitiesOfClass(FallingCondensation.class, new AABB(lane.at(0, 6)).inflate(5, 9, 1), Entity::isAlive).size(); }

    static void claim(ServerLevel level, UUID owner, Lane lane) throws Exception {
        var api = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
        Object server = api.getMethod("get", net.minecraft.server.MinecraftServer.class).invoke(null, level.getServer());
        Object claims = api.getMethod("getServerClaimsManager").invoke(server);
        Object state = Class.forName("xaero.pac.common.server.claims.api.IServerClaimsManagerAPI")
            .getMethod("claim", ResourceLocation.class, UUID.class, int.class, int.class, int.class, boolean.class)
            .invoke(claims, level.dimension().location(), owner, -1, lane.at(1, 0).getX() >> 4, lane.at(1, 0).getZ() >> 4, false);
        if (state == null) throw new IllegalStateException("claims are off");
    }
}
