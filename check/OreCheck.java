package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Throwaway server check, copied into a build by check/instrument.py. Never part of a release. */
final class OreCheck {
    static final String MODE = System.getProperty("orecheck", "");
    static final int SIDE = 12, BASE_Y = 60, CHUNKS = SIDE / 2 + 1;
    static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    static final Map<String, String> POWDERS = Map.of("crimson_spores", "red", "warped_spores", "cyan", "twisting_spores", "green", "brimstone", "yellow");
    static final Map<String, String> EXPECTED = Map.of("coal", "black", "iron", "brown", "copper", "orange", "gold", "yellow",
        "redstone", "red", "lapis", "blue", "diamond", "light_blue", "emerald", "green", "quartz", "white");

    record Cell(String kind, String name, String color, AtmosphereGrid.CellKey<ResourceKey<Level>> key, int capacity, BlockState block) {}
    static final List<Cell> cells = new ArrayList<>();
    static final Map<Cell, Integer> most = new HashMap<>();
    static int problems, ticks, stage, started;
    static final Set<String> seen = new HashSet<>();
    static volatile boolean reloaded;

    static void say(String text) { System.out.println("ORECHECK " + text); }
    static void fail(String text) { problems++; if (seen.add(text) && seen.size() < 80) say("PROBLEM " + text); }
    static void want(boolean ok, String text) { if (!ok) fail(text); }

    static void tick(ForgeAtmospherePrototype p, MinecraftServer server) {
        if (MODE.isEmpty()) return;
        try { step(p, server); } catch (Throwable t) {
            t.printStackTrace();
            say("RESULT CRASH " + t);
            server.halt(false);
            stage = 99;
        }
    }

    private static void step(ForgeAtmospherePrototype p, MinecraftServer server) {
        var level = server.overworld();
        ticks++;
        if (stage == 0) {
            for (int x = 0; x < CHUNKS; x++) for (int z = 0; z < CHUNKS; z++) level.setChunkForced(x, z, true);
            stage = 1;
        } else if (stage == 1) {
            for (int x = 0; x < CHUNKS; x++) for (int z = 0; z < CHUNKS; z++)
                if (level.getChunkSource().getChunkNow(x, z) == null || !p.checkReady(level, x, z)) return;
            build(p, level);
            started = ticks;
            stage = 2;
            say("STARTED cells=" + cells.size());
            server.tickRateManager().requestGameToSprint(5000);
        } else if (stage == 2) {
            watch(p, level);
            if (ticks - started == 2500) server.reloadResources(server.getPackRepository().getSelectedIds()).thenRun(() -> reloaded = true);
            if (ticks - started < 5000) return;
            want(reloaded, "no reload");
            finish(p);
            say("RESULT " + (problems == 0 ? "PASS" : "FAIL " + problems));
            stage = 3;
            server.halt(false);
        }
    }

    static BlockPos at(AtmosphereGrid.CellKey<ResourceKey<Level>> key, int x, int y, int z) { return new BlockPos(key.x() * 4 + x, key.y() * 4 + y, key.z() * 4 + z); }

    static Cell add(ForgeAtmospherePrototype p, ServerLevel level, String kind, String name, String color, Block block, boolean open) {
        int n = cells.size();
        if (n >= SIDE * SIDE) throw new IllegalStateException("too many cells");
        var key = new AtmosphereGrid.CellKey<>(Level.OVERWORLD, 2 * (n % SIDE) + 1, BASE_Y + 1, 2 * (n / SIDE) + 1);
        for (int x = 0; x < 4; x++) for (int y = 0; y < 4; y++) for (int z = 0; z < 4; z++)
            level.setBlock(at(key, x, y, z), (y == 0 || !open ? Blocks.STONE : Blocks.AIR).defaultBlockState(), QUIET);
        if (block != null) level.setBlock(at(key, 1, 1, 1), block.defaultBlockState(), QUIET);
        var cell = new Cell(kind, name, color, key, p.checkCapacity(level, key), block == null ? null : block.defaultBlockState());
        cells.add(cell);
        return cell;
    }

    static void set(ForgeAtmospherePrototype p, Cell cell, String material, int amount) {
        p.checkGrid("dynamicatmosphere:" + material).set(cell.key, amount, p.checkTick(), cell.capacity);
    }

