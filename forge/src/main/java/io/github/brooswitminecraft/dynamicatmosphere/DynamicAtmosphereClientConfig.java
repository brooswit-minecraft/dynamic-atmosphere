package io.github.brooswitminecraft.dynamicatmosphere;

import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.fml.event.config.ModConfigEvent;

/** Client presentation and bounded-work tuning. Fetch a fresh snapshot to observe config reloads. */
public final class DynamicAtmosphereClientConfig {
    public static final String FILE_NAME = "dynamicatmosphere-client.toml";
    /**
     * Config-format revision for THIS file, recorded by ConfigVersionGuard in the sidecar file
     * {@code dynamicatmosphere-client.toml.version}, never inside the TOML: NeoForge's load-time
     * correction removes keys outside the {@link ModConfigSpec}. Bump it only for a genuine
     * format change; on a mismatch the guard keeps the old file as
     * {@code dynamicatmosphere-client.toml.bak-<oldVersion>} (never overwriting an earlier backup)
     * and lets the file regenerate from defaults, unless an in-place migration exists.
     */
    public static final int CURRENT_VERSION = 1;
    public static final ModConfigSpec SPEC;

    private static final BooleanOption ENABLED;
    private static final IntOption SLICES_PER_BASE_CELL;
    private static final IntOption TRANSITION_TICKS;
    private static final IntOption CACHE_SAVE_INTERVAL;
    private static final BooleanOption MOMENTUM_PARTICLES;
    private static final BooleanOption ORE_GLINTS;
    public static boolean oreGlints() { return ENABLED.get() && ORE_GLINTS.get(); }
    public static boolean momentumParticles() { return ENABLED.get() && MOMENTUM_PARTICLES.get(); }
    public static int cacheSaveIntervalTicks() { return CACHE_SAVE_INTERVAL.get(); }
    private static final IntOption SELECTION_WORK;
    private static final IntOption SLICES_PER_BATCH;
    private static final DoubleOption MAX_DISTANCE_MULTIPLIER;
    private static final DoubleOption FADE_START_FRACTION;

    private static final DoubleOption CELESTIAL_TINT_MAX_STRENGTH;
    private static final IntOption SUN_TINT_COLOR;
    private static final IntOption MOON_TINT_COLOR;

    private static final DoubleOption VAPOR_DARKNESS_OPACITY_BOOST;
    private static final DoubleOption VAPOR_DENSITY;
    private static final DoubleOption SMOKE_DENSITY;
    private static final DoubleOption DUST_DENSITY;
    private static final DoubleOption VOID_GAS_DENSITY;
    private static final DoubleOption EXHAUST_DENSITY;
    private static final DoubleOption SLIME_DENSITY;
    private static final DoubleOption OBSIDIAN_POWDER_DENSITY;
    private static final DoubleOption ZOMBIE_FOG_DENSITY;
    private static final DoubleOption NETHER_GAS_DENSITY;
    private static final DoubleOption GLOW_GAS_DENSITY;
    private static final DoubleOption NETHER_FOG_DENSITY;

    private static final IntOption VAPOR_COLOR;
    private static final IntOption SMOKE_COLOR;
    private static final IntOption DUST_COLOR;
    private static final IntOption VOID_GAS_COLOR;
    private static final IntOption EXHAUST_COLOR;
    private static final IntOption SLIME_COLOR;
    private static final IntOption OBSIDIAN_POWDER_COLOR;
    private static final IntOption ZOMBIE_FOG_COLOR;
    private static final IntOption NETHER_GAS_COLOR;
    private static final IntOption GLOW_GAS_COLOR;
    private static final IntOption NETHER_FOG_COLOR;

    private static final IntOption CELL_BUDGET;
    /** Known lightmap-replacing mods. DarkAroundMe's id is listed both ways because its jar does not advertise it. */
    public static final String DEFAULT_YIELD_TO_MODS = "darkaroundme,dark,darkness,true_darkness,truedarkness";

