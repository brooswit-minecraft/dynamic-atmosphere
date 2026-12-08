package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonParser;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AtmospherePackTest {
    @Test void customIdsRoundTripWithoutDependingOnRegistryOrder() {
        var material = AtmosphereMaterial.fromId("sickos:vapor");
        assertEquals("sickos:vapor", material.key());
        assertEquals(material, AtmosphereMaterial.fromId(material.key()));
        assertNotEquals(material, AtmosphereMaterial.fromId("dynamicatmosphere:vapor"));
        assertSame(AtmosphereMaterial.DUST, AtmosphereMaterial.fromId("dynamicatmosphere:dust"));
        assertSame(AtmosphereMaterial.DUST, AtmosphereMaterial.fromId("dust"));
    }

    @Test void intervalsRejectFractionsAndZero() {
        for (String value : List.of("0","-7","2.5","2147483648")) {
            var json=JsonParser.parseString("{\"ticks\":"+value+"}").getAsJsonObject();
            assertThrows(RuntimeException.class, () -> AtmospherePack.integer(json,"ticks",200,1,Integer.MAX_VALUE));
        }
        var empty=JsonParser.parseString("{}").getAsJsonObject();
        assertEquals(200,AtmospherePack.integer(empty,"ticks",200,1,Integer.MAX_VALUE));
    }

    @Test void reloadSeedsExistingCellsAndTracksRemovalAndReuse() {
        var grid=new AtmosphereGrid<String>(t -> t+20);
        var key=new AtmosphereGrid.CellKey<>("overworld",1,2,3);
        grid.emit(key,10,0);
        var changes=new ArrayList<Boolean>();
        grid.observeMembership((k,added) -> { assertEquals(key,k); changes.add(added); });
        grid.emit(key,5,1);
        grid.remove(key);
        grid.emit(key,10,2);
        grid.clear();
        assertEquals(List.of(true,false,true,false),changes);
    }
}
