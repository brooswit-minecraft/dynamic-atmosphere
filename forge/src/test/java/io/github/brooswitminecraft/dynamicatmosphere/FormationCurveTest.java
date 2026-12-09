package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FormationCurveTest {
    @Test void tracksDensityTargetsAndClimate() {
        var formation = FormationCurve.parse(JsonParser.parseString(
        "{\"at_half_full\":0.02,\"at_full\":0.25,\"climate_weight\":0.25}").getAsJsonObject());
        assertEquals(0, formation.probability(0,1), 1e-12);
        assertEquals(.005, formation.probability(.25,0), 1e-12);
        assertEquals(.02, formation.probability(.5,0), 1e-12);
        assertEquals(.0875, formation.probability(.75,0), 1e-12);
        assertEquals(.25, formation.probability(1,-1), 1e-12);
        assertEquals(.25, formation.probability(2,1), 1e-12);
        assertTrue(formation.probability(.5,.3) > formation.probability(.5,-.3));
    }
}
