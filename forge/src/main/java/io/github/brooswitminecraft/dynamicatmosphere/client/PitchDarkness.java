package io.github.brooswitminecraft.dynamicatmosphere.client;

/**
 * Pure math for built-in pitch-black darkness. No Minecraft types, so every curve here is
 * unit-tested without a client.
 *
 * <p>The vanilla 1.21.1 lightmap never reaches black: the dimension's ambient light, the final
 * 4% lerp toward grey and the brightness (gamma) slider all lift the (block 0, sky 0) pixel,
 * which is why sealed caves and the unlit Nether read grey. Instead of replacing the lightmap,
 * this removes that per-frame floor from the pixels vanilla already computed:
 * {@code out = (in - w*floor) / (1 - w*floor)} per channel, where {@code floor} is the vanilla
 * (block 0, sky 0) pixel and {@code w} is the floor weight for the pixel's sky level. With no
 * skylight the floor is removed completely, so block light 0 becomes exactly black while every
 * block-light step stays brighter than the one below and full-bright stays full-bright. The
 * weight fades out as skylight rises, so open-sky days and nights keep their vanilla look.
 */
final class PitchDarkness {
    static final int LEVELS = 16;
    static final int LIGHTMAP_PIXELS = LEVELS * LEVELS;

    /** How much of the zero-light floor to remove for a sky-light level: 1 with no sky, 0 under open sky. */
    static float floorWeight(int skyLevel) {
        float closed = 1 - clampLevel(skyLevel) / 15f;
        return closed * closed;
    }

    /**
     * Vanilla block-light falloff ({@code f / (4 - 3f)} with no dimension ambient) times the
     * lightmap's base 1.5 block multiplier, capped at 1. Torch-adjacent light is full strength;
     * level 0 is 0.
     */
    static float blockBrightness(int blockLevel) {
        float f = clampLevel(blockLevel) / 15f;
        return Math.min(1f, 1.5f * f / (4f - 3f * f));
    }

    /**
     * Darkens a 16x16 lightmap in place. {@code pixels[sky * 16 + block]}, packed as NativeImage
     * stores them (alpha in the top byte; the other three channels are treated alike, so channel
     * order does not matter). {@code strength} 0 leaves every pixel untouched; 1 is full darkness.
     */
    static void darkenLightmap(int[] pixels, float strength) {
        if (pixels.length != LIGHTMAP_PIXELS) throw new IllegalArgumentException("lightmap must be 16x16");
        if (!(strength > 0)) return;
        float clamped = Math.min(1f, strength);
        int floor = pixels[0];
        for (int sky = 0; sky < LEVELS; sky++) {
            float weight = clamped * floorWeight(sky);
            if (weight <= 0) continue;
            for (int block = 0; block < LEVELS; block++) {
                int index = sky * LEVELS + block;
                pixels[index] = removeFloor(pixels[index], floor, weight);
            }
        }
    }

    /** Subtracts {@code weight * floor} from each colour channel and re-stretches to full range. Alpha is kept. */
    static int removeFloor(int packed, int floorPacked, float weight) {
        int out = packed & 0xFF000000;
        for (int shift = 0; shift < 24; shift += 8) {
            float value = ((packed >>> shift) & 255) / 255f;
            float floor = weight * (((floorPacked >>> shift) & 255) / 255f);
            float lifted = floor >= 1f ? 0f : Math.max(0f, value - floor) / (1f - floor);
            out |= Math.round(Math.min(1f, lifted) * 255f) << shift;
        }
        return out;
    }

    /**
     * Brightness multiplier for an atmosphere volume (or the camera's fog colour) whose sampled
     * light is {@code blockLevel}/{@code skyLevel}: 0 in pitch darkness, 1 under open sky or next
     * to a torch, following the same floor weight and block falloff as the lightmap.
     */
    static float lightFactor(int blockLevel, int skyLevel, float strength) {
        if (!(strength > 0)) return 1f;
        float weight = Math.min(1f, strength) * floorWeight(skyLevel);
        return 1f - weight * (1f - blockBrightness(blockLevel));
    }

    /** Scales a packed 0xRRGGBB colour by {@code factor} (clamped to 0..1). */
    static int scaleRgb(int rgb, float factor) {
        if (factor >= 1f) return rgb & 0xFFFFFF;
        float f = Math.max(0f, factor);
        int red = Math.round(((rgb >>> 16) & 255) * f);
        int green = Math.round(((rgb >>> 8) & 255) * f);
        int blue = Math.round((rgb & 255) * f);
        return red << 16 | green << 8 | blue;
    }

    /** Frame-rate independent approach of {@code current} toward {@code target}; {@code seconds} is the time constant. */
    static float approach(float current, float target, float elapsedSeconds, float seconds) {
        if (!(seconds > 0)) return target;
        if (!(elapsedSeconds > 0)) return current;
        float t = 1f - (float) Math.exp(-elapsedSeconds / seconds);
        return current + (target - current) * t;
    }

    /** Parses the yield list config: comma or whitespace separated, lowercased, blanks dropped. */
    static java.util.List<String> modIds(String configured) {
        if (configured == null || configured.isBlank()) return java.util.List.of();
        var ids = new java.util.ArrayList<String>();
        for (String part : configured.split("[,\\s]+")) {
            String id = part.trim().toLowerCase(java.util.Locale.ROOT);
            if (!id.isEmpty() && !ids.contains(id)) ids.add(id);
        }
        return java.util.List.copyOf(ids);
    }

    /**
     * One line of the {@code /dynamicatmosphereclient probe} report: names a material at a cell,
     * whether pitch-black darkness treats it as self-lit (left as is) or non-emissive (scaled by
     * {@link #lightFactor}), the light it saw and what is left of its colour. {@code light} is
     * packed {@code block << 4 | sky}, or negative when the chunk is not loaded.
     */
    static String describe(String material, boolean selfLit, int amount, int light, float strength) {
        String name = material + " (amount " + amount + ")";
        if (light < 0) return name + ": light not loaded, colour unchanged";
        String where = " at block " + (light >> 4) + ", sky " + (light & 15);
        if (selfLit) return name + ": self-lit, not darkened" + where;
        if (!(strength > 0)) return name + ": non-emissive, darkness off" + where + ", colour unchanged";
        float factor = lightFactor(light >> 4, light & 15, strength);
        int percent = Math.round(factor * 100f);
        return name + ": non-emissive, colour kept at " + percent + "%" + where
            + (factor <= 0f ? " (black)" : "");
    }

    private static int clampLevel(int level) {
        return Math.max(0, Math.min(15, level));
    }

    private PitchDarkness() { }
}
