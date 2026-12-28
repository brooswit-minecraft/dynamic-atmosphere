package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerLevel;

/** Additional atmospheric materials introduced after the dedicated Vapor and Smoke formats. */
public final class AtmosphereMaterial {
    public static final AtmosphereMaterial DUST = new AtmosphereMaterial("dust");
    public static final AtmosphereMaterial OBSIDIAN_POWDER = new AtmosphereMaterial("obsidian_powder");
    public static final AtmosphereMaterial VOID_GAS = new AtmosphereMaterial("void_gas");
    public static final AtmosphereMaterial EXHAUST = new AtmosphereMaterial("exhaust");
    public static final AtmosphereMaterial SLIME = new AtmosphereMaterial("slime");
    public static final AtmosphereMaterial ZOMBIE_FOG = new AtmosphereMaterial("zombie_fog");
    public static final AtmosphereMaterial NETHER_GAS = new AtmosphereMaterial("nether_gas");
    public static final AtmosphereMaterial GLOW_GAS = new AtmosphereMaterial("glow_gas");
    public static final AtmosphereMaterial NETHER_FOG = new AtmosphereMaterial("nether_fog");
    static final java.util.List<AtmosphereMaterial> BUILT_INS = java.util.List.of(
        DUST, OBSIDIAN_POWDER, VOID_GAS, EXHAUST, SLIME, ZOMBIE_FOG, NETHER_GAS, GLOW_GAS, NETHER_FOG);
    private static volatile java.util.List<AtmosphereMaterial> active = BUILT_INS;
    private final String id;

    private AtmosphereMaterial(String id) { this.id = id; }

    public static AtmosphereMaterial[] values() { return active.toArray(AtmosphereMaterial[]::new); }
    static void activate(java.util.List<AtmosphereMaterial> materials) { active = java.util.List.copyOf(materials); }

    /** Vapor, smoke and the built-in gases, whose amounts are kept by their own mechanics. */
    static boolean hasOwnMechanics(String material) {
        return material.equals("dynamicatmosphere:vapor") || material.equals("dynamicatmosphere:smoke")
            || BUILT_INS.stream().anyMatch(builtIn -> builtIn.key().equals(material));
    }

    static AtmosphereMaterial fromId(String id) {
        var key = net.minecraft.resources.ResourceLocation.parse(id.contains(":") ? id : "dynamicatmosphere:" + id);
        if (key.getNamespace().equals("dynamicatmosphere")) {
            for (var builtin : BUILT_INS) if (builtin.id.equals(key.getPath())) return builtin;
        }
        return new AtmosphereMaterial(key.toString());
    }

    public String key() { return id.contains(":") ? id : "dynamicatmosphere:" + id; }
    public String name() { return id.toUpperCase(java.util.Locale.ROOT); }
    @Override public boolean equals(Object other) { return other instanceof AtmosphereMaterial m && id.equals(m.id); }
    @Override public String toString() { return id.contains(":") ? id : name(); }
    @Override public int hashCode() { return id.hashCode(); }
    public static final StreamCodec<RegistryFriendlyByteBuf, AtmosphereMaterial> STREAM_CODEC =
        StreamCodec.of((buffer, material) -> buffer.writeUtf(material.key()), buffer -> fromId(buffer.readUtf()));

    public String id() { return id; }
    /** Every material shares the grid's cell size; there is no per-material override. */
    public int cellSize() { return AtmosphereGridLayout.CELL_SIZE; }
    public int simulationIntervalTicks() { return AtmospherePack.interval(key(), DynamicAtmosphereServerConfig.snapshot().runtime().simulationIntervalTicks()); }

    public int cellCoordinate(int blockCoordinate) {
        return Math.floorDiv(blockCoordinate, cellSize());
    }

    public int chunkCoordinate(int cellCoordinate) {
        return Math.floorDiv(cellCoordinate, 16 / cellSize());
    }

    public int capacityForAirBlocks(int airBlocks) {
        int volume = cellSize() * cellSize() * cellSize();
        int empty = Math.clamp(airBlocks, 0, volume);
        return empty == 0 ? 0 : Math.max(1, empty * AtmosphereGrid.MAX_AMOUNT / volume);
    }

    public long nextSimulationTick(long tick) {
        int interval = simulationIntervalTicks();
        return Math.multiplyExact(Math.floorDiv(tick, interval) + 1, (long) interval);
    }

    public long nextProducerTick(long tick) {
        if (tick < 0) throw new IllegalArgumentException("tick must be non-negative");
        int interval = DynamicAtmosphereServerConfig.snapshot().runtime().producerIntervalTicks();
        return Math.multiplyExact(Math.floorDiv(tick, interval) + 1, (long) interval);
    }

    /**
     * MINECRAFT-1 (B1/B2/B3): the preferred resting height ("home") this material's cells drift
     * toward. Dust, Obsidian Powder, Void Gas, Exhaust, Zombie Fog, Nether Gas and Nether Fog
     * rest on the dimension's own bottom (structural, not configurable, same as every other
     * ground-hugging gas/fog introduced here); Slime rests at an absolute, configurable height
     * clamped to the dimension's build range; Glow Gas rests at a literal Y=0, not configurable.
     */
    public int home(ServerLevel level) { return home(level,null); }

    public int home(ServerLevel level, net.minecraft.core.BlockPos pos) {
        var snapshot = DynamicAtmosphereServerConfig.snapshot();
        int fallback = this == SLIME ? snapshot.slime().preferredHeight()
            : this == GLOW_GAS ? 0 : level.getMinBuildHeight();
        return AtmospherePack.home(key(), fallback, level, pos);
    }
}
