package io.github.brooswitminecraft.dynamicatmosphere.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PitchDarknessTest {
    /** A vanilla-shaped lightmap: grey floor lifted by gamma/ambient, warm block light, cool skylight. */
    private static int[] vanillaLikeLightmap(float floor) {
        int[] pixels = new int[PitchDarkness.LIGHTMAP_PIXELS];
        for (int sky = 0; sky < 16; sky++) {
            for (int block = 0; block < 16; block++) {
                float b = PitchDarkness.blockBrightness(block);
                float s = sky / 15f;
                float red = floor + (1 - floor) * Math.max(b, s * .8f);
                float green = floor + (1 - floor) * Math.max(b * .9f, s * .8f);
                float blue = floor + (1 - floor) * Math.max(b * .7f, s);
                pixels[sky * 16 + block] = pack(red, green, blue);
            }
        }
        return pixels;
    }

    private static int pack(float red, float green, float blue) {
        // NativeImage ABGR: red in the low byte.
        return 0xFF000000 | channel(blue) << 16 | channel(green) << 8 | channel(red);
    }

    private static int channel(float value) {
        return Math.round(Math.min(1, Math.max(0, value)) * 255);
    }

    private static int red(int packed) { return packed & 255; }
    private static int green(int packed) { return (packed >>> 8) & 255; }
    private static int blue(int packed) { return (packed >>> 16) & 255; }

    @Test
    void noLightAndNoSkyBecomesExactlyBlackWithAlphaKept() {
        for (float floor : new float[] {0.06f, 0.15f, 0.45f}) {
            int[] pixels = vanillaLikeLightmap(floor);
            PitchDarkness.darkenLightmap(pixels, 1);
            assertEquals(0xFF000000, pixels[0], "floor " + floor);
        }
    }

    @Test
    void fullBlockLightAndOpenSkyStayAsVanillaDrewThem() {
        int[] vanilla = vanillaLikeLightmap(0.06f);
        int[] pixels = vanilla.clone();
        PitchDarkness.darkenLightmap(pixels, 1);
        // Torch-adjacent light stays full bright: the saturated channel is untouched and the
        // others move by only the few units of the removed grey floor.
        assertEquals(255, red(pixels[15]));
        assertTrue(green(vanilla[15]) - green(pixels[15]) <= 5 && blue(vanilla[15]) - blue(pixels[15]) <= 5);
        // The whole open-sky row is untouched, so days and nights outdoors look vanilla.
        for (int block = 0; block < 16; block++) assertEquals(vanilla[15 * 16 + block], pixels[15 * 16 + block]);
    }

    @Test
    void lightGradientsStayStrictlyOrdered() {
        int[] pixels = vanillaLikeLightmap(0.06f);
        PitchDarkness.darkenLightmap(pixels, 1);
        for (int sky = 0; sky < 16; sky++) {
            for (int block = 1; block < 16; block++) {
                int lower = pixels[sky * 16 + block - 1], upper = pixels[sky * 16 + block];
                assertTrue(red(upper) >= red(lower) && green(upper) >= green(lower) && blue(upper) >= blue(lower),
                    "block step " + block + " at sky " + sky);
            }
        }
        for (int block = 0; block < 16; block++) {
            for (int sky = 1; sky < 16; sky++) {
                int lower = pixels[(sky - 1) * 16 + block], upper = pixels[sky * 16 + block];
                assertTrue(red(upper) >= red(lower) && green(upper) >= green(lower) && blue(upper) >= blue(lower),
                    "sky step " + sky + " at block " + block);
            }
        }
        // Every lit block level in a sealed cave is still visible.
        for (int block = 1; block < 16; block++) assertTrue(red(pixels[block]) > 0, "block " + block);
    }

    @Test
    void zeroStrengthLeavesTheVanillaLightmapUntouched() {
        int[] vanilla = vanillaLikeLightmap(0.06f);
        int[] pixels = vanilla.clone();
        PitchDarkness.darkenLightmap(pixels, 0);
        assertArrayEquals(vanilla, pixels);
        PitchDarkness.darkenLightmap(pixels, Float.NaN);
        assertArrayEquals(vanilla, pixels);
    }

    @Test
    void nightVisionStrengthKeepsPartOfTheFloor() {
        int[] pixels = vanillaLikeLightmap(0.4f);
        PitchDarkness.darkenLightmap(pixels, 0.5f);
        assertTrue(red(pixels[0]) > 0, "half strength must not reach black");
        assertTrue(red(pixels[0]) < channel(0.4f), "half strength still darkens");
    }

    @Test
    void floorWeightFadesFromSealedToOpenSky() {
        assertEquals(1f, PitchDarkness.floorWeight(0));
        assertEquals(0f, PitchDarkness.floorWeight(15));
        assertEquals(1f, PitchDarkness.floorWeight(-3));
        for (int sky = 1; sky < 16; sky++) {
            assertTrue(PitchDarkness.floorWeight(sky) < PitchDarkness.floorWeight(sky - 1));
        }
    }

    @Test
    void volumeLightFactorIsBlackOnlyInPitchDarkness() {
        assertEquals(0f, PitchDarkness.lightFactor(0, 0, 1));
        assertEquals(1f, PitchDarkness.lightFactor(15, 0, 1));
        assertEquals(1f, PitchDarkness.lightFactor(14, 0, 1), 1e-6);
        assertEquals(1f, PitchDarkness.lightFactor(0, 15, 1));
        assertEquals(1f, PitchDarkness.lightFactor(0, 0, 0));
        assertEquals(0.5f, PitchDarkness.lightFactor(0, 0, 0.5f), 1e-6);
        // Vapor a few blocks from a torch stays clearly lit.
        assertTrue(PitchDarkness.lightFactor(11, 0, 1) > 0.5f);
        for (int block = 1; block < 14; block++) {
            assertTrue(PitchDarkness.lightFactor(block, 0, 1) > PitchDarkness.lightFactor(block - 1, 0, 1));
        }
    }

    @Test
    void scaleRgbDarkensEachChannel() {
        assertEquals(0x000000, PitchDarkness.scaleRgb(0xC86432, 0));
        assertEquals(0x643219, PitchDarkness.scaleRgb(0xC86432, .5f));
        assertEquals(0xC86432, PitchDarkness.scaleRgb(0xC86432, 1));
        assertEquals(0xC86432, PitchDarkness.scaleRgb(0xFFC86432, 2));
        assertEquals(0x000000, PitchDarkness.scaleRgb(0xC86432, -1));
    }

    @Test
    void yieldListIsParsedLeniently() {
        assertEquals(List.of("darkaroundme", "dark", "true_darkness"),
            PitchDarkness.modIds(" DarkAroundMe, dark  true_darkness,,dark "));
        assertEquals(List.of(), PitchDarkness.modIds(""));
        assertEquals(List.of(), PitchDarkness.modIds(null));
    }

    @Test
    void fogFadeApproachesTargetIndependentOfFrameRate() {
        float slow = PitchDarkness.approach(1, 0, 0.35f, 0.35f);
        float fast = 1;
        for (int i = 0; i < 10; i++) fast = PitchDarkness.approach(fast, 0, 0.035f, 0.35f);
        assertEquals(slow, fast, 1e-4);
        assertEquals(1f, PitchDarkness.approach(1, 0, 0, 0.35f));
        assertEquals(0f, PitchDarkness.approach(1, 0, 0.1f, 0));
    }

    @Test
    void onlyGlowGasIsSelfLitSoVaporAndEveryOtherMaterialIsDarkened() {
        for (var material : AtmosphereRenderMaterial.values()) {
            assertEquals(material == AtmosphereRenderMaterial.GLOW_GAS, material.selfLit(), material.name());
        }
        var dataDriven = new AtmosphereRenderMaterial("example:spore_cloud", 2, 0x55AA55, 1);
        assertFalse(dataDriven.selfLit(), "data-driven materials are non-emissive");
    }

    @Test
    void probeLinesTellNonEmissiveVaporFromSelfLitGlowGas() {
        int pitchBlack = 0;
        String vapor = PitchDarkness.describe("VAPOR", false, 120, pitchBlack, 1f);
        assertTrue(vapor.contains("non-emissive"), vapor);
        assertTrue(vapor.contains("0%") && vapor.endsWith("(black)"), vapor);
        String glow = PitchDarkness.describe("GLOW_GAS", true, 40, pitchBlack, 1f);
        assertTrue(glow.contains("self-lit, not darkened"), glow);
        assertFalse(glow.contains("(black)"), glow);
        String faintSky = PitchDarkness.describe("VAPOR", false, 120, 2, 1f);
        assertTrue(faintSky.contains("sky 2") && !faintSky.contains("(black)"), faintSky);
        String torch = PitchDarkness.describe("VAPOR", false, 120, 14 << 4, 1f);
        assertTrue(torch.contains("100%"), torch);
        assertTrue(PitchDarkness.describe("VAPOR", false, 120, pitchBlack, 0f).contains("darkness off"));
        assertTrue(PitchDarkness.describe("VAPOR", false, 120, -1, 1f).contains("not loaded"));
    }
}
