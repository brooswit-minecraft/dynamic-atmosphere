package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGridLayout;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;

import java.util.ArrayList;
import java.util.List;

/** Camera-facing slices clipped to fixed world cells, including when the camera is inside. */
public final class AtmosphereVolumeGeometry {
    public static final int CELL_SIZE = AtmosphereGridLayout.CELL_SIZE;
    public static final double SLICE_SPACING = CELL_SIZE / 4.0;
    private static final int[][] EDGES = {
        {0, 1}, {2, 3}, {4, 5}, {6, 7}, {0, 2}, {1, 3},
        {4, 6}, {5, 7}, {0, 4}, {1, 5}, {2, 6}, {3, 7}
    };
    /** Reach-clip prism side count; see {@link #clipToReach}. */
    private static final int REACH_CLIP_PLANE_COUNT = 32;
    // MINECRAFT-432: these 32 directions depend only on the fixed plane count, never on any
    // per-call input (camera, reach, slice), so they are computed exactly once (class init)
    // instead of recomputing cos/sin for every clipped cell every frame.
    private static final double[] REACH_CLIP_NORMAL_X = new double[REACH_CLIP_PLANE_COUNT];
    private static final double[] REACH_CLIP_NORMAL_Z = new double[REACH_CLIP_PLANE_COUNT];
    static {
        for (int edge = 0; edge < REACH_CLIP_PLANE_COUNT; edge++) {
            double angle = (edge + 0.5) * Math.PI / (REACH_CLIP_PLANE_COUNT / 2);
            REACH_CLIP_NORMAL_X[edge] = Math.cos(angle);
            REACH_CLIP_NORMAL_Z[edge] = Math.sin(angle);
        }
    }

    public record Point(double x, double y, double z) {
        Point add(Point p) { return new Point(x + p.x, y + p.y, z + p.z); }
        Point subtract(Point p) { return new Point(x - p.x, y - p.y, z - p.z); }
        Point scale(double n) { return new Point(x * n, y * n, z * n); }
        double dot(Point p) { return x * p.x + y * p.y + z * p.z; }
        Point cross(Point p) { return new Point(y * p.z - z * p.y, z * p.x - x * p.z, x * p.y - y * p.x); }
        Point normalized() { return scale(1 / Math.sqrt(dot(this))); }
    }

    /**
     * MINECRAFT-432: a camera-facing basis (normalized look direction, plus the right/up pair
     * derived from it), computed once per frame by the renderer and threaded into every
     * volume's geometry generation -- {@code boxSlices} previously renormalized the same look
     * vector and rebuilt the same right/up cross products for every single visible volume, even
     * though all three depend only on the frame's camera orientation, never on which volume is
     * being generated.
     */
    public record Basis(Point forward, Point right, Point up) {
        public static Basis of(Point look) {
            Point forward = look.normalized();
            Point right = forward.cross(Math.abs(forward.y()) < 0.9 ? new Point(0, 1, 0) : new Point(1, 0, 0))
                .normalized();
            Point up = right.cross(forward);
            return new Basis(forward, right, up);
        }
    }

    public record Slice(double depth, float alpha, List<Point> vertices) { }

    /** Final-alpha hook applied at slice-generation time; see {@link #lodSlices} overloads. */
    @FunctionalInterface
    interface AlphaAdjust {
        float apply(float rawAlpha);
    }

    /** Pure, nonnegative, nondecreasing opacity transform used by the renderer. */
    @FunctionalInterface
    interface MonotoneAlphaAdjust extends AlphaAdjust { }

    private static final AlphaAdjust IDENTITY_ALPHA_ADJUST = rawAlpha -> rawAlpha;

