package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/** Throwaway server check, copied into a build by check/instrument.py. Never part of a release. */
final class EssenceCheck {
    static final String MODE = System.getProperty("essencecheck", "");
    static final int SIDE = 12, BASE_Y = 60, CHUNKS = SIDE / 2 + 1; // cells high above the land
    static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    static final Map<String, String> NEW = Map.of("green_hellebore", "green", "bells_of_ireland", "lime",
        "turquoise_puya", "cyan", "chocolate_cosmos", "brown", "wild_violet", "purple");

    record Cell(String kind, String name, String color, AtmosphereGrid.CellKey<ResourceKey<Level>> key, int capacity) {}
    static final List<Cell> cells = new ArrayList<>();
    static final Map<Cell, Integer> most = new HashMap<>();
    static final Set<Cell> dropped = new HashSet<>();
    static final Map<Cell, Integer> last = new HashMap<>();
    static int problems, ticks, stage, started;
    static final Set<String> seen = new HashSet<>();
    static List<net.minecraft.world.level.ChunkPos> wild = new ArrayList<>();

    static void say(String text) { System.out.println("ESSENCECHECK " + text); }
    static void fail(String text) { problems++; if (seen.add(text) && seen.size() < 100) say("PROBLEM " + text); }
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

    private static void step(ForgeAtmospherePrototype p, MinecraftServer server) throws Exception {
        var level = server.overworld();
        ticks++;
        if (stage == 0) {
            for (int x = 0; x < CHUNKS; x++) for (int z = 0; z < CHUNKS; z++) level.setChunkForced(x, z, true);
            stage = 1;
        } else if (stage == 1) {
            for (int x = 0; x < CHUNKS; x++) for (int z = 0; z < CHUNKS; z++)
                if (level.getChunkSource().getChunkNow(x, z) == null || !p.checkReady(level, x, z)) return;
            files(server, level);
            build(p, level);
            started = ticks;
            stage = 2;
            say("STARTED cells=" + cells.size());
            server.tickRateManager().requestGameToSprint(9000);
        } else if (stage == 2) {
            watch(p);
            if (ticks - started == 4000) server.reloadResources(server.getPackRepository().getSelectedIds())
                .thenRun(() -> { reloaded = true; });
            if (ticks - started < 9000) return;
            want(reloaded, "no reload");
            want(AtmospherePack.current.materials().size() == 82 && AtmospherePack.current.colors().colors().size() == 16, "rules lost by the reload");
            finish();
            worldgen(level);
            say("RESULT " + (problems == 0 ? "PASS" : "FAIL " + problems));
            stage = 3;
            server.halt(false);
        }
    }
    static volatile boolean reloaded;

