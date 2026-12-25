package io.github.brooswitminecraft.dynamicatmosphere.client;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** Grouped rejection must keep exactly the volumes, and the order, of testing every volume. */
class AtmosphereFrustumGroupsTest {
    private static final int VIEW_CHUNKS = 12;
    private static final double REACH = 2;

    private static final class Counted implements Predicate<AABB> {
        private final Predicate<AABB> frustum;
        int tests;
        Counted(Predicate<AABB> frustum) { this.frustum = frustum; }
        @Override public boolean test(AABB box) {
            tests++;
            return frustum.test(box);
        }
    }

    @Test void randomViewsKeepTheSameVolumesInTheSameOrder() {
        var random = new Random(0xF06);
        var hierarchy = fog(random, 0, 0);
        int kept = 0, flatTests = 0, groupedTests = 0;
        for (int view = 0; view < 400; view++) {
            // Inside one selection region, as when the camera only turns or moves a few blocks.
            double x = random.nextDouble() * 15.9, y = 64 + random.nextDouble() * 15.9, z = random.nextDouble() * 15.9;
            var selection = settled(hierarchy, x, y, z);
            var frustum = frustum(x, y, z, random.nextFloat() * 360, random.nextFloat() * 180 - 90, 30 + random.nextInt(80));
            for (boolean fallback : new boolean[]{false, true}) {
                var volumes = fallback ? selection.unloadedFallbacks() : selection.volumes();
                var groups = fallback ? selection.fallbackGroups() : selection.volumeGroups();
                var flat = new Counted(frustum::isVisible);
                var grouped = new Counted(frustum::isVisible);
                var expected = visit(volumes, AtmosphereFrustumGroups.FLAT, flat, x, z);
                assertEquals(expected, visit(volumes, groups, grouped, x, z), "view " + view);
                kept += expected.size();
                flatTests += flat.tests;
                groupedTests += grouped.tests;
            }
        }
        assertTrue(kept > 10_000, "the views must see some fog");
        assertTrue(groupedTests * 2 < flatTests, groupedTests + " of " + flatTests);
    }

    /** Distances and coordinates where float rounding is coarse, and boxes that only just touch a plane. */
    @Test void enclosingBoxNeverFailsWhereAMemberPasses() {
        var random = new Random(0x432);
        for (int offset : new int[]{0, 1_000_000, -29_000_000}) {
            var hierarchy = fog(random, offset, offset);
            double x = offset + .3, y = 70.1, z = offset + .7;
            var selection = settled(hierarchy, x, y, z);
            for (int view = 0; view < 720; view++) {
                var frustum = frustum(x, y, z, view * .5f, (view % 7) * 15 - 45, 70);
                assertEquals(visit(selection.volumes(), AtmosphereFrustumGroups.FLAT, frustum::isVisible, x, z),
                    visit(selection.volumes(), selection.volumeGroups(), frustum::isVisible, x, z));
            }
        }
    }

    @Test void fogBehindTheCameraCostsAFewGroupTests() {
        var hierarchy = new AtmosphereLodHierarchy();
        // One bank, 32x32x8 base cells, all of it on the +Z side.
        for (int x = -16; x < 16; x++) for (int y = 16; y < 24; y++) for (int z = 4; z < 36; z++)
            hierarchy.put(new AtmosphereClientCache.Cell(x, y, z), 500, 500, 0, 0);
        var selection = settled(hierarchy, 0, 70, 0);
        int volumes = selection.volumes().size();
        assertTrue(volumes > 1000, "" + volumes);

        var away = new Counted(frustum(0, 70, 0, 180, 0, 70)::isVisible);
        assertEquals(List.of(), visit(selection.volumes(), selection.volumeGroups(), away, 0, 0));
        assertTrue(away.tests <= 8, away.tests + " tests for " + volumes + " volumes");
    }

