package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FormationCurveTest {
    @Test void tracksDensityTargetsAndClimate() throws java.io.IOException {
        var path = "/data/dynamicatmosphere/atmosphere/atmosphere_to_block/cold_water.json";
        FormationCurve formation;
        try (var input = getClass().getResourceAsStream(path)) {
            assertNotNull(input);
            var rule = JsonParser.parseReader(new java.io.InputStreamReader(input, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            formation = FormationCurve.parse(rule.getAsJsonObject("condensation_chance").getAsJsonObject("formation_curve"));
        }
        assertEquals(0, formation.probability(0,1), 1e-12);
        assertEquals(.025, formation.probability(.25,0), 1e-12);
        assertEquals(.10, formation.probability(.5,0), 1e-12);
        assertEquals(.25, formation.probability(.75,0), 1e-12);
        assertEquals(.50, formation.probability(1,-1), 1e-12);
        assertEquals(.50, formation.probability(2,1), 1e-12);
        assertTrue(formation.probability(.5,.3) > formation.probability(.5,-.3));
    }
}