    static Block mod(String name) { return BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", name)); }
    static String id(Block block) { return BuiltInRegistries.BLOCK.getKey(block).toString(); }

    static void files(MinecraftServer server, ServerLevel level) {
        var above = new BlockPos(4, 300, 4);
        for (var e : NEW.entrySet()) {
            var name = e.getKey();
            var block = mod(name);
            var pot = mod("potted_" + name);
            var state = block.defaultBlockState();
            want(block instanceof FlowerBlock, name + " is no flower");
            want(state.is(BlockTags.SMALL_FLOWERS) && state.is(BlockTags.FLOWERS), name + " lacks the flower tags");
            want(new ItemStack(block).is(ItemTags.SMALL_FLOWERS), name + " lacks the item tag");
            want(((FlowerPotBlock) Blocks.FLOWER_POT).getFullPotsView().get(BuiltInRegistries.BLOCK.getKey(block)).get() == pot, name + " can't be potted");
            want(((FlowerPotBlock) pot).getPotted() == block, name + " pot holds something else");
            level.setBlock(above, Blocks.GRASS_BLOCK.defaultBlockState(), QUIET);
            want(state.canSurvive(level, above.above()), name + " can't stand on grass");
            level.setBlock(above, Blocks.STONE.defaultBlockState(), QUIET);
            want(!state.canSurvive(level, above.above()), name + " stands on stone");
            var drops = Block.getDrops(state, level, above, null);
            want(drops.size() == 1 && drops.getFirst().is(block.asItem()) && drops.getFirst().getCount() == 1, name + " drops " + drops);
            drops = Block.getDrops(pot.defaultBlockState(), level, above, null);
            want(drops.size() == 2 && drops.stream().anyMatch(d -> d.is(block.asItem())) && drops.stream().anyMatch(d -> d.is(Items.FLOWER_POT)), name + " pot drops " + drops);
            var input = CraftingInput.of(1, 1, List.of(new ItemStack(block)));
            var made = server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
                .map(r -> r.value().assemble(input, level.registryAccess())).orElse(ItemStack.EMPTY);
            want(made.getCount() == 1 && id(made).equals("minecraft:" + e.getValue() + "_dye"), name + " crafts into " + made);
            want(ComposterBlock.getValue(new ItemStack(block)) == 0.65F, name + " doesn't compost");
            want(block.getFlammability(state, level, above, Direction.UP) == 100, name + " doesn't burn");
            // suspicious stew takes any small flower with an effect
            want(net.minecraft.world.level.block.SuspiciousEffectHolder.tryGet(block) != null, name + " has no stew effect");
        }
        level.setBlock(above, Blocks.AIR.defaultBlockState(), QUIET);
        say("FILES checked");
    }
    static String id(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(); }

    static BlockPos at(AtmosphereGrid.CellKey<ResourceKey<Level>> key, int x, int y, int z) { return new BlockPos(key.x() * 4 + x, key.y() * 4 + y, key.z() * 4 + z); }

    static Cell add(ForgeAtmospherePrototype p, ServerLevel level, String kind, String name, String color, Block block) {
        int n = cells.size();
        if (n >= SIDE * SIDE) throw new IllegalStateException("too many cells");
        var key = new AtmosphereGrid.CellKey<>(Level.OVERWORLD, 2 * (n % SIDE) + 1, BASE_Y + 1, 2 * (n / SIDE) + 1);
        for (int x = 0; x < 4; x++) for (int y = 0; y < 4; y++) for (int z = 0; z < 4; z++)
            level.setBlock(at(key, x, y, z), (y == 0 ? Blocks.GRASS_BLOCK : Blocks.AIR).defaultBlockState(), QUIET);
        if (block != null) {
            var state = block.defaultBlockState();
            if (id(block).equals("minecraft:wither_rose") || state.canSurvive(level, at(key, 1, 1, 1)) || kind.equals("potted")) {
                level.setBlock(at(key, 1, 1, 1), state, QUIET);
                if (block instanceof DoublePlantBlock)
                    level.setBlock(at(key, 1, 2, 1), state.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER), QUIET);
            } else fail(name + " can't stand in its cell");
        }
        var cell = new Cell(kind, name, color, key, p.checkCapacity(level, key));
        cells.add(cell);
        return cell;
    }

    static void build(ForgeAtmospherePrototype p, ServerLevel level) {
        int size = SIDE * 8 + 4;
        for (var pos : BlockPos.betweenClosed(0, BASE_Y * 4, 0, size - 1, BASE_Y * 4 + 11, size - 1)) level.setBlock(pos, Blocks.BEDROCK.defaultBlockState(), QUIET);
        int flowers = 0;
        for (var color : AtmospherePack.current.colors().colors()) {
            var tag = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", "essence_flowers/" + color));
            for (var holder : BuiltInRegistries.BLOCK.getTagOrEmpty(tag)) { flowers++; add(p, level, "flower", id(holder.value()), color, holder.value()); }
        }
        for (var name : NEW.keySet()) want(cells.stream().anyMatch(c -> c.name.equals("dynamicatmosphere:" + name) && c.color.equals(NEW.get(name))), name + " is in no color tag");
        say("FLOWERS " + flowers);
        for (var block : BuiltInRegistries.BLOCK) if (block instanceof FlowerPotBlock) add(p, level, "potted", id(block), null, block);
        add(p, level, "plain", "short grass", null, Blocks.SHORT_GRASS);
        for (var material : List.of("dynamicatmosphere:red_essence", "dynamicatmosphere:black_essence", "dynamicatmosphere:pollen")) {
            var cell = add(p, level, "fading", material, null, null);
            p.checkGrid(material).set(cell.key, 400, p.checkTick(), cell.capacity);
        }
    }

    static int amount(ForgeAtmospherePrototype p, String material, Cell cell) {
        var found = p.checkGrid(material).get(cell.key);
        return found == null ? 0 : found.amount();
    }

