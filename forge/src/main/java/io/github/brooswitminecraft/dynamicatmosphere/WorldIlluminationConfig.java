package io.github.brooswitminecraft.dynamicatmosphere;

import net.neoforged.neoforge.common.ModConfigSpec;
import java.util.*;

/** Separate visual-only client settings; no server light-engine changes. */
public final class WorldIlluminationConfig {
    public enum Mode { VANILLA, ENHANCED, REPLACEMENT }
    public static final ModConfigSpec SPEC;
    private static final ModConfigSpec.EnumValue<Mode> MODE;
    private static final ModConfigSpec.BooleanValue BLOCK, SKY, DYNAMIC;
    private static final ModConfigSpec.IntValue DISTANCE, SOURCES, WORK, SUN, MOON;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> COLORS;
    static {
        var b=new ModConfigSpec.Builder();
        MODE=b.comment("Vanilla: original terrain lightmap. Enhanced: original brightness with local source tint.",
                "Replacement: custom RGB/brightness in fully discovered terrain; vanilla fallback elsewhere.")
                .defineEnum("worldMode", Mode.ENHANCED);
        BLOCK=b.define("staticBlockColors",true); SKY=b.define("celestialColors",true); DYNAMIC=b.define("dynamicSourceColors",true);
        DISTANCE=b.defineInRange("sectionRadius",8,2,12);
        SOURCES=b.defineInRange("staticSourceBudget",256,1,1024);
        WORK=b.defineInRange("sectionUpdatesPerFrame",16,1,32);
        SUN=b.defineInRange("sunColor",0xFFF1DA,0,0xFFFFFF);
        MOON=b.defineInRange("moonColor",0xA9C4E8,0,0xFFFFFF);
        COLORS=b.comment("Optional emitter color overrides: namespace:block=RRGGBB, e.g. minecraft:torch=FFB14A")
                .defineListAllowEmpty("emitterColors",List.of(),()->"minecraft:torch=FFB14A",v->v instanceof String s && s.matches("[a-z0-9_.-]+:[a-z0-9_./-]+=[0-9A-Fa-f]{6}"));
        SPEC=b.build();
    }
    public record Settings(Mode mode,boolean block,boolean sky,boolean dynamic,int radius,int sources,int work,int sun,int moon,Map<String,Integer> colors) {}
    public static Mode mode() {return SPEC.isLoaded()?MODE.get():Mode.ENHANCED;}
    public static boolean blockColorsEnabled() { return !SPEC.isLoaded()||BLOCK.get(); }
    public static boolean skyColorsEnabled() { return !SPEC.isLoaded()||SKY.get(); }
    public static boolean dynamicColorsEnabled() { return !SPEC.isLoaded()||DYNAMIC.get(); }
    public static Settings settings() {
        if(!SPEC.isLoaded()) return new Settings(Mode.ENHANCED,true,true,true,8,256,16,0xFFF1DA,0xA9C4E8,Map.of());
        var colors=new HashMap<String,Integer>();
        for(String value:COLORS.get()) { int i=value.indexOf('='); colors.put(value.substring(0,i),Integer.parseInt(value.substring(i+1),16)); }
        return new Settings(MODE.get(),BLOCK.get(),SKY.get(),DYNAMIC.get(),DISTANCE.get(),SOURCES.get(),WORK.get(),SUN.get(),MOON.get(),Map.copyOf(colors));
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
