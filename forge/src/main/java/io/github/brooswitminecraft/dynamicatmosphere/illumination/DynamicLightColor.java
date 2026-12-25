package io.github.brooswitminecraft.dynamicatmosphere.illumination;

/** Packed linear RGB contribution; 255 means a full-strength channel at block light 15. */
public final class DynamicLightColor {
    public static final int WHITE=0xffffff;
    public static int max(int a,int b) {
        return Math.max((a>>16)&255,(b>>16)&255)<<16 | Math.max((a>>8)&255,(b>>8)&255)<<8 | Math.max(a&255,b&255);
    }
    public static int atLight(int tint,int light) {
        int b=Math.max(0,Math.min(15,light));
        return (((tint>>16)&255)*b/15)<<16 | (((tint>>8)&255)*b/15)<<8 | (tint&255)*b/15;
    }
    /** Both hands occupy the same block. Preserve maximum channel contributions, normalized to the brighter item's level. */
    public static int combinedTint(int tintA,int lightA,int tintB,int lightB) {
        int level=Math.max(lightA,lightB);
        if(level==0)return WHITE;
        if(lightB==0)return tintA;if(lightA==0)return tintB;
        int red=Math.max(((tintA>>16)&255)*lightA,((tintB>>16)&255)*lightB)/level;
        int green=Math.max(((tintA>>8)&255)*lightA,((tintB>>8)&255)*lightB)/level;
        int blue=Math.max((tintA&255)*lightA,(tintB&255)*lightB)/level;
        return red<<16 | green<<8 | blue;
    }
    private DynamicLightColor() {}
}
