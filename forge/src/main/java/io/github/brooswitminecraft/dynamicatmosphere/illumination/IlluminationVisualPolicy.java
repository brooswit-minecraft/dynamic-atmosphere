package io.github.brooswitminecraft.dynamicatmosphere.illumination;

/** Client scheduling policy, independent of server gameplay. */
public final class IlluminationVisualPolicy {
    public static boolean updateDue(long tick,int interval) {return Math.floorMod(tick,interval)==0;}
    public static boolean mayBuild(long tick,int interval,int distance,int range,boolean throttle) {
        return !throttle || distance<=range/2 || updateDue(tick,interval*2);
    }
    private IlluminationVisualPolicy() {}
}
