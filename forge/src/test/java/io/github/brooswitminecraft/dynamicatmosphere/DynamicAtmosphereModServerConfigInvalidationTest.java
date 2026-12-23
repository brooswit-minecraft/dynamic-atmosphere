package io.github.brooswitminecraft.dynamicatmosphere;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The per-world check wired to ServerAboutToStartEvent (DynamicAtmosphereMod.onServerAboutToStart)
 * runs on a world's {@code <world>/serverconfig/} directory after NeoForge has already loaded it.
 * These tests call the exact method it uses, without a bootstrapped MinecraftServer.
 */
class DynamicAtmosphereModServerConfigInvalidationTest {
    private static final String FILE = DynamicAtmosphereServerConfig.FILE_NAME;

    @Test
    void worldWithoutAnOverrideGetsNoNewFile(@TempDir Path worldServerConfigDir) throws IOException {
        DynamicAtmosphereMod.invalidateServerConfigAt(worldServerConfigDir);

        assertEquals(List.of(), names(worldServerConfigDir),
            "no per-world override (or anything else) is created; it would shadow the global config");
    }

    @Test
    void existingUnversionedOverrideIsKeptAsItIs(@TempDir Path worldServerConfigDir) throws IOException {
        Path serverFile = worldServerConfigDir.resolve(FILE);
        Files.writeString(serverFile, "[runtime]\nsyncIntervalTicks = 777\n");

        DynamicAtmosphereMod.invalidateServerConfigAt(worldServerConfigDir);
        DynamicAtmosphereMod.invalidateServerConfigAt(worldServerConfigDir);

        assertEquals("[runtime]\nsyncIntervalTicks = 777\n", Files.readString(serverFile));
        assertEquals(List.of(FILE, FILE + ".version"), names(worldServerConfigDir));
    }

    @Test
    void staleVersionedOverrideIsBackedUpAndReset(@TempDir Path worldServerConfigDir) throws IOException {
        Path serverFile = worldServerConfigDir.resolve(FILE);
        Files.writeString(serverFile, "configVersion = 0\nsyncIntervalTicks = 777\n");

        DynamicAtmosphereMod.invalidateServerConfigAt(worldServerConfigDir);

        Path backup = worldServerConfigDir.resolve(FILE + ".bak-0");
        assertTrue(Files.readString(backup).contains("syncIntervalTicks = 777"));
    }

    @Test
    void unrelatedFilesInTheSameWorldServerConfigDirectoryAreUntouched(@TempDir Path worldServerConfigDir)
        throws IOException {
        Files.writeString(worldServerConfigDir.resolve(FILE), "configVersion = 0\n");
        // Another mod's per-world override living in the same directory.
        Path otherModFile = worldServerConfigDir.resolve("someOtherMod-server.toml");
        Files.writeString(otherModFile, "configVersion = 0\nunrelated = true\n");

        DynamicAtmosphereMod.invalidateServerConfigAt(worldServerConfigDir);

        assertEquals("configVersion = 0\nunrelated = true\n", Files.readString(otherModFile));
        assertTrue(Files.notExists(worldServerConfigDir.resolve("someOtherMod-server.toml.version")));
    }

    private static List<String> names(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }
}