    private static final BooleanOption PITCH_BLACK;
    private static final BooleanOption PITCH_BLACK_FOG;
    private static final StringOption PITCH_BLACK_YIELD_TO_MODS;
    /** Built-in pitch-black darkness: light level 0 with no skylight renders black. Client only, applies live. */
    public static boolean pitchBlackDarkness() { return PITCH_BLACK.get(); }
    /** Opt-in: fades the fog/clear colour toward black while the camera itself stands in pitch darkness. */
    public static boolean pitchBlackFog() { return PITCH_BLACK_FOG.get(); }
    /** Comma-separated mod ids; when any is loaded, built-in darkness stays off so lightmap edits never stack. */
    public static String pitchBlackYieldToMods() { return PITCH_BLACK_YIELD_TO_MODS.get(); }
    public enum DynamicPropagation { DISTANCE, OBSTRUCTION_AWARE, DETAILED }
    public enum LightInterpolation { OFF, SMOOTH, PER_FRAME }
    public enum LightFlicker { OFF, SUBTLE, REALISTIC }
    public enum AtmosphereIllumination { OFF, BASIC, PER_VOLUME, PER_SAMPLE }
    private static final BooleanOption DYNAMIC_LIGHT_RENDERING, DYNAMIC_DISTANCE_THROTTLE, DYNAMIC_STATIONARY_CACHE;
    private static final IntOption DYNAMIC_UPDATE_INTERVAL, DYNAMIC_SOURCE_DISTANCE, DYNAMIC_SOURCE_LIMIT;
    private static final String DEFAULT_DYNAMIC_ITEM_COLORS = "minecraft:torch=FFD18A,minecraft:lantern=FFD18A,minecraft:soul_torch=70DFFF,minecraft:soul_lantern=70DFFF,minecraft:redstone_torch=FF5330,minecraft:glowstone=FFD09A,minecraft:sea_lantern=CDFFF2,minecraft:shroomlight=FFAD64,minecraft:ochre_froglight=FFF4B4,minecraft:verdant_froglight=C4FFA0,minecraft:pearlescent_froglight=F5C8FF,minecraft:jack_o_lantern=FFB14D";
    private static final StringOption DYNAMIC_ITEM_COLORS;
    public static String dynamicItemColors() {return DYNAMIC_ITEM_COLORS.get();}
    private static final ModConfigSpec.EnumValue<DynamicPropagation> DYNAMIC_PROPAGATION;
    private static final ModConfigSpec.EnumValue<LightInterpolation> DYNAMIC_INTERPOLATION;
    private static final ModConfigSpec.EnumValue<LightFlicker> LIGHT_FLICKER;
    private static final ModConfigSpec.EnumValue<AtmosphereIllumination> ATMOSPHERE_ILLUMINATION, BLOCK_FOG_ILLUMINATION, SKY_FOG_ILLUMINATION;
    private static final BooleanOption FOG_COLOR_ABSORPTION;
    public static boolean dynamicLightRendering() { return DYNAMIC_LIGHT_RENDERING.get(); }
    public static int dynamicLightInterval() { return DYNAMIC_UPDATE_INTERVAL.get(); }
    public static int dynamicLightDistance() { return DYNAMIC_SOURCE_DISTANCE.get(); }
    public static int dynamicLightSourceLimit() { return DYNAMIC_SOURCE_LIMIT.get(); }
    public static boolean dynamicLightThrottle() { return DYNAMIC_DISTANCE_THROTTLE.get(); }
    public static boolean dynamicLightStationaryCache() { return DYNAMIC_STATIONARY_CACHE.get(); }
    public static DynamicPropagation dynamicLightPropagation() {
        try { return DYNAMIC_PROPAGATION.get(); } catch(IllegalStateException ignored) { return DynamicPropagation.OBSTRUCTION_AWARE; }
    }
    public static LightInterpolation dynamicLightInterpolation() { return DYNAMIC_INTERPOLATION.get(); }
    public static LightFlicker lightFlicker() { return LIGHT_FLICKER.get(); }
    public static AtmosphereIllumination dynamicAtmosphereIllumination() {
        try { return ATMOSPHERE_ILLUMINATION.get(); } catch(IllegalStateException ignored) { return AtmosphereIllumination.PER_VOLUME; }
    }
    public static AtmosphereIllumination blockFogIllumination() {
        try { return BLOCK_FOG_ILLUMINATION.get(); } catch(IllegalStateException ignored) { return AtmosphereIllumination.PER_VOLUME; }
    }
    public static AtmosphereIllumination skyFogIllumination() {
        try { return SKY_FOG_ILLUMINATION.get(); } catch(IllegalStateException ignored) { return AtmosphereIllumination.PER_VOLUME; }
    }
    public static boolean staticFogIlluminationEnabled() {
        return blockFogIllumination()!=AtmosphereIllumination.OFF || skyFogIllumination()!=AtmosphereIllumination.OFF;
    }
    public static boolean fogColorAbsorption() { return FOG_COLOR_ABSORPTION.get(); }
    private static volatile Snapshot cached;
    private static Snapshot manualSnapshot;
    private static final VisualDistanceLease DISTANCE_LEASE = new VisualDistanceLease(2.0);
    private static final VisualSliceLease SLICE_LEASE = new VisualSliceLease(4);

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.push("rendering");
        ENABLED = bool(builder, "enabled", true);
        MOMENTUM_PARTICLES = bool(builder, "momentumParticles", true);
        builder.comment("Small glowing specks in an ore's essence color on its open faces. They change no light level.");
        ORE_GLINTS = bool(builder, "oreGlints", true);
        SLICES_PER_BASE_CELL = integer(builder, "slicesPerBaseCell", 4, 1, 64);
        CACHE_SAVE_INTERVAL = integer(builder, "cacheSaveIntervalTicks", 200, 1, Integer.MAX_VALUE);
        TRANSITION_TICKS = integer(builder, "transitionTicks", 10, 0, 1200);
        SELECTION_WORK = integer(builder, "selectionWorkPerTick", 4096, 1, 1_000_000);
        SLICES_PER_BATCH = integer(builder, "slicesPerBatch", 4096, 1, 1_000_000);
        // Uniform max visible distance, shared by every material (replaces the seven
        // per-material *ReachMultiplier keys removed in ATMO-28/ATMO-39). Default 2.0
        // matches Vapor/Smoke/Void Gas/Slime's prior multiplier; Dust/Exhaust/Obsidian Powder
        // move from 0.25 to 2.0, rendering substantially farther (see PR body/CHANGELOG).
        MAX_DISTANCE_MULTIPLIER = decimal(builder, "maxDistanceMultiplier", 2, 0.25, 4);
        // Fraction of maxDistanceMultiplier's distance at which the horizontal fade
        // begins; opacity is full below this fraction, falls to zero at max distance.
        FADE_START_FRACTION = decimal(builder, "fadeStartFraction", 0.75, 0, 1);
        // Maximum contribution from a celestial body visible from the atmosphere cell.
        CELESTIAL_TINT_MAX_STRENGTH = decimal(builder, "celestialTintMaxStrength", 0.35, 0, 1);
        builder.comment("Packed 0xRRGGBB. Warm low-sun colour, not the pale-yellow disc texture colour --",
            "chosen to read as directional lighting, not a second sun render.");
        SUN_TINT_COLOR = integer(builder, "sunTintColor", 0xFFCB82, 0x000000, 0xFFFFFF);
        builder.comment("Packed 0xRRGGBB. Cool pale-blue moonlight colour.");
        MOON_TINT_COLOR = integer(builder, "moonTintColor", 0xA9C4E8, 0x000000, 0xFFFFFF);
        builder.pop();

