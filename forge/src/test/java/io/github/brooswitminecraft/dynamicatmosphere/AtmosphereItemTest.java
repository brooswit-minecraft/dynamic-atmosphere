package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AtmosphereItemTest {
    @BeforeAll static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void onlyThePriceIsRequired() {
        assertEquals(new AtmosphereItem(Items.SLIME_BLOCK, 1, 100, 8, 8), parse("\"cost_on_success\":320"));
        assertEquals(new AtmosphereItem(Items.SLIME_BLOCK, 3, 40, 2, 5), parse(
            "\"cost_capacity_fraction\":0.2,\"count\":3,\"lifetime_ticks\":40,\"nearby_limit\":2,\"nearby_radius\":5"));
    }

    @Test void nothingIsFreeEndlessOrUnlimited() {
        for (var fields : List.of("\"count\":1", "\"cost_on_success\":0", "\"cost_on_success\":1,\"count\":65",
            "\"cost_on_success\":1,\"lifetime_ticks\":0", "\"cost_on_success\":1,\"lifetime_ticks\":1201",
            "\"cost_on_success\":1,\"nearby_limit\":0", "\"cost_on_success\":1,\"nearby_limit\":65"))
            assertThrows(IllegalArgumentException.class, () -> parse(fields), fields);
    }

    private static AtmosphereItem parse(String fields) {
        return AtmosphereItem.parse(JsonParser.parseString("{" + fields + "}").getAsJsonObject(), Items.SLIME_BLOCK);
    }
}
