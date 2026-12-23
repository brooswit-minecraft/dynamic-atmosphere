package io.github.brooswitminecraft.dynamicatmosphere;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.core.file.FileConfig;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.OptionalInt;

/**
 * Version-based config invalidation (MINECRAFT-21), keyed on a version record that NeoForge never
 * rewrites.
 *
 * <p><b>Where the version lives.</b> Each config file's format revision is kept in a small sidecar
 * file next to it, {@code <fileName>.version} (for example
 * {@code dynamicatmosphere-server.toml.version}), holding just the number. It used to be a
 * top-level {@code configVersion} key inside the TOML itself, outside the {@code ModConfigSpec}.
 * That broke on real installs: NeoForge 21.1's load-time correction treats any key outside the
 * spec as incorrect and removes it, even from an otherwise complete file ("is not correct.
 * Correcting"). The next start then found no marker, read version 0 and reset the file to
 * defaults, so edited settings were lost on every restart. NeoForge never touches the sidecar.
 *
 * <p><b>What happens on each start</b>, for the file this guard is given:
 * <ul>
 *   <li>No config file yet: the current version is recorded in the sidecar (global copy only), so
 *       the defaults NeoForge is about to write count as current. Nothing else is created; in
 *       particular no TOML file is seeded, and no per-world override is ever created.</li>
 *   <li>A file with no sidecar and no legacy {@code configVersion} key: the file is adopted as
 *       current and kept exactly as it is. This is what every file looks like after NeoForge's
 *       correction has removed the old marker, including files a released version already reset
 *       to defaults once and that the player then edited. A truly ancient file from before
 *       MINECRAFT-21 also looks like this; NeoForge's own correction already brings its keys in
 *       line with the current spec, so adopting it keeps the player's values instead of wiping
 *       them.</li>
 *   <li>A legacy {@code configVersion} key and no sidecar: the key's value is taken as the stored
 *       version (read before NeoForge loads the file, so before correction can remove it) and
 *       handled as below.</li>
 *   <li>Stored version equals the current one: the file is left alone.</li>
 *   <li>A server file at a version with an in-place migration (1 to 5, migrating to 6): the file
 *       is migrated on disk by {@link DynamicAtmosphereServerConfig#migrateServerTuning}, which
 *       keeps custom values and only moves old defaults, and the sidecar is updated.</li>
 *   <li>Any other stored version (a genuine format change, or a file from a newer release): the
 *       old file is moved to {@code <fileName>.bak-<oldVersion>} and NeoForge regenerates the
 *       defaults. An existing backup is never overwritten: a later one gets {@code -2},
 *       {@code -3} and so on.</li>
 * </ul>
 *
 * <p>Called from two sites in DynamicAtmosphereMod: at mod construction against the global
 * {@code config/} directory, before {@code registerConfig} lets NeoForge read either file, and on
 * {@code ServerAboutToStartEvent} against that world's {@code <world>/serverconfig/} directory for
 * the server file. NeoForge has already loaded (and corrected) a per-world override by then, so the
 * per-world check only adopts or records; it never creates a file in the world folder.
 */
public final class ConfigVersionGuard {
    private static final Logger LOGGER = LogUtils.getLogger();
    static final String VERSION_FILE_SUFFIX = ".version";
    private static final String LEGACY_MARKER = "configVersion";

    /** Global config directory: also records the current version when the file doesn't exist yet. */
    public static void applyVersionInvalidation(Path configDir, String fileName, int currentVersion) {
        applyVersionInvalidation(configDir, fileName, currentVersion, true);
    }