        builder.push("materials");
        // MINECRAFT-21: vaporOpticalDensity 1 -> 1.2; smokeOpticalDensity 2 -> 4;
        // obsidianPowderOpticalDensity (renamed by MINECRAFT-16/C2 from enderGasOpticalDensity) 40 -> 0.3.
        // Every value here is paired with the matching AtmosphereRenderMaterial enum literal default
        // (client package) — the two must change together or the renderer's config read stays stale.
        // MINECRAFT-387: extra optical-density multiplier applied ONLY to Vapor, scaling smoothly
        // from 1x (no change) at full fog brightness up to this cap as the live fog colour's
        // luminance approaches black -- the "nearly invisible at night" report. Modelled as
        // optical density rather than a direct alpha multiply so it composes with the existing
        // amount/thickness/slicesPerBaseCell transmittance math instead of fighting it; see
        // AtmosphereRenderMaterial#vaporOpacity for the curve. 1 disables the boost outright
        // (Vapor behaves exactly as before MINECRAFT-387); the 6 ceiling keeps even pitch-black
        // fog from saturating to a solid wall at low amounts, which would read as a bug, not fog.
        VAPOR_DARKNESS_OPACITY_BOOST = decimal(builder, "vaporDarknessOpacityBoost", 3, 1, 6);
        VAPOR_DENSITY = decimal(builder, "vaporOpticalDensity", 1.2, 0, 1000);
        SMOKE_DENSITY = decimal(builder, "smokeOpticalDensity", 4, 0, 1000);
        DUST_DENSITY = decimal(builder, "dustOpticalDensity", 1, 0, 1000);
        VOID_GAS_DENSITY = decimal(builder, "voidGasOpticalDensity", 4, 0, 1000);
        EXHAUST_DENSITY = decimal(builder, "exhaustOpticalDensity", 1, 0, 1000);
        SLIME_DENSITY = decimal(builder, "slimeOpticalDensity", 4, 0, 1000);
        OBSIDIAN_POWDER_DENSITY = decimal(builder, "obsidianPowderOpticalDensity", 0.3, 0, 1000);
        ZOMBIE_FOG_DENSITY = decimal(builder, "zombieFogOpticalDensity", 4, 0, 1000);
        NETHER_GAS_DENSITY = decimal(builder, "netherGasOpticalDensity", 4, 0, 1000);
        // MINECRAFT-1 (B2): 2x Vapor's optical density (see the catalog default in AtmosphericMaterials).
        // The renderer reads this client-config value, not the catalog field -- both must match.
        GLOW_GAS_DENSITY = decimal(builder, "glowGasOpticalDensity", 2, 0, 1000);
        // MINECRAFT-1 (B3): vapor-like default; see the catalog default in AtmosphericMaterials.
        NETHER_FOG_DENSITY = decimal(builder, "netherFogOpticalDensity", 1, 0, 1000);