    /**
     * Clip boundary-crossing slices to an inscribed reach CYLINDER (bounded horizontal
     * X/Z radius, unbounded Y); no fallback can draw past reach. Slice vertices are
     * camera-relative world axes (translation only, no rotation), so a vertex's own
     * x/z components already are its horizontal offset from the camera — the clip
     * planes are vertical half-planes in world X/Z and need no view-direction basis,
     * unlike the sphere this replaced.
     */
    static List<Slice> clipToReach(List<Slice> slices, double reach) {
        double reachSquared = reach * reach;
        var result = new ArrayList<Slice>(slices.size());
        for (Slice slice : slices) {
            if (slice.vertices().stream().allMatch(p -> horizontalDistanceSquared(p) <= reachSquared)) {
                result.add(slice);
                continue;
            }
            // An inscribed 32-sided prism is conservative and only needed at the outer boundary.
            double limit = reach * Math.cos(Math.PI / 32);
            List<Point> polygon = slice.vertices();
            for (int edge = 0; edge < REACH_CLIP_PLANE_COUNT && polygon.size() >= 3; edge++) {
                double nx = REACH_CLIP_NORMAL_X[edge], nz = REACH_CLIP_NORMAL_Z[edge];
                var clipped = new ArrayList<Point>();
                Point previous = polygon.getLast();
                double previousGap = previous.x() * nx + previous.z() * nz - limit;
                for (Point point : polygon) {
                    double gap = point.x() * nx + point.z() * nz - limit;
                    if ((gap <= 0) != (previousGap <= 0)) {
                        clipped.add(previous.add(point.subtract(previous).scale(previousGap / (previousGap - gap))));
                    }
                    if (gap <= 0) clipped.add(point);
                    previous = point;
                    previousGap = gap;
                }
                polygon = clipped;
            }
            if (polygon.size() >= 3) result.add(new Slice(slice.depth(), slice.alpha(), List.copyOf(polygon)));
        }
        return result;
    }

    private static double horizontalDistanceSquared(Point p) { return p.x() * p.x() + p.z() * p.z(); }

    /**
     * Continuous 1..0 fade factor: full opacity at/below fadeStart, linearly falling
     * to fully transparent at/beyond maxDistance. Checking the maxDistance cutoff
     * before the fadeStart one means a degenerate band (fadeStart >= maxDistance)
     * still resolves to a hard cutoff rather than dividing by zero.
     */
    static float fadeMultiplier(double distance, double fadeStart, double maxDistance) {
        if (distance >= maxDistance) return 0;
        if (distance <= fadeStart) return 1;
        return (float) (1 - (distance - fadeStart) / (maxDistance - fadeStart));
    }

    public static float sliceAlpha(float amount, double thickness) {
        return sliceAlpha(amount, thickness, CELL_SIZE);
    }

    static float sliceAlpha(float amount, double thickness, int baseCellSize) {
        return sliceAlpha(amount, thickness, baseCellSize, 1);
    }

    static float sliceAlpha(float amount, double thickness, int baseCellSize, double opticalDensityMultiplier) {
        return (float) -Math.expm1(-0.6 * Math.clamp(amount, 0, 1000) / 1000.0
            * opticalDensityMultiplier * thickness / baseCellSize);
    }

    public static List<Slice> slices(AtmosphereClientCache.Cell cell, float amount, Point camera, Point look) {
        return boxSlices((double) cell.x() * CELL_SIZE, (double) cell.y() * CELL_SIZE, (double) cell.z() * CELL_SIZE,
            CELL_SIZE, CELL_SIZE / (double) DynamicAtmosphereClientConfig.snapshot().slicesPerBaseCell(),
            amount, camera, Basis.of(look), CELL_SIZE, 1, IDENTITY_ALPHA_ADJUST);
    }

    public static List<Slice> coarseSlices(int sectionX, int sectionY, int sectionZ, float amount, Point camera,
                                           Point look) {
        // MINECRAFT-432: baseCellSize is CELL_SIZE here, NOT the 16-block box size/spacing above
        // -- preserving the pre-existing (if asymmetric) behavior the old nested-overload chain
        // produced: the removed `boxSlices(x,y,z,size,spacing,amount,camera,look)` 8-arg overload
        // this called always forwarded CELL_SIZE as baseCellSize regardless of box size, for both
        // this method and slices() alike. Passing 16 here instead would quarter the computed
        // optical depth (sliceAlpha's thickness/baseCellSize term) for identical amount/thickness
        // inputs -- caught in review, since lodSlices (the actual production volume path) never
        // went through this method and so could not have surfaced the regression itself.
        return boxSlices((double) sectionX * 16, (double) sectionY * 16, (double) sectionZ * 16,
            16, 16, amount, camera, Basis.of(look), CELL_SIZE, 1, IDENTITY_ALPHA_ADJUST);
    }

    static List<Slice> lodSlices(AtmosphereLodHierarchy.Volume volume, float amount, Point camera, Point look) {
        return lodSlices(volume, amount, camera, look, 1);
    }

    static List<Slice> lodSlices(AtmosphereLodHierarchy.Volume volume, float amount, Point camera, Point look,
                                 double opticalDensityMultiplier) {
        return lodSlices(volume, amount, camera, Basis.of(look), opticalDensityMultiplier,
            DynamicAtmosphereClientConfig.snapshot().slicesPerBaseCell(), IDENTITY_ALPHA_ADJUST);
    }

