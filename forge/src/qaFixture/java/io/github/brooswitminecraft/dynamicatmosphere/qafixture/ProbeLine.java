package io.github.brooswitminecraft.dynamicatmosphere.qafixture;

/** The text of one line of the client probe report. */
public final class ProbeLine {
    /** The share of colour kept at a light level, as the mod computes it. */
    public interface LightFactor {
        float at(int blockLevel, int skyLevel, float strength);
    }

    /**
     * Names a material at a cell, whether pitch-black darkness treats it as self-lit (left as is)
     * or non-emissive (scaled by the light), the light it saw and what is left of its colour.
     * {@code light} is packed {@code block << 4 | sky}, or negative when the chunk is not loaded.
     */
    public static String describe(String material, boolean selfLit, int amount, int light, float strength,
                                  LightFactor lightFactor) {
        String name = material + " (amount " + amount + ")";
        if (light < 0) return name + ": light not loaded, colour unchanged";
        String where = " at block " + (light >> 4) + ", sky " + (light & 15);
        if (selfLit) return name + ": self-lit, not darkened" + where;
        if (!(strength > 0)) return name + ": non-emissive, darkness off" + where + ", colour unchanged";
        float factor = lightFactor.at(light >> 4, light & 15, strength);
        return name + ": non-emissive, colour kept at " + Math.round(factor * 100f) + "%" + where
            + (factor <= 0f ? " (black)" : "");
    }

    private ProbeLine() { }
}