        // MINECRAFT-21 (transferred from MINECRAFT-20): all materials' colours are now
        // client config values, not AtmosphereRenderMaterial enum literals (a full mod release
        // used to be required to retune a colour). Colours are packed 0xRRGGBB, range 0-0xFFFFFF.
        // Vapor's own colour key is defined for catalog/config parity but is NOT read by the
        // renderer: AtmosphereRenderMaterial.channel() always uses the live fog colour for Vapor.
        builder.comment("Packed 0xRRGGBB. Defined for config/catalog parity; the renderer always uses the",
            "live fog colour for Vapor, never this value.");
        VAPOR_COLOR = integer(builder, "vaporColor", 0x000000, 0x000000, 0xFFFFFF);
        builder.comment("Packed 0xRRGGBB. Deliberately NOT pure black (0x000000): off-black keeps Smoke",
            "visually distinct from Void Gas, the other common heavy material at this density.");
        SMOKE_COLOR = integer(builder, "smokeColor", 0x0D0A08, 0x000000, 0xFFFFFF);
        // MINECRAFT-398: 0x8B4513 (saddle brown) -> 0xD2B48C (tan), a sandier hue per user
        // request. This changes the SPEC default only: a pre-existing config file already has
        // the old value physically written (NeoForge materializes every spec default into the
        // file on first generation), indistinguishable at the file level from a genuine
        // explicit override, so existing installs keep rendering 0x8B4513 until that file is
        // deleted/regenerated or the value is edited by hand. A configVersion bump
        // (ConfigVersionGuard) was deliberately NOT used to force this: it resets the ENTIRE
        // file, including unrelated settings the player may have deliberately tuned, which is
        // not an acceptable cost for a single material's default colour. Only fresh installs
        // (no existing file) pick up the new default automatically.
        builder.comment("Packed 0xRRGGBB.");
        DUST_COLOR = integer(builder, "dustColor", 0xD2B48C, 0x000000, 0xFFFFFF);
        builder.comment("Packed 0xRRGGBB.");
        VOID_GAS_COLOR = integer(builder, "voidGasColor", 0x000000, 0x000000, 0xFFFFFF);
        builder.comment("Packed 0xRRGGBB.");
        EXHAUST_COLOR = integer(builder, "exhaustColor", 0xFFFF00, 0x000000, 0xFFFFFF);
        builder.comment("Packed 0xRRGGBB.");
        SLIME_COLOR = integer(builder, "slimeColor", 0x00FF00, 0x000000, 0xFFFFFF);
        builder.comment("Packed 0xRRGGBB. PROPOSED value (ATMO-22 comment 23234), pending in-game",
            "visual confirmation against Smoke/Void Gas at representative densities.");
        OBSIDIAN_POWDER_COLOR = integer(builder, "obsidianPowderColor", 0x1A1025, 0x000000, 0xFFFFFF);
        builder.comment("Packed 0xRRGGBB.");
        ZOMBIE_FOG_COLOR = integer(builder, "zombieFogColor", 0x808080, 0x000000, 0xFFFFFF);
        builder.comment("Packed 0xRRGGBB.");
        NETHER_GAS_COLOR = integer(builder, "netherGasColor", 0x6B8E23, 0x000000, 0xFFFFFF);
        builder.comment("Packed 0xRRGGBB.");
        GLOW_GAS_COLOR = integer(builder, "glowGasColor", 0xFFC83C, 0x000000, 0xFFFFFF);
        builder.comment("Packed 0xRRGGBB.");
        NETHER_FOG_COLOR = integer(builder, "netherFogColor", 0x400000, 0x000000, 0xFFFFFF);
        builder.pop();