    /**
     * @param recordWhenAbsent whether to write the sidecar when the config file doesn't exist.
     *     False for a world's serverconfig directory, so a world without an override stays without
     *     one and without any new file.
     */
    static void applyVersionInvalidation(Path configDir, String fileName, int currentVersion, boolean recordWhenAbsent) {
        Path file = configDir.resolve(fileName);
        if (!Files.isRegularFile(file)) {
            if (recordWhenAbsent) writeVersion(file, currentVersion);
            return;
        }

        OptionalInt recorded = readVersion(file);
        int storedVersion;
        if (recorded.isPresent()) {
            storedVersion = recorded.getAsInt();
        } else {
            Integer legacy;
            try {
                legacy = readLegacyMarker(file);
            } catch (RuntimeException e) {
                LOGGER.warn("[dynamicatmosphere] could not read {}; leaving it untouched: {}", file, e.toString());
                return;
            }
            if (legacy == null) {
                writeVersion(file, currentVersion);
                LOGGER.info("[dynamicatmosphere] {} has no recorded config version; keeping its settings as they are "
                    + "and recording version {}", file, currentVersion);
                return;
            }
            storedVersion = legacy;
        }

        if (storedVersion == currentVersion) {
            if (recorded.isEmpty()) writeVersion(file, currentVersion);
            return;
        }
        if (migratesInPlace(fileName, storedVersion, currentVersion)) {
            migrateServerFile(file, storedVersion, currentVersion);
            return;
        }

        Path backup;
        try {
            backup = moveToFreeBackup(file, storedVersion);
        } catch (IOException e) {
            LOGGER.error("[dynamicatmosphere] configVersion mismatch on {} (found {}, expected {}) but failed to "
                    + "back it up; leaving the old file in place: {}",
                file, storedVersion, currentVersion, e.toString());
            return;
        }
        writeVersion(file, currentVersion);
        LOGGER.warn("[dynamicatmosphere] {} configVersion mismatch (found {}, expected {}): preserved the old file as {} "
                + "and will regenerate defaults. This RESETS this file's configuration; it does not merge old custom "
                + "settings into the new defaults.",
            fileName, storedVersion, currentVersion, backup);
    }

    static boolean migratesInPlace(String fileName, int storedVersion, int currentVersion) {
        // Version 1-5 server tuning is migrated in place, keeping custom values.
        return fileName.equals(DynamicAtmosphereServerConfig.FILE_NAME)
            && storedVersion >= 1 && storedVersion <= 5 && currentVersion == 6;
    }

    /** The sidecar that records {@code configFile}'s format version. */
    static Path versionFile(Path configFile) {
        return configFile.resolveSibling(configFile.getFileName() + VERSION_FILE_SUFFIX);
    }

    /** The version recorded in the sidecar, or empty when it is missing or unreadable. */
    static OptionalInt readVersion(Path configFile) {
        Path sidecar = versionFile(configFile);
        if (!Files.isRegularFile(sidecar)) return OptionalInt.empty();
        try {
            return OptionalInt.of(Integer.parseInt(Files.readString(sidecar).trim()));
        } catch (IOException | NumberFormatException e) {
            LOGGER.warn("[dynamicatmosphere] ignoring unreadable config version record {}: {}", sidecar, e.toString());
            return OptionalInt.empty();
        }
    }

    static void writeVersion(Path configFile, int version) {
        Path sidecar = versionFile(configFile);
        try {
            Files.writeString(sidecar, version + System.lineSeparator());
        } catch (IOException e) {
            // Safe to skip: without a record the next start adopts the file as it is.
            LOGGER.error("[dynamicatmosphere] failed to record config version at {}: {}", sidecar, e.toString());
        }
    }

    private static Integer readLegacyMarker(Path file) {
        try (FileConfig config = FileConfig.of(file)) {
            config.load();
            Number stored = config.get(LEGACY_MARKER);
            return stored == null ? null : stored.intValue();
        }
    }

    private static void migrateServerFile(Path file, int storedVersion, int currentVersion) {
        // sync(): night-config's default save() is asynchronous and debounced, and close() does not
        // flush it, so NeoForge could load the file before the migrated values were written.
        try (CommentedFileConfig config = CommentedFileConfig.builder(file).sync().build()) {
            config.load();
            config.set(LEGACY_MARKER, storedVersion);
            DynamicAtmosphereServerConfig.migrateServerTuning(config);
            config.remove(LEGACY_MARKER);
            config.save();
        } catch (RuntimeException e) {
            LOGGER.error("[dynamicatmosphere] could not migrate {} from config version {}; leaving it untouched: {}",
                file, storedVersion, e.toString());
            return;
        }
        writeVersion(file, currentVersion);
        LOGGER.info("[dynamicatmosphere] migrated {} from config version {} to {}, keeping custom settings",
            file, storedVersion, currentVersion);
    }

    private static Path moveToFreeBackup(Path file, int storedVersion) throws IOException {
        String base = file.getFileName() + ".bak-" + storedVersion;
        for (int attempt = 1; ; attempt++) {
            Path backup = file.resolveSibling(attempt == 1 ? base : base + "-" + attempt);
            if (Files.exists(backup)) continue;
            try {
                return Files.move(file, backup);
            } catch (FileAlreadyExistsException raced) {
                // Created between the check and the move: try the next name.
            }
        }
    }

    private ConfigVersionGuard() { }
}
