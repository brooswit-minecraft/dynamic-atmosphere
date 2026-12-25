package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** The dye color of an ore block, from the same tags the essence rules use. Items never count. */
public final class OreEssences {
    /** One glint in this many vanilla animate-tick visits to an ore. */
    public static final int GLINT_ODDS = 16;
    private static final Map<DyeColor, TagKey<Block>> TAGS = new EnumMap<>(DyeColor.class);

    static {
        for (var color : DyeColor.values()) TAGS.put(color, TagKey.create(Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath("dynamicatmosphere", "essence_ores/" + color.getName())));
    }

    private OreEssences() {}

    static TagKey<Block> tag(DyeColor color) { return TAGS.get(color); }

    /** A dye color whose ore tag holds this block, or null when it is no ore. */
    public static DyeColor color(BlockState state, RandomSource random) { return color(state::is, random); }

    /** An ore in several color tags gives off each of those essences, so each color is as likely here. */
    static DyeColor color(Predicate<TagKey<Block>> tagged, RandomSource random) {
        DyeColor picked = null;
        int found = 0;
        for (var entry : TAGS.entrySet())
            if (tagged.test(entry.getValue()) && random.nextInt(++found) == 0) picked = entry.getKey();
        return picked;
    }

    /** The glint's red, green or blue from 0 to 1. Dark dyes are lifted so that a glint still shows. */
    public static float channel(DyeColor color, int shift) {
        return Math.max(0.3f, (color.getTextureDiffuseColor() >> shift & 255) / 255f);
    }
}
