package io.github.brooswitminecraft.dynamicatmosphere.client;

/** Material/light interaction for colored fog. Incident channels are intensity-weighted, not raw emitter colors. */
final class FogLightColor {
    static int apply(int material,int incident,boolean absorption) {
        int peak=Math.max((incident>>16)&255,Math.max((incident>>8)&255,incident&255));
        if(peak==0)return material;
        int red=(material>>16)&255,green=(material>>8)&255,blue=material&255;
        int mr=Math.max(red,Math.max(green,blue));
        int result=0;
        for(int shift=0;shift<24;shift+=8) {
            int channel=(material>>shift)&255, light=(incident>>shift)&255;
            // White/neutral illumination preserves material color in either mode.
            // Under scattering, blend toward the source hue rather than darkening it through material pigment.
            float chroma=(peak-Math.min((incident>>16)&255,Math.min((incident>>8)&255,incident&255)))/(float)peak;
            float target=absorption ? channel*light/(float)peak : channel+(mr*light/(float)peak-channel)*chroma;
            int mixed=Math.round(channel+(target-channel)*peak/255f);
            result|=Math.max(0,Math.min(255,mixed))<<shift;
        }
        return result;
    }
    private FogLightColor() {}
}