    /**
     * MINECRAFT-432: the per-frame hot path. Takes a basis already computed once for the whole
     * frame (see {@link Basis#of}), an explicit {@code slicesPerBaseCell} already read once from
     * this frame's config snapshot, and an {@link AlphaAdjust} hook that folds each slice's final
     * opacity/fade adjustment into slice generation itself -- the caller no longer needs to copy
     * the returned list a second time just to rewrite every slice's alpha.
     */
    static List<Slice> lodSlices(AtmosphereLodHierarchy.Volume volume, float amount, Point camera, Basis basis,
                                 double opticalDensityMultiplier, int slicesPerBaseCell, AlphaAdjust alphaAdjust) {
        int size = volume.size();
        return boxSlices(volume.blockX(), volume.blockY(), volume.blockZ(), size,
            volume.baseCellSize / (double) slicesPerBaseCell, amount, camera, basis, volume.baseCellSize,
            opticalDensityMultiplier, alphaAdjust);
    }

    private static List<Slice> boxSlices(double x, double y, double z, int size, double spacing,
                                         float amount, Point camera, Basis basis, int baseCellSize,
                                         double opticalDensityMultiplier, AlphaAdjust alphaAdjust) {
        if (amount <= 0) return List.of();
        BoxScratch scratch = BOX_SCRATCH.get();
        if (scratch.inUse) scratch = new BoxScratch(); // An alpha hook may request nested geometry.
        scratch.inUse = true;
        try {
            return scratch.build(x, y, z, size, spacing, amount, camera, basis, baseCellSize,
                opticalDensityMultiplier, alphaAdjust, null, Double.POSITIVE_INFINITY);
        } finally {
            scratch.inUse = false;
        }
    }

    static void appendSlices(AtmosphereLodHierarchy.Volume volume, float amount, Point camera, Basis basis,
                             double density, int slicesPerCell, AlphaAdjust adjust, double reach,
                             AtmosphereSliceBuffer buffer) {
        if (amount <= 0) return;
        BoxScratch scratch = BOX_SCRATCH.get();
        if (scratch.inUse) scratch = new BoxScratch();
        scratch.inUse = true;
        try {
            scratch.build(volume.blockX(), volume.blockY(), volume.blockZ(), volume.size(),
                volume.baseCellSize / (double) slicesPerCell, amount, camera, basis, volume.baseCellSize,
                density, adjust, buffer, reach);
        } finally {
            scratch.inUse = false;
        }
    }

    // For each cut face, connect its entering edge to its exiting edge. Outward face
    // winding makes the resulting cut polygon face the camera. Masks with an ambiguous
    // face cannot arise from a strict plane cut of a convex cube.
    private static final int[][] CUT_EDGES = cutEdges();

    private static int[][] cutEdges() {
        int[][] faces = {{0,2,3,1}, {4,5,7,6}, {0,4,6,2}, {1,3,7,5}, {0,1,5,4}, {2,6,7,3}};
        int[][] edgeIndex = new int[8][8];
        for (int i = 0; i < EDGES.length; i++) {
            int a = EDGES[i][0], b = EDGES[i][1];
            edgeIndex[a][b] = edgeIndex[b][a] = i;
        }
        int[][] table = new int[256][];
        for (int mask = 1; mask < 255; mask++) {
            int[] next = new int[12];
            int start = -1, count = 0;
            for (int[] face : faces) {
                int enter = -1, exit = -1, crossings = 0;
                for (int i = 0; i < 4; i++) {
                    int a = face[i], b = face[(i + 1) % 4];
                    if (((mask >>> a ^ mask >>> b) & 1) == 0) continue;
                    crossings++;
                    if ((mask & (1 << b)) != 0) enter = edgeIndex[a][b];
                    else exit = edgeIndex[a][b];
                }
                if (crossings == 4) { count = 0; break; }
                if (enter >= 0) {
                    next[enter] = exit;
                    start = enter;
                    count++;
                }
            }
            if (count < 3) continue;
            int[] loop = new int[count];
            int edge = start, used = 0;
            do {
                loop[used++] = edge;
                edge = next[edge];
            } while (edge != start && used < count);
            if (used == count && edge == start) table[mask] = loop;
        }
        return table;
    }

    private static final ThreadLocal<BoxScratch> BOX_SCRATCH = ThreadLocal.withInitial(BoxScratch::new);

