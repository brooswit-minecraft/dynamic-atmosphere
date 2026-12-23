package io.github.brooswitminecraft.dynamicatmosphere;

import net.minecraft.world.level.block.state.BlockState;

/**
 * Column walk shared by the position rain check and the client rain streaks.
 * Rain starts only at the lower face of a rain-ready vapor cell and falls through
 * air alone: every block, liquids included, shelters what is below it. Liquid
 * blocks no longer start rain; their open undersides drip instead
 * ({@link UndersideDrips}).
 */
public final class RainColumn {
    private RainColumn() {}

    /** Read access to one block column. */
    public interface Column {
        BlockState stateAt(int y);

        /** True when the 16-block section holding {@code y} is known to hold only air. */
        default boolean emptySectionAt(int y) { return false; }
    }

    /** Receives one rain span, from {@code bottom} (inclusive) up to {@code top} (exclusive). */
    public interface SpanSink {
        void span(int bottom, int top);
    }

    /** Marks the heights where a rain-ready vapor cell's lower face sits. */
    public interface CloudBases {
        boolean at(int y);
    }

    /**
     * Whether rain reaches the air at {@code y}. {@code readyCloudAbove} says a
     * rain-ready vapor cell's lower face sits at or below {@code top}; the walk
     * then checks every block between {@code y} and {@code top} is air.
     */
    public static boolean reaches(Column column, int y, int top, boolean readyCloudAbove) {
        if (!readyCloudAbove) return false;
        if (!column.stateAt(y).isAir()) return false;
        for (int at = y + 1; at <= top; at++) {
            if (column.emptySectionAt(at)) {
                at |= 15;
                continue;
            }
            if (!column.stateAt(at).isAir()) return false;
        }
        return true;
    }

    /**
     * Emits the rain spans of one column between {@code low} and {@code top}, walking
     * down. {@code wetAtTop} says rain already falls into the air at {@code top}.
     */
    public static void spans(Column column, CloudBases clouds, int low, int top, boolean wetAtTop, SpanSink sink) {
        boolean wet = wetAtTop;
        int ceiling = top + 1;
        for (int y = top; y >= low; y--) {
            if (column.stateAt(y).isAir()) {
                if (!wet && clouds.at(y)) {
                    wet = true;
                    ceiling = y;
                }
                continue;
            }
            if (wet && ceiling > y + 1) sink.span(y + 1, ceiling);
            wet = false;
            ceiling = y;
        }
        if (wet && ceiling > low) sink.span(low, ceiling);
    }
}