        builder.push("darkness");
        builder.comment("Built-in pitch-black darkness. Places with block light 0 and no skylight (sealed caves,",
            "unlit Nether) render black instead of the vanilla grey floor. Torches, lanterns, lava and sunlight",
            "keep their light, Night Vision and Conduit Power still brighten everything, and the End's always-bright",
            "lightmap is untouched. Client-side only; server lighting and spawning are unchanged. Set false to",
            "return to the vanilla lightmap; the change applies within a tick, no restart needed.");
        PITCH_BLACK = bool(builder, "pitchBlack", true);
        builder.comment("Optional. While the camera itself is in pitch darkness, fade the whole fog/clear colour toward",
            "black so unrendered gaps and distant fog do not glow grey. Off by default: it follows the camera's",
            "light, not what is being looked at, so lit landmarks inside the fog range (a distant lava lake seen",
            "from an unlit Nether ledge) can fade into black. Only used while pitchBlack is active.");
        PITCH_BLACK_FOG = bool(builder, "darkenFog", false);
        builder.comment("Comma-separated mod ids. If any of these is loaded, built-in darkness stays off (a log line",
            "says which) so two lightmap mods never stack. Remove an id here to force built-in darkness on.");
        PITCH_BLACK_YIELD_TO_MODS = string(builder, "yieldToMods", DEFAULT_YIELD_TO_MODS);
        builder.pop();