    static void build(ForgeAtmospherePrototype p, ServerLevel level) {
        int size = SIDE * 8 + 4;
        for (var pos : BlockPos.betweenClosed(0, BASE_Y * 4, 0, size - 1, BASE_Y * 4 + 11, size - 1)) level.setBlock(pos, Blocks.BEDROCK.defaultBlockState(), QUIET);
        int ores = 0;
        for (var block : BuiltInRegistries.BLOCK) {
            var id = BuiltInRegistries.BLOCK.getKey(block);
            var state = block.defaultBlockState();
            long tags = Arrays.stream(net.minecraft.world.item.DyeColor.values()).filter(c -> state.is(OreEssences.tag(c))).count();
            boolean ore = id.getNamespace().equals("minecraft") && (id.getPath().endsWith("_ore") || block == Blocks.ANCIENT_DEBRIS);
            if (id.getNamespace().equals("minecraft")) want(tags == (ore ? 1 : 0), id + " is in " + tags + " ore color tags");
            else if (tags > 0) say("MODDED ORE " + id + " " + OreEssences.color(state));
            if (!ore) continue;
            ores++;
            String expected = block == Blocks.ANCIENT_DEBRIS ? "brown" : EXPECTED.entrySet().stream()
                .filter(e -> id.getPath().contains(e.getKey())).findFirst().orElseThrow().getValue();
            add(p, level, "ore", id.getPath(), expected, block, true);
        }
        say("ORES " + ores);
        add(p, level, "nothing", "buried coal ore", null, Blocks.COAL_ORE, false);
        add(p, level, "nothing", "stone", null, Blocks.STONE, true);
        add(p, level, "nothing", "raw iron block", null, Blocks.RAW_IRON_BLOCK, true);
        var dropped = add(p, level, "nothing", "dropped ore items", null, null, true);
        var item = new ItemEntity(level, at(dropped.key, 2, 1, 2).getX() + 0.5, at(dropped.key, 2, 1, 2).getY() + 0.1, at(dropped.key, 2, 1, 2).getZ() + 0.5, new ItemStack(Blocks.DIAMOND_ORE, 64));
        item.setUnlimitedLifetime();
        want(level.addFreshEntity(item), "the item didn't appear");
        var chest = add(p, level, "nothing", "ore items in a chest", null, Blocks.CHEST, true);
        for (int i = 0; i < 27; i++) ((ChestBlockEntity) level.getBlockEntity(at(chest.key, 1, 1, 1))).setItem(i, new ItemStack(Blocks.EMERALD_ORE, 64));
        for (var e : POWDERS.entrySet()) {
            set(p, add(p, level, "powder", e.getKey(), e.getValue(), null, true), e.getKey(), 300);
            var full = add(p, level, "full", e.getKey(), e.getValue(), null, true);
            set(p, full, e.getKey(), 300);
            set(p, full, e.getValue() + "_essence", full.capacity - 7);
        }
        for (var kept : List.of("glow_gas", "slime", "nether_fog", "nether_gas", "dust", "void_gas", "vapor", "smoke", "soul_mist", "basalt_fume", "emberfall", "cinder_haze"))
            set(p, add(p, level, "kept", kept, null, null, true), kept, 300);
    }

    static int amount(ForgeAtmospherePrototype p, String material, Cell cell) {
        var found = p.checkGrid("dynamicatmosphere:" + material).get(cell.key);
        return found == null ? 0 : found.amount();
    }

    static void watch(ForgeAtmospherePrototype p, ServerLevel level) {
        for (var cell : cells) {
            for (var color : AtmospherePack.current.colors().colors())
                if (!color.equals(cell.color)) want(amount(p, color + "_essence", cell) == 0, cell.kind + " " + cell.name + " holds " + color);
            if (cell.block != null) want(level.getBlockState(at(cell.key, 1, 1, 1)) == cell.block, cell.name + " is gone");
            if (cell.color == null) continue;
            int essence = amount(p, cell.color + "_essence", cell);
            most.merge(cell, essence, Math::max);
            switch (cell.kind) {
                case "ore" -> want(essence <= cell.capacity * 0.03, cell.name + " went past its limit: " + essence + " of " + cell.capacity);
                case "powder" -> want(essence + amount(p, cell.name, cell) == 300, cell.name + " plus essence is not 300");
                case "full" -> want(essence == cell.capacity - 7 && amount(p, cell.name, cell) == 300, cell.name + " changed beside a full essence");
                default -> { }
            }
        }
    }

    static void finish(ForgeAtmospherePrototype p) {
        for (var cell : cells) {
            if (cell.kind.equals("ore")) want(most.get(cell) > 0, cell.name + " never gave off " + cell.color);
            if (cell.kind.equals("powder")) {
                int left = amount(p, cell.name, cell);
                say("POWDER " + cell.name + " 300 -> " + left + ", " + cell.color + " essence " + amount(p, cell.color + "_essence", cell));
                want(left < cell.capacity * 0.1 + 8 && left > 0, cell.name + " stopped at " + left);
            }
        }
        say("ORE PEAKS " + new TreeSet<>(cells.stream().filter(c -> c.kind.equals("ore")).map(most::get).toList()));
    }
}
