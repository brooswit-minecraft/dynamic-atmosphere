package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NaturalSpawnRuleTest {
    @Test void wholeAndFractionalRates() {
        for (int n=0;n<5;n++) {
            assertEquals(n,NaturalSpawnRule.count(n,() -> { throw new AssertionError("integer rate rolled"); }));
            assertEquals(n+1,NaturalSpawnRule.count(n+0.25,() -> 0.249));
            assertEquals(n,NaturalSpawnRule.count(n+0.25,() -> 0.25));
        }
    }
    @Test void signedModifiersStackAndThresholdIsStrict() {
        var rule = NaturalSpawnRule.parse(JsonParser.parseString("""
            {"base_rate":0.5,"max_rate":3,"modifiers":[
              {"material":"test:mist","adjustment":2},
              {"material":"test:gas","adjustment":-4,"scale_with_fullness":false,"above_fullness":0.5}]}
            """).getAsJsonObject());
        assertEquals(1.5,rule.rate(id -> 0.5));
        assertEquals(0,rule.rate(id -> 1));
        assertEquals(2.5,rule.rate(id -> id.equals("test:mist") ? 1.5 : 0));
    }
}
