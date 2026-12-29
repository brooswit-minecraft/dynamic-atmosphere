package io.github.brooswitminecraft.dynamicatmosphere;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConfigMenuTranslationsTest {
    private static final String PREFIX = "dynamicatmosphere.configuration.";

    @Test
    void nativeMenuHasReadableLabelsForAllCurrentConfigEntries() throws Exception {
        try (var stream = getClass().getResourceAsStream("/assets/dynamicatmosphere/lang/en_us.json")) {
            assertNotNull(stream);
            var labels = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var name : new String[]{"dynamicatmosphere.client.toml", "dynamicatmosphere.world.light.client.toml", "dynamicatmosphere.server.toml"}) {
                label(labels, PREFIX + "section." + name);
                label(labels, PREFIX + "section." + name + ".title");
            }
            verify(labels, DynamicAtmosphereClientConfig.SPEC.getValues());
            verify(labels, WorldIlluminationConfig.SPEC.getValues());
            verify(labels, DynamicAtmosphereServerConfig.SPEC.getValues());
        }
    }

    private static void verify(JsonObject labels, UnmodifiableConfig config) {
        config.valueMap().forEach((key, value) -> {
            label(labels, PREFIX + key);
            if (value instanceof UnmodifiableConfig nested) verify(labels, nested);
        });
    }

    private static void label(JsonObject labels, String key) {
        assertTrue(labels.has(key), "Missing " + key);
        assertFalse(labels.get(key).getAsString().isBlank(), key);
    }
}
