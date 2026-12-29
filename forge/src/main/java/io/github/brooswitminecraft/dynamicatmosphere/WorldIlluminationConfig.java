package io.github.brooswitminecraft.dynamicatmosphere;

import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.fml.event.config.ModConfigEvent;
import java.util.*;

/** Separate visual-only client settings; no server light-engine changes. */
public final class WorldIlluminationConfig {
    public enum Mode { VANILLA, ENHANCED, REPLACEMENT }
    public static final ModConfigSpec SPEC;
    private static final ModConfigSpec.EnumValue<Mode> MODE;
    private static final ModConfigSpec.BooleanValue BLOCK, SKY, DYNAMIC;
    private static final ModConfigSpec.IntValue DISTANCE, SOURCES, WORK, SUN, MOON;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> COLORS;
    private static boolean persistingWork;
    private static final LightingWorkLease WORK_LEASE = new LightingWorkLease(LightingWorkLease.DEFAULT);
    static {
        var b=new ModConfigSpec.Builder();
        MODE=b.comment("Vanilla: original terrain lightmap. Enhanced: original brightness with local source tint.",
                "Replacement: custom RGB/brightness in fully discovered terrain; vanilla fallback elsewhere.")
                .defineEnum("worldMode", Mode.ENHANCED);
        BLOCK=b.define("staticBlockColors",true); SKY=b.define("celestialColors",true); DYNAMIC=b.define("dynamicSourceColors",true);
        DISTANCE=b.defineInRange("sectionRadius",8,2,12);
        SOURCES=b.defineInRange("staticSourceBudget",256,1,1024);
        WORK=b.defineInRange("sectionUpdatesPerFrame",LightingWorkLease.DEFAULT,LightingWorkLease.MIN,LightingWorkLease.MAX);
        SUN=b.defineInRange("sunColor",0xFFF1DA,0,0xFFFFFF);
        MOON=b.defineInRange("moonColor",0xA9C4E8,0,0xFFFFFF);
        COLORS=b.comment("Optional emitter color overrides: namespace:block=RRGGBB, e.g. minecraft:torch=FFB14A")
                .defineListAllowEmpty("emitterColors",List.of(),()->"minecraft:torch=FFB14A",v->v instanceof String s && s.matches("[a-z0-9_.-]+:[a-z0-9_./-]+=[0-9A-Fa-f]{6}"));
        SPEC=b.build();
    }
    public record Settings(Mode mode,boolean block,boolean sky,boolean dynamic,int radius,int sources,int work,int sun,int moon,Map<String,Integer> colors) {
        /** Work only budgets scheduling: all visual field inputs must still match. */
        public boolean sameDiscovery(Settings other) {
            return other != null && mode == other.mode && block == other.block && sky == other.sky
                    && dynamic == other.dynamic && radius == other.radius && sources == other.sources
                    && sun == other.sun && moon == other.moon && colors.equals(other.colors);
        }
    }
    public static Mode mode() {return SPEC.isLoaded()?MODE.get():Mode.ENHANCED;}
    public static boolean blockColorsEnabled() { return !SPEC.isLoaded()||BLOCK.get(); }
    public static boolean skyColorsEnabled() { return !SPEC.isLoaded()||SKY.get(); }
    public static boolean dynamicColorsEnabled() { return !SPEC.isLoaded()||DYNAMIC.get(); }
    public static Settings settings() {
        if(!SPEC.isLoaded()) return new Settings(Mode.ENHANCED,true,true,true,8,256,effectiveWork(),0xFFF1DA,0xA9C4E8,Map.of());
        var colors=new HashMap<String,Integer>();
        for(String value:COLORS.get()) { int i=value.indexOf('='); colors.put(value.substring(0,i),Integer.parseInt(value.substring(i+1),16)); }
        return new Settings(MODE.get(),BLOCK.get(),SKY.get(),DYNAMIC.get(),DISTANCE.get(),SOURCES.get(),effectiveWork(),SUN.get(),MOON.get(),Map.copyOf(colors));
    }
    private static int manualWork() { return SPEC.isLoaded() ? WORK.get() : LightingWorkLease.DEFAULT; }
    private static synchronized int effectiveWork() {
        if (!SPEC.isLoaded()) WORK_LEASE.reset(LightingWorkLease.DEFAULT);
        else WORK_LEASE.observeManual(manualWork());
        return WORK_LEASE.effective();
    }
    public static void onLoading(ModConfigEvent.Loading event) { refreshWork(event); }
    public static void onReloading(ModConfigEvent.Reloading event) { refreshWork(event); }
    public static void onUnloading(ModConfigEvent.Unloading event) { refreshWork(event); }
    private static synchronized void refreshWork(ModConfigEvent event) {
        if(event.getConfig().getSpec() == SPEC) {
            if(event instanceof ModConfigEvent.Unloading) WORK_LEASE.reset(LightingWorkLease.DEFAULT);
            else if(!persistingWork)WORK_LEASE.observeManual(manualWork());
        }
    }

    /** V1 optional budget lease. No config file writes, source/radius or visual-field changes. */
    public static synchronized long acquireOptimizerLightingWorkV1() {
        effectiveWork();
        return WORK_LEASE.acquire(SPEC.isLoaded());
    }
    public static synchronized int optimizerLightingWorkValueV1(long token) {
        effectiveWork(); return WORK_LEASE.value(token);
    }
    public static synchronized boolean setOptimizerLightingWorkV1(long token,int value) {
        effectiveWork(); return WORK_LEASE.set(token,value);
    }
    public static synchronized boolean commitOptimizerLightingWorkV1(long token) {
        effectiveWork();int value=WORK_LEASE.value(token);if(value<1||!SPEC.isLoaded())return false;
        int previous=WORK.get();
        persistingWork=true;
        try { WORK.set(value); WORK.save(); return WORK_LEASE.commit(token); }
        catch(RuntimeException error){try{WORK.set(previous);WORK.save();}catch(RuntimeException ignored){WORK_LEASE.reset(manualWork());}return false;}
        finally { persistingWork=false; }
    }
    public static synchronized void releaseOptimizerLightingWorkV1(long token) {
        effectiveWork(); WORK_LEASE.release(token);
    }
    public static synchronized void clearOptimizerLightingWorkOnDisconnect() {
        WORK_LEASE.reset(manualWork());
    }
    public static int emitterColor(String id,Map<String,Integer> overrides) {
        Integer override=overrides.get(id); if(override!=null) return override;
        String name=id.substring(id.indexOf(':')+1);
        if(name.contains("soul_")) return 0x72D7FF;
        if(name.contains("redstone")) return 0xFF3030;
        if(name.contains("glowstone")) return 0xFFD09A;
        if(name.contains("sea_lantern")) return 0xB9FFF0;
        if(name.contains("glow_lichen") || name.contains("ochre_froglight")) return 0xE0D998;
        if(name.contains("verdant_froglight")) return 0xAAFF96;
        if(name.contains("pearlescent_froglight") || name.contains("amethyst")) return 0xE7C4FF;
        if(name.contains("portal")) return 0xC078FF;
        if(name.contains("end_rod") || name.contains("beacon")) return 0xE5F5FF;
        if(name.contains("lava") || name.contains("magma")) return 0xFF7430;
        if(name.contains("torch") || name.contains("lantern") || name.contains("fire") || name.contains("furnace") || name.contains("candle")) return 0xFFBD70;
        return 0xFFE6B8;
    }
}
