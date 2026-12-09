package io.github.brooswitminecraft.dynamicatmosphere.client;

final class VaporShadeColor {
    static int apply(int rgb, double probability) {
        double brightness = 1-Math.clamp(2*probability,0,.75);
        int red = (int)Math.round(((rgb >>> 16) & 255)*brightness);
        int green = (int)Math.round(((rgb >>> 8) & 255)*brightness);
        int blue = (int)Math.round((rgb & 255)*brightness);
        return red << 16 | green << 8 | blue;
    }

    private VaporShadeColor() {}
}
