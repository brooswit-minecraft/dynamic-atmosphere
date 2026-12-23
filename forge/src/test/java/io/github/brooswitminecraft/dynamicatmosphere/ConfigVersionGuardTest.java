package io.github.brooswitminecraft.dynamicatmosphere;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigVersionGuardTest {
    private static final String SERVER = DynamicAtmosphereServerConfig.FILE_NAME;
    private static final String CLIENT = DynamicAtmosphereClientConfig.FILE_NAME;
    private static final int CURRENT = DynamicAtmosphereServerConfig.CURRENT_VERSION;

    /**
     * The reported bug: an edited server config was reset to defaults on every restart. Each loop
     * is one server start: the guard runs at mod construction, then NeoForge loads the file and,
     * because the old configVersion key is outside the spec, corrects it (removing the key) and
     * writes it back. Uses the real server spec, so it exercises NeoForge's own correction.
     */
    @Test
    void editedServerSettingsSurviveRepeatedRestarts(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(SERVER);
        // A complete file as a released version left it: current marker plus a player's edits.
        writeCompleteServerFile(file, true);
        editServerFile(file, 0.875, 37);
        assertTrue(Files.readString(file).contains("configVersion"), "sanity: the starting file still has the old marker");

        for (int restart = 1; restart <= 4; restart++) {
            ConfigVersionGuard.applyVersionInvalidation(dir, SERVER, CURRENT);
            neoForgeLoad(file);
            assertEdited(file, 0.875, 37, "restart " + restart);
            assertEquals(List.of(), backups(dir), "no backup on restart " + restart);
        }
        assertNull(readKey(file, "configVersion"), "sanity: NeoForge's correction removed the in-file marker");
        assertEquals(String.valueOf(CURRENT), Files.readString(dir.resolve(SERVER + ".version")).trim());
    }

    /** A file a released version already reset once, then edited, then corrected (no marker left). */
    @Test
    void fileWithoutAnyVersionRecordIsKeptOnItsFirstStart(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(SERVER);
        writeCompleteServerFile(file, false);
        editServerFile(file, 0.5, 41);
        String before = Files.readString(file);

        ConfigVersionGuard.applyVersionInvalidation(dir, SERVER, CURRENT);

        assertEquals(before, Files.readString(file), "the guard must not rewrite an unversioned file");
        assertEquals(List.of(), backups(dir));
        assertEquals(String.valueOf(CURRENT), Files.readString(dir.resolve(SERVER + ".version")).trim());
        neoForgeLoad(file);
        ConfigVersionGuard.applyVersionInvalidation(dir, SERVER, CURRENT);
        assertEdited(file, 0.5, 41, "second start");
    }

    @Test
    void clientFileWithoutAVersionRecordIsKept(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(CLIENT);
        Files.writeString(file, "[rendering]\nenabled = false\n");

        ConfigVersionGuard.applyVersionInvalidation(dir, CLIENT, DynamicAtmosphereClientConfig.CURRENT_VERSION);

        assertEquals("[rendering]\nenabled = false\n", Files.readString(file));
        assertEquals(List.of(), backups(dir));
    }

    @Test
    void genuineOldVersionIsBackedUpAndLeftForDefaults(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(SERVER);
        Files.writeString(file, "configVersion = 0\n\n[runtime]\nsyncIntervalTicks = 999\n");

        ConfigVersionGuard.applyVersionInvalidation(dir, SERVER, CURRENT);

        Path backup = dir.resolve(SERVER + ".bak-0");
        assertTrue(Files.readString(backup).contains("syncIntervalTicks = 999"), "the old file is kept as the backup");
        assertFalse(Files.exists(file), "NeoForge regenerates the defaults; no marker-only file is seeded");
        assertEquals(String.valueOf(CURRENT), Files.readString(dir.resolve(SERVER + ".version")).trim());
    }

    @Test
    void anEarlierBackupIsNeverOverwritten(@TempDir Path dir) throws IOException {
        Path first = dir.resolve(SERVER + ".bak-0");
        Files.writeString(first, "syncIntervalTicks = 111\n");
        Path second = dir.resolve(SERVER + ".bak-0-2");
        Files.writeString(second, "syncIntervalTicks = 222\n");
        Files.writeString(dir.resolve(SERVER), "configVersion = 0\nsyncIntervalTicks = 333\n");

        ConfigVersionGuard.applyVersionInvalidation(dir, SERVER, CURRENT);

        assertEquals("syncIntervalTicks = 111\n", Files.readString(first));
        assertEquals("syncIntervalTicks = 222\n", Files.readString(second));
        assertTrue(Files.readString(dir.resolve(SERVER + ".bak-0-3")).contains("syncIntervalTicks = 333"));
    }

    @Test
    void recordedOldVersionIsBackedUpEvenWithoutAnInFileMarker(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(CLIENT);
        Files.writeString(file, "[rendering]\nenabled = false\n");
        Files.writeString(dir.resolve(CLIENT + ".version"), "0\n");

        ConfigVersionGuard.applyVersionInvalidation(dir, CLIENT, 1);

        assertTrue(Files.readString(dir.resolve(CLIENT + ".bak-0")).contains("enabled = false"));
        assertEquals("1", Files.readString(dir.resolve(CLIENT + ".version")).trim());
    }

    @Test
    void fileFromANewerReleaseIsBackedUpRatherThanTrusted(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve(SERVER), "[runtime]\nsyncIntervalTicks = 77\n");
        Files.writeString(dir.resolve(SERVER + ".version"), (CURRENT + 1) + "\n");

        ConfigVersionGuard.applyVersionInvalidation(dir, SERVER, CURRENT);

        assertTrue(Files.exists(dir.resolve(SERVER + ".bak-" + (CURRENT + 1))));
    }

    @Test
    void migratableServerVersionIsMigratedInPlaceKeepingCustomValues(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(SERVER);
        // Version 3's old default cadence (160) moves to the current default; the custom sync value stays.
        Files.writeString(file, "configVersion = 3\n\n[runtime]\nsyncIntervalTicks = 33\nsimulationIntervalTicks = 160\n");

        ConfigVersionGuard.applyVersionInvalidation(dir, SERVER, CURRENT);

        assertEquals(List.of(), backups(dir), "a migratable file is never reset");
        assertEquals(33, ((Number) readKey(file, "runtime.syncIntervalTicks")).intValue());
        assertEquals(AtmosphereGridLayout.SIMULATION_INTERVAL_TICKS,
            ((Number) readKey(file, "runtime.simulationIntervalTicks")).intValue());
        assertNull(readKey(file, "configVersion"), "the version moves to the sidecar, out of the TOML");
        assertEquals(String.valueOf(CURRENT), Files.readString(dir.resolve(SERVER + ".version")).trim());
    }

    @Test
    void matchingRecordedVersionIsLeftUntouched(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(SERVER);
        Files.writeString(file, "[runtime]\nsyncIntervalTicks = 5\n");
        Files.writeString(dir.resolve(SERVER + ".version"), CURRENT + "\n");

        ConfigVersionGuard.applyVersionInvalidation(dir, SERVER, CURRENT);

        assertEquals("[runtime]\nsyncIntervalTicks = 5\n", Files.readString(file));
        assertEquals(2, fileCount(dir), "no backup or other file on a version match");
    }

    @Test
    void unreadableVersionRecordFallsBackToKeepingTheFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(SERVER);
        Files.writeString(file, "[runtime]\nsyncIntervalTicks = 5\n");
        Files.writeString(dir.resolve(SERVER + ".version"), "not a number\n");

        ConfigVersionGuard.applyVersionInvalidation(dir, SERVER, CURRENT);

        assertEquals("[runtime]\nsyncIntervalTicks = 5\n", Files.readString(file));
        assertEquals(List.of(), backups(dir));
        assertEquals(String.valueOf(CURRENT), Files.readString(dir.resolve(SERVER + ".version")).trim());
    }

    @Test
    void absentGlobalFileOnlyRecordsTheVersion(@TempDir Path dir) throws IOException {
        ConfigVersionGuard.applyVersionInvalidation(dir, SERVER, CURRENT);

        assertFalse(Files.exists(dir.resolve(SERVER)), "no TOML file is seeded; NeoForge writes the defaults");
        assertEquals(String.valueOf(CURRENT), Files.readString(dir.resolve(SERVER + ".version")).trim());
    }

    private static void writeCompleteServerFile(Path file, boolean withMarker) {
        try (CommentedFileConfig config = CommentedFileConfig.builder(file).sync().build()) {
            DynamicAtmosphereServerConfig.SPEC.correct(config);
            if (withMarker) config.set("configVersion", CURRENT);
            config.save();
        }
    }

    private static void editServerFile(Path file, double gravelChance, int syncInterval) {
        try (CommentedFileConfig config = CommentedFileConfig.builder(file).sync().build()) {
            config.load();
            config.set("dust.gravelChance", gravelChance);
            config.set("runtime.syncIntervalTicks", syncInterval);
            config.save();
        }
    }

    /** What NeoForge's ConfigTracker.loadConfig does on load: correct an incorrect file and write it back. */
    private static void neoForgeLoad(Path file) {
        try (CommentedFileConfig config = CommentedFileConfig.builder(file).sync().build()) {
            config.load();
            if (!DynamicAtmosphereServerConfig.SPEC.isCorrect(config)) {
                DynamicAtmosphereServerConfig.SPEC.correct(config);
                config.save();
            }
        }
    }

    private static void assertEdited(Path file, double gravelChance, int syncInterval, String when) {
        assertTrue(Files.exists(file), "config file missing after " + when);
        assertEquals(gravelChance, ((Number) readKey(file, "dust.gravelChance")).doubleValue(), 1e-9,
            "gravelChance after " + when);
        assertEquals(syncInterval, ((Number) readKey(file, "runtime.syncIntervalTicks")).intValue(),
            "syncIntervalTicks after " + when);
    }

    private static Object readKey(Path file, String key) {
        try (CommentedFileConfig config = CommentedFileConfig.builder(file).sync().build()) {
            config.load();
            return config.get(key);
        }
    }

    static List<String> backups(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(path -> path.getFileName().toString()).filter(name -> name.contains(".bak-")).sorted().toList();
        }
    }

    private static long fileCount(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.count();
        }
    }
}
