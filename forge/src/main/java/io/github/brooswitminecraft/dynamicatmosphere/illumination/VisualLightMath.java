package io.github.brooswitminecraft.dynamicatmosphere.illumination;

/** Pure client presentation math: deterministic irregular flame brightness and RGB interpolation. */
public final class VisualLightMath {
    private VisualLightMath() {}
    public static boolean flame(String id) {
        String name=id.substring(id.indexOf(':')+1);
        return !name.contains("redstone")&&(name.contains("torch")||name.contains("lantern")&&!name.contains("sea_lantern")||name.contains("candle")||name.contains("campfire")||name.equals("fire")||name.equals("soul_fire")||name.contains("jack_o_lantern"));
    }
    public static double flicker(int mode,long seed,double ticks) {
        if(mode==0)return 1;
        double slow=noise(seed,ticks/7),fast=noise(seed^0xd6e8feb86659fd93L,ticks/2.3);
        return mode==1?.94+.04*slow+.02*fast:.78+.14*slow+.08*fast;
    }
    private static double noise(long seed,double time) {
        long t=(long)Math.floor(time);double f=time-t;f=f*f*(3-2*f);
        return random(seed,t)*(1-f)+random(seed,t+1)*f;
    }
    private static double random(long seed,long t) {
        long n=seed+t*0x9e3779b97f4a7c15L;n=(n^(n>>>30))*0xbf58476d1ce4e5b9L;n=(n^(n>>>27))*0x94d049bb133111ebL;
        return ((n^(n>>>31))>>>11)*0x1.0p-53;
    }
    public static int lerp(int a,int b,double fraction) {
        return (int)Math.round(a+(b-a)*Math.max(0,Math.min(1,fraction)));
    }
    public static int mix(int a,int b,double fraction) {
        return lerp(a>>16&255,b>>16&255,fraction)<<16 | lerp(a>>8&255,b>>8&255,fraction)<<8 | lerp(a&255,b&255,fraction);
    }
    /** Only the moving contribution may develop a hue in native terrain mode. Native light is neutral and remains dominant when brighter. */
    public static int nativeBlend(int movingRgb,int nativeBrightness) {
        return DynamicLightColor.max(movingRgb,DynamicLightColor.atLight(DynamicLightColor.WHITE,nativeBrightness));
    }
    public static int scale(int rgb,double fraction) {return mix(0,rgb,fraction);}
}