        builder.push("allocation");
        CELL_BUDGET = restartInteger(builder, "cellBudget", 200_000, 1, 2_000_000);
        builder.pop();
        builder.push("illumination");
        builder.comment("Show transient dynamic block light. Server gameplay remains independently configured.");
        DYNAMIC_LIGHT_RENDERING = bool(builder, "rendering", true);
        builder.comment("Ticks between client source-field/terrain-light updates; mesh rebuilds are paced separately.");
        DYNAMIC_UPDATE_INTERVAL = integer(builder, "lightUpdateIntervalTicks", 2, 1, 20);
        builder.comment("Maximum Manhattan distance from the camera for visual source selection, in blocks.");
        DYNAMIC_SOURCE_DISTANCE = integer(builder, "maxSourceDistance", 64, 8, 128);
        builder.comment("Nearest simultaneous visual sources; server gameplay has a separate budget.");
        DYNAMIC_SOURCE_LIMIT = integer(builder, "activeSourceLimit", 64, 1, 64);
        builder.comment("DISTANCE ignores obstructions for speed; OBSTRUCTION_AWARE follows actual block opacity/face occlusion; DETAILED additionally attenuates through partly occluded faces. Server always uses obstruction-aware.");
        DYNAMIC_PROPAGATION = builder.defineEnum("propagation", DynamicPropagation.OBSTRUCTION_AWARE);
        builder.comment("OFF snaps source updates; SMOOTH blends at tick rate; PER_FRAME also blends entity and fog samples at render rate. Terrain mesh rebuilds remain bounded.");
        DYNAMIC_INTERPOLATION = builder.defineEnum("interpolation",LightInterpolation.SMOOTH);
        builder.comment("Visual-only flame flicker: OFF steady, SUBTLE mild wandering intensity, REALISTIC irregular stronger changes. Server spawn protection is unchanged.");
        LIGHT_FLICKER = builder.defineEnum("flicker",LightFlicker.OFF);
        builder.comment("Client-only source-specific RGB tints for enhanced/colored lighting. Comma-separated namespace:item=RRGGBB; unknown luminous items default to white. Does not alter server light strength.");
        DYNAMIC_ITEM_COLORS = string(builder,"itemLightColors",DEFAULT_DYNAMIC_ITEM_COLORS);
        builder.comment("Dynamic-light contribution to fog independently of terrain mode. OFF: none; BASIC: camera-level uniform; PER_VOLUME: each centre; PER_SAMPLE: centre and octant samples in coarse volumes.");
        ATMOSPHERE_ILLUMINATION = builder.defineEnum("dynamicFogIllumination", AtmosphereIllumination.PER_VOLUME);
        builder.comment("Custom placed-block light contribution to fog: OFF keeps native darkness baseline only; BASIC samples the camera; PER_VOLUME samples each centre; PER_SAMPLE additionally samples coarse-volume octants.");
        BLOCK_FOG_ILLUMINATION = builder.defineEnum("placedBlockFogIllumination",AtmosphereIllumination.PER_VOLUME);
        builder.comment("Custom sky-light contribution to fog, independent of terrain lighting and placed-block/dynamic fog modes.");
        SKY_FOG_ILLUMINATION = builder.defineEnum("skyFogIllumination",AtmosphereIllumination.PER_VOLUME);
        builder.comment("Absorption multiplies fog material colour by the incident light hue; off blends scattered light hue into the material instead.");
        FOG_COLOR_ABSORPTION = bool(builder,"fogColorAbsorption",true);
        builder.comment("Uncached far source fields (beyond half maxSourceDistance) are built at half the update frequency.");
        DYNAMIC_DISTANCE_THROTTLE = bool(builder,"distanceBasedUpdateThrottle", true);
        builder.comment("Keep a stationary visual field until an item/opacity/chunk changes. Off refreshes stationary fields round-robin within the same bounded build budget.");
        DYNAMIC_STATIONARY_CACHE = bool(builder,"stationaryCache", true);
        builder.pop();
        SPEC = builder.build();
        manualSnapshot = readSnapshot();
        cached = manualSnapshot;
        resetPresentationLeases();
    }

    public static Snapshot snapshot() {
        return cached;
    }

    public static void onLoading(ModConfigEvent.Loading event) { refresh(event); }
    public static void onReloading(ModConfigEvent.Reloading event) { refresh(event); }
    public static void onUnloading(ModConfigEvent.Unloading event) { refresh(event); }

    private static synchronized void refresh(ModConfigEvent event) {
        if (event.getConfig().getSpec() == SPEC) {
            manualSnapshot = readSnapshot();
            resetPresentationLeases();
        }
    }

    /**
     * V1 optional optimizer lease: only the client presentation radius, never simulation,
     * config files, darkness or collision. A manual config reload revokes the entire lease.
     * Zero token means unavailable; NaN from value means the caller's lease was revoked.
     */
    public static synchronized long acquireOptimizerDistanceV1() {
        return DISTANCE_LEASE.acquire(SPEC.isLoaded() && manualSnapshot.enabled());
    }
    public static synchronized double optimizerDistanceValueV1(long token) {
        return DISTANCE_LEASE.value(token);
    }
    public static synchronized boolean setOptimizerDistanceV1(long token, double value) {
        if (!DISTANCE_LEASE.set(token,value)) return false;
        publishPresentationSnapshot();
        return true;
    }
    public static synchronized void releaseOptimizerDistanceV1(long token) {
        if (DISTANCE_LEASE.release(token)) publishPresentationSnapshot();
    }
    /**
     * Independent V1 geometry detail lease. Only the number of visual slices
     * per base cell changes, within the existing manual range. The original
     * optical density, simulation and persisted settings are untouched.
     * Zero token means unavailable; -1 means revoked.
     */
    public static synchronized long acquireOptimizerSlicesV1() {
        return SLICE_LEASE.acquire(SPEC.isLoaded() && manualSnapshot.enabled());
    }
    public static synchronized int optimizerSlicesValueV1(long token) {
        return SLICE_LEASE.value(token);
    }
    public static synchronized boolean setOptimizerSlicesV1(long token, int value) {
        if (!SLICE_LEASE.set(token,value)) return false;
        publishPresentationSnapshot();
        return true;
    }
    public static synchronized void releaseOptimizerSlicesV1(long token) {
        if (SLICE_LEASE.release(token)) publishPresentationSnapshot();
    }

    /** The existing disconnect hook now revokes both client presentation leases. */
    public static synchronized void clearOptimizerDistanceOnDisconnect() {
        resetPresentationLeases();
    }

    private static void resetPresentationLeases() {
        DISTANCE_LEASE.reset(manualSnapshot.maxDistanceMultiplier());
        SLICE_LEASE.reset(manualSnapshot.slicesPerBaseCell());
        cached = manualSnapshot;
    }
    private static void publishPresentationSnapshot() {
        cached = composePresentation(manualSnapshot, DISTANCE_LEASE.effective(), SLICE_LEASE.effective());
    }
    static Snapshot composePresentation(Snapshot manual, double distance, int slices) {
        if (distance == manual.maxDistanceMultiplier() && slices == manual.slicesPerBaseCell()) return manual;
        return manual.withPresentation(distance,slices);
    }

    private static Snapshot readSnapshot() {
        return new Snapshot(
            ENABLED.get(), SLICES_PER_BASE_CELL.get(), TRANSITION_TICKS.get(), SELECTION_WORK.get(),
            SLICES_PER_BATCH.get(), MAX_DISTANCE_MULTIPLIER.get(), FADE_START_FRACTION.get(),
            CELESTIAL_TINT_MAX_STRENGTH.get(), SUN_TINT_COLOR.get(), MOON_TINT_COLOR.get(),
            VAPOR_DARKNESS_OPACITY_BOOST.get(),
            new Material(VAPOR_DENSITY.get(), VAPOR_COLOR.get()),
            new Material(SMOKE_DENSITY.get(), SMOKE_COLOR.get()),
            new Material(DUST_DENSITY.get(), DUST_COLOR.get()),
            new Material(VOID_GAS_DENSITY.get(), VOID_GAS_COLOR.get()),
            new Material(EXHAUST_DENSITY.get(), EXHAUST_COLOR.get()),
            new Material(SLIME_DENSITY.get(), SLIME_COLOR.get()),
            new Material(OBSIDIAN_POWDER_DENSITY.get(), OBSIDIAN_POWDER_COLOR.get()),
            new Material(ZOMBIE_FOG_DENSITY.get(), ZOMBIE_FOG_COLOR.get()),
            new Material(NETHER_GAS_DENSITY.get(), NETHER_GAS_COLOR.get()),
            new Material(GLOW_GAS_DENSITY.get(), GLOW_GAS_COLOR.get()),
            new Material(NETHER_FOG_DENSITY.get(), NETHER_FOG_COLOR.get()),
            new Allocation(CELL_BUDGET.get())
        );
    }

    static int validInt(Integer value, int fallback, int min, int max) {
        return value != null && value >= min && value <= max ? value : fallback;
    }

    static double validDouble(Double value, double fallback, double min, double max) {
        return value != null && Double.isFinite(value) && value >= min && value <= max ? value : fallback;
    }

    private static BooleanOption bool(ModConfigSpec.Builder builder, String name, boolean fallback) {
        return new BooleanOption(builder.define(name, fallback), fallback);
    }

    private static StringOption string(ModConfigSpec.Builder builder, String name, String fallback) {
        return new StringOption(builder.define(name, fallback), fallback);
    }

    private static IntOption integer(ModConfigSpec.Builder builder, String name, int fallback, int min, int max) {
        return new IntOption(builder.defineInRange(name, fallback, min, max), fallback, min, max);
    }

    private static IntOption restartInteger(
        ModConfigSpec.Builder builder, String name, int fallback, int min, int max
    ) {
        builder.gameRestart();
        return integer(builder, name, fallback, min, max);
    }

    private static DoubleOption decimal(
        ModConfigSpec.Builder builder, String name, double fallback, double min, double max
    ) {
        return new DoubleOption(builder.defineInRange(name, fallback, min, max), fallback, min, max);
    }

    private record BooleanOption(ModConfigSpec.BooleanValue value, boolean fallback) {
        boolean get() {
            try {
                Boolean configured = value.get();
                return configured == null ? fallback : configured;
            } catch (IllegalStateException ignored) {
                return fallback;
            }
        }
    }

    private record StringOption(ModConfigSpec.ConfigValue<String> value, String fallback) {
        String get() {
            try {
                String configured = value.get();
                return configured == null ? fallback : configured;
            } catch (IllegalStateException ignored) {
                return fallback;
            }
        }
    }

    private record IntOption(ModConfigSpec.IntValue value, int fallback, int min, int max) {
        int get() {
            try {
                return validInt(value.get(), fallback, min, max);
            } catch (IllegalStateException ignored) {
                return fallback;
            }
        }
    }

    private record DoubleOption(ModConfigSpec.DoubleValue value, double fallback, double min, double max) {
        double get() {
            try {
                return validDouble(value.get(), fallback, min, max);
            } catch (IllegalStateException ignored) {
                return fallback;
            }
        }
    }

    public record Snapshot(boolean enabled, int slicesPerBaseCell, int transitionTicks,
                           int selectionWorkPerTick, int slicesPerBatch,
                           double maxDistanceMultiplier, double fadeStartFraction,
                           double celestialTintMaxStrength, int sunTintColor, int moonTintColor,
                           double vaporDarknessOpacityBoost,
                           Material vapor, Material smoke,
                           Material dust, Material voidGas, Material exhaust, Material slime,
                           Material obsidianPowder, Material zombieFog, Material netherGas, Material glowGas,
                           Material netherFog, Allocation allocation) {
        Snapshot withDistance(double value) {
            return withPresentation(value,slicesPerBaseCell);
        }
        Snapshot withPresentation(double distance,int slices) {
            return new Snapshot(enabled,slices,transitionTicks,selectionWorkPerTick,
                slicesPerBatch,distance,fadeStartFraction,celestialTintMaxStrength,sunTintColor,moonTintColor,
                vaporDarknessOpacityBoost,vapor,smoke,dust,voidGas,exhaust,slime,obsidianPowder,
                zombieFog,netherGas,glowGas,netherFog,allocation);
        }
    }
    public record Material(double opticalDensity, int color) { }
    public record Allocation(int cellBudget) { }

    private DynamicAtmosphereClientConfig() { }
}
