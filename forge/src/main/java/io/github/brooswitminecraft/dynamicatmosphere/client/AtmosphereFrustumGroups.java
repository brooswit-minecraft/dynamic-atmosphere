package io.github.brooswitminecraft.dynamicatmosphere.client;

import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Nested bounding boxes over consecutive runs of an already ordered volume list. Hierarchy
 * selection is depth first, so neighbours in the list are neighbours in the world.
 *
 * <p>A run is skipped only when the box enclosing all of it fails the frustum test. The vanilla
 * test compares, per plane, the box corner furthest along the plane normal; every step of that
 * arithmetic is monotone, rounding included, so a box can never pass where its enclosing box
 * fails. A run that is not skipped promises nothing: the caller still tests each volume. The
 * surviving volumes are therefore the same ones, in the same order, as a flat scan.
 */
final class AtmosphereFrustumGroups {
    static final int RUN_BITS = 3;
    /** Leaves every volume to the caller's own test. Used while a preview list is still growing. */
    static final AtmosphereFrustumGroups FLAT = new AtmosphereFrustumGroups(new AABB[0][], 0);

    /** levels[0] encloses runs of 8 volumes, levels[1] runs of 8 such runs, and so on. */
    private final AABB[][] levels;
    private final int size;

    private AtmosphereFrustumGroups(AABB[][] levels, int size) {
        this.levels = levels;
        this.size = size;
    }

    /**
     * First index at or after {@code index} that is not inside a rejected run. Call with ascending
     * indices: a run is tested once, when the walk reaches its first volume.
     */
    int next(int index, Predicate<AABB> visible) {
        while (index < size) {
            int skipTo = index;
            for (int level = Math.min(levels.length, Integer.numberOfTrailingZeros(index) / RUN_BITS) - 1;
                 level >= 0; level--) {
                int shift = RUN_BITS * (level + 1);
                if (!visible.test(levels[level][index >> shift])) {
                    skipTo = Math.min(size, index + (1 << shift));
                    break;
                }
            }
            if (skipTo == index) return index;
            index = skipTo;
        }
        return index;
    }

    /** Collects runs while selection appends volumes, so publishing adds no walk over the list. */
    static final class Builder {
        private final List<AABB> runs = new ArrayList<>();
        private double minX, minY, minZ, maxX, maxY, maxZ;
        private int size;

        void add(AtmosphereLodHierarchy.Volume volume) {
            double x = volume.blockX(), y = volume.blockY(), z = volume.blockZ();
            int edge = volume.size();
            if ((size & (1 << RUN_BITS) - 1) == 0) {
                closeRun();
                minX = x;
                minY = y;
                minZ = z;
                maxX = x + edge;
                maxY = y + edge;
                maxZ = z + edge;
            } else {
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                minZ = Math.min(minZ, z);
                maxX = Math.max(maxX, x + edge);
                maxY = Math.max(maxY, y + edge);
                maxZ = Math.max(maxZ, z + edge);
            }
            size++;
        }

        private void closeRun() {
            if (size > 0) runs.add(new AABB(minX, minY, minZ, maxX, maxY, maxZ));
        }

        AtmosphereFrustumGroups build() {
            if (size == 0) return FLAT;
            closeRun();
            var levels = new ArrayList<AABB[]>();
            AABB[] level = runs.toArray(AABB[]::new);
            levels.add(level);
            while (level.length > 1) {
                var parents = new AABB[(level.length + (1 << RUN_BITS) - 1) >> RUN_BITS];
                for (int i = 0; i < level.length; i++) {
                    int parent = i >> RUN_BITS;
                    parents[parent] = parents[parent] == null ? level[i] : parents[parent].minmax(level[i]);
                }
                levels.add(level = parents);
            }
            return new AtmosphereFrustumGroups(levels.toArray(AABB[][]::new), size);
        }
    }
}