    @Test void fullyVisibleFogPaysOnlyForTheGroupsThemselves() {
        for (int count : new int[]{0, 1, 7, 8, 9, 63, 64, 65, 513}) {
            var builder = new AtmosphereFrustumGroups.Builder();
            var volumes = line(count);
            volumes.forEach(builder::add);
            var all = new Counted(box -> true);
            assertEquals(volumes, visit(volumes, builder.build(), all, 0, 0));
            int groups = 0;
            for (int level = count; level > 0; level = level == 1 ? 0 : (level + 7) / 8) groups += level == count ? 0 : level;
            assertEquals(count + Math.max(count == 1 ? 1 : 0, groups), all.tests, "count " + count);
            var none = new Counted(box -> false);
            assertEquals(List.of(), visit(volumes, builder.build(), none, 0, 0));
            assertEquals(count == 0 ? 0 : 1, none.tests);
        }
    }

    @Test void unfinishedPreviewIsScannedFlat() {
        var hierarchy = fog(new Random(5), 0, 0);
        var preview = hierarchy.select(8, 70, 8, VIEW_CHUNKS, 1);
        assertTrue(hierarchy.selectionPending());
        assertFalse(preview.volumes().isEmpty());
        var tests = new Counted(box -> true);
        int kept = visit(preview.volumes(), preview.volumeGroups(), tests, 8, 8).size();
        assertTrue(kept > 0);
        assertEquals(kept, tests.tests); // one test for each volume in reach, none for groups
    }

    /** The renderer's loop: the reach test, then the frustum test, for every volume not stepped over. */
    private static List<AtmosphereLodHierarchy.Volume> visit(List<AtmosphereLodHierarchy.Volume> volumes,
                                                             AtmosphereFrustumGroups groups, Predicate<AABB> frustum,
                                                             double x, double z) {
        var kept = new ArrayList<AtmosphereLodHierarchy.Volume>();
        for (int i = groups.next(0, frustum); i < volumes.size(); i = groups.next(i + 1, frustum)) {
            var volume = volumes.get(i);
            if (!AtmosphereLodHierarchy.withinReach(volume, x, z, VIEW_CHUNKS, REACH) || !frustum.test(volume.bounds())) continue;
            kept.add(volume);
        }
        return kept;
    }

    private static List<AtmosphereLodHierarchy.Volume> line(int count) {
        var hierarchy = new AtmosphereLodHierarchy(4, 0, REACH);
        for (int i = 0; i < count; i++) hierarchy.put(new AtmosphereClientCache.Cell(0, i, 0), 500, 500, 0, 0);
        return settled(hierarchy, 0, 0, 0).volumes();
    }

    /** Scattered banks at several heights, so selections hold every level of detail. */
    private static AtmosphereLodHierarchy fog(Random random, int blockX, int blockZ) {
        var hierarchy = new AtmosphereLodHierarchy();
        for (int bank = 0; bank < 160; bank++) {
            int cx = (blockX >> 2) + random.nextInt(190) - 95, cy = random.nextInt(50), cz = (blockZ >> 2) + random.nextInt(190) - 95;
            for (int cell = 0; cell < 160; cell++)
                hierarchy.put(new AtmosphereClientCache.Cell(cx + random.nextInt(10), cy + random.nextInt(4), cz + random.nextInt(10)), 500, 500, 0, 0);
        }
        return hierarchy;
    }

    private static AtmosphereLodHierarchy.Selection settled(AtmosphereLodHierarchy hierarchy, double x, double y, double z) {
        var selection = hierarchy.select(x, y, z, VIEW_CHUNKS, 1);
        for (int tick = 2; hierarchy.selectionPending(); tick++) selection = hierarchy.select(x, y, z, VIEW_CHUNKS, tick);
        return selection;
    }

    private static Frustum frustum(double x, double y, double z, float yaw, float pitch, float fov) {
        var view = new Matrix4f().rotateX((float) Math.toRadians(pitch)).rotateY((float) Math.toRadians(yaw + 180));
        var frustum = new Frustum(view, new Matrix4f().perspective((float) Math.toRadians(fov), 16f / 9, .05f, 1600));
        frustum.prepare(x, y, z);
        return frustum;
    }
}