    static void watch(ForgeAtmospherePrototype p) {
        for (var cell : cells) {
            if (cell.kind.equals("fading")) {
                int now = amount(p, cell.name, cell);
                if (cell.name.endsWith("pollen") && now != last.getOrDefault(cell, 400)) say("POLLEN " + (ticks - started) + " " + now);
                last.put(cell, now);
                continue;
            }
            for (var color : AtmospherePack.current.colors().colors()) {
                int amount = amount(p, AtmospherePack.current.colors().essence(color), cell);
                if (!color.equals(cell.color)) { want(amount == 0, cell.kind + " " + cell.name + " holds " + color); continue; }
                want(amount <= cell.capacity * 0.05, cell.name + " went past its limit: " + amount + " of " + cell.capacity);
                most.merge(cell, amount, Math::max);
                if (amount < last.getOrDefault(cell, 0)) dropped.add(cell);
                last.put(cell, amount);
            }
        }
    }

    static void finish() {
        int faded = 0;
        for (var cell : cells) {
            if (cell.kind.equals("flower")) {
                want(most.getOrDefault(cell, 0) > 0, cell.name + " never gave off " + cell.color);
                if (dropped.contains(cell)) faded++;
            }
            if (cell.kind.equals("fading")) {
                int left = last.get(cell);
                say("FADING " + cell.name + " 400 -> " + left);
                if (cell.name.endsWith("pollen")) want(left >= 400, "pollen faded to " + left); // gas passes walls, so a little of the forest's own pollen comes in
                else want(left > 60 && left < 220, cell.name + " is at " + left); // about 11 turns: 400 * 0.9^11 = 125
            }
        }
        want(faded == 25, "only " + faded + " flower cells ever lost essence");
        say("EMIT flowers=" + most.size() + " peaks=" + new TreeSet<>(most.values()) + " cells_that_faded=" + faded);
    }

    /** New chunks around the nearest Meadow and Flower Forest, and any other land that comes with them. */
    static void worldgen(ServerLevel level) {
        var counts = new TreeMap<String, Map<String, Integer>>();
        var chunks = new TreeMap<String, Set<Long>>();
        for (var biome : List.of(Biomes.MEADOW, Biomes.FLOWER_FOREST, Biomes.PLAINS, Biomes.SUNFLOWER_PLAINS)) {
            var found = level.findClosestBiome3d(h -> h.is(biome), new BlockPos(2000, 80, 2000), 6400, 32, 64);
            if (found == null) { fail("no " + biome.location() + " near"); continue; }
            var center = new net.minecraft.world.level.ChunkPos(found.getFirst());
            for (int cx = -5; cx <= 5; cx++) for (int cz = -5; cz <= 5; cz++) {
                var chunk = level.getChunk(center.x + cx, center.z + cz);
                for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                    int top = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z);
                    for (int y = top; y > top - 30; y--) {
                        var pos = new BlockPos(chunk.getPos().getMinBlockX() + x, y, chunk.getPos().getMinBlockZ() + z);
                        var here = level.getBiome(pos).unwrapKey().orElseThrow().location().getPath();
                        if (y == top) chunks.computeIfAbsent(here, k -> new HashSet<>()).add(chunk.getPos().toLong());
                        var state = chunk.getBlockState(pos);
                        var name = BuiltInRegistries.BLOCK.getKey(state.getBlock());
                        if (state.is(BlockTags.FLOWERS) && !(state.getBlock() instanceof LeavesBlock)) counts.computeIfAbsent(here, k -> new TreeMap<>()).merge(name.toString(), 1, Integer::sum);
                        if (NEW.containsKey(name.getPath()) && name.getNamespace().equals("dynamicatmosphere") && !state.canSurvive(level, pos)) fail(name + " grew where it can't stand");
                    }
                }
            }
        }
        for (var e : counts.entrySet()) say("GROWN " + e.getKey() + " chunks=" + chunks.getOrDefault(e.getKey(), Set.of()).size() + " " + e.getValue());
        for (var name : NEW.keySet()) for (var biome : List.of("meadow", "flower_forest"))
            want(counts.getOrDefault(biome, Map.of()).getOrDefault("dynamicatmosphere:" + name, 0) > 0, "no " + name + " in " + biome);
    }
}