    private static final class BoxScratch {
        private final double[] x = new double[8], y = new double[8], z = new double[8];
        private final double[] cornerDepth = new double[8];
        private final ArrayList<Point> polygon = new ArrayList<>(6);
        private final double[] horizontal = new double[EDGES.length], vertical = new double[EDGES.length];
        private boolean inUse;

        List<Slice> build(double blockX, double blockY, double blockZ, int size, double spacing,
                          float amount, Point camera, Basis basis, int baseCellSize,
                          double opticalDensityMultiplier, AlphaAdjust alphaAdjust,
                          AtmosphereSliceBuffer buffer, double reach) {
            Point forward = basis.forward();
            double near = Double.POSITIVE_INFINITY, far = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < 8; i++) {
                x[i] = blockX + ((i & 1) == 0 ? 0 : size) - camera.x;
                y[i] = blockY + ((i & 2) == 0 ? 0 : size) - camera.y;
                z[i] = blockZ + ((i & 4) == 0 ? 0 : size) - camera.z;
                double depth = x[i] * forward.x + y[i] * forward.y + z[i] * forward.z;
                cornerDepth[i] = depth;
                near = Math.min(near, depth);
                far = Math.max(far, depth);
            }
            if (far <= 0.05) return List.of();
            List<Slice> result = buffer == null ? new ArrayList<>(16) : List.of();
            double cachedThickness = Double.NaN;
            int fullOpacity = -1;
            double firstPlane = Math.floor(Math.max(near, 0.05) / spacing);
            // With binary-power spacing every full slab has exactly the same thickness,
            // and ceil(far / spacing) is the exclusive last plane. Partial slabs can only
            // be thinner. Keep the general path for custom transforms and other spacings.
            if (buffer != null && alphaAdjust instanceof MonotoneAlphaAdjust
                    && spacing == Math.scalb(1.0, Math.getExponent(spacing))
                    && far / spacing < 0x1.0p52 && (firstPlane + 1) * spacing < far) {
                float raw = sliceAlpha(amount, spacing, baseCellSize, opticalDensityMultiplier);
                fullOpacity = (int) (255f * alphaAdjust.apply(raw));
                if (fullOpacity == 0) {
                    buffer.skipped += (int) (Math.ceil(far / spacing) - firstPlane);
                    return result;
                }
                cachedThickness = spacing;
            }
            // Shared world-depth planes and partial slab thickness keep neighboring cells seamless.
            for (double start = firstPlane * spacing;
                 start < far; start += spacing) {
                double low = Math.max(Math.max(start, near), 0.05);
                double high = Math.min(start + spacing, far);
                if (high <= low) continue;
                double depth = (low + high) / 2;
                if (buffer != null) {
                    boolean full = low == start && high == start + spacing;
                    double thickness = high - low;
                    int opacity = full && thickness == cachedThickness ? fullOpacity : -1;
                    if (opacity < 0) {
                        float raw = sliceAlpha(amount, thickness, baseCellSize, opticalDensityMultiplier);
                        opacity = (int) (255f * alphaAdjust.apply(raw));
                        if (full) {
                            cachedThickness = thickness;
                            fullOpacity = opacity;
                        }
                    }
                    if (opacity == 0) buffer.skipped++;
                    else appendPolygon(buffer, depth, opacity, basis, reach);
                    continue;
                }
                intersect(depth);
                if (polygon.size() < 3) continue;
                sortVertices(basis);
                float alpha = sliceAlpha(amount, high - low, baseCellSize, opticalDensityMultiplier);
                result.add(new Slice(depth, alphaAdjust.apply(alpha), List.copyOf(polygon)));
            }
            return result;
        }

        private final double[] px = new double[6], py = new double[6], pz = new double[6];

        private void appendPolygon(AtmosphereSliceBuffer buffer, double depth, int opacity, Basis basis, double reach) {
            int mask = 0;
            for (int i = 0; i < 8; i++) {
                double gap = cornerDepth[i] - depth;
                // The reference intersection merges vertices within 1e-6 world units.
                if (Math.abs(gap) <= 1e-6) {
                    appendClipped(buffer, depth, opacity, basis, reach);
                    return;
                }
                if (gap > 0) mask |= 1 << i;
            }
            int[] edges = CUT_EDGES[mask];
            if (edges == null) {
                appendClipped(buffer, depth, opacity, basis, reach);
                return;
            }
            for (int i = 0; i < edges.length; i++) {
                int[] edge = EDGES[edges[i]];
                int a = edge[0], b = edge[1];
                double t = (depth - cornerDepth[a]) / (cornerDepth[b] - cornerDepth[a]);
                px[i] = x[a] + (x[b] - x[a]) * t;
                py[i] = y[a] + (y[b] - y[a]) * t;
                pz[i] = z[a] + (z[b] - z[a]) * t;
                if (px[i] * px[i] + pz[i] * pz[i] > reach * reach) {
                    appendClipped(buffer, depth, opacity, basis, reach);
                    return;
                }
            }
            int offset = buffer.offsets[buffer.size];
            buffer.begin(edges.length, depth, opacity);
            for (int i = 0; i < edges.length; i++) buffer.vertex(offset + 3 * i, px[i], py[i], pz[i]);
        }

        private void appendClipped(AtmosphereSliceBuffer buffer, double depth, int opacity, Basis basis, double reach) {
            intersect(depth);
            if (polygon.size() < 3) return;
            sortVertices(basis);
            List<Point> points = polygon;
            if (Double.isFinite(reach)) {
                var clipped = clipToReach(List.of(new Slice(depth, opacity / 255f, points)), reach);
                if (clipped.isEmpty()) return;
                points = clipped.getFirst().vertices();
            }
            int offset = buffer.offsets[buffer.size];
            buffer.begin(points.size(), depth, opacity);
            for (Point p : points) {
                buffer.vertex(offset, p.x, p.y, p.z);
                offset += 3;
            }
        }

        private void intersect(double depth) {
            polygon.clear();
            for (int[] edge : EDGES) {
                int a = edge[0], b = edge[1];
                double difference = cornerDepth[b] - cornerDepth[a];
                if (Math.abs(difference) < 1.0e-9) continue;
                double t = (depth - cornerDepth[a]) / difference;
                if (t < 0 || t > 1) continue;
                double px = x[a] + (x[b] - x[a]) * t;
                double py = y[a] + (y[b] - y[a]) * t;
                double pz = z[a] + (z[b] - z[a]) * t;
                if (!containsVertex(px, py, pz)) polygon.add(new Point(px, py, pz));
            }
        }

        private boolean containsVertex(double px, double py, double pz) {
            for (int i = 0; i < polygon.size(); i++) {
                Point p = polygon.get(i);
                double dx = p.x - px, dy = p.y - py, dz = p.z - pz;
                if (dx * dx + dy * dy + dz * dz < 1.0e-12) return true;
            }
            return false;
        }

        private void sortVertices(Basis basis) {
            double cx = 0, cy = 0, cz = 0;
            for (int i = 0; i < polygon.size(); i++) {
                Point p = polygon.get(i);
                cx += p.x;
                cy += p.y;
                cz += p.z;
            }
            double inverseCount = 1.0 / polygon.size();
            cx *= inverseCount;
            cy *= inverseCount;
            cz *= inverseCount;
            Point up = basis.up(), right = basis.right();
            // A plane cuts a box in at most six vertices. Stable insertion sort keeps edge order
            // for equal angles. Compare projected directions directly around the centroid.
            for (int i = 0; i < polygon.size(); i++) {
                Point p = polygon.get(i);
                double dx = p.x - cx, dy = p.y - cy, dz = p.z - cz;
                double v = dx * up.x + dy * up.y + dz * up.z;
                double h = dx * right.x + dy * right.y + dz * right.z;
                int j = i;
                while (j > 0 && after(horizontal[j - 1], vertical[j - 1], h, v)) {
                    horizontal[j] = horizontal[j - 1];
                    vertical[j] = vertical[j - 1];
                    polygon.set(j, polygon.get(j - 1));
                    j--;
                }
                horizontal[j] = h;
                vertical[j] = v;
                polygon.set(j, p);
            }
        }
        // Inside one half-plane the determinant orders directions counterclockwise.
        // atan2 resolves collinear and signed-zero cases with the original tie semantics.
        private static boolean after(double ax, double ay, double bx, double by) {
            boolean lowerA = Double.doubleToRawLongBits(ay) < 0;
            boolean lowerB = Double.doubleToRawLongBits(by) < 0;
            if (lowerA != lowerB) return lowerB;
            double cross = ax * by - ay * bx;
            if (cross != 0) return cross < 0;
            return Double.compare(Math.atan2(ay, ax), Math.atan2(by, bx)) > 0;
        }
    }

    private AtmosphereVolumeGeometry() { }
}
