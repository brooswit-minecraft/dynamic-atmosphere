package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonParser;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AtmospherePackTest {
    @Test void shippedPackLoadsThroughMinecraftResourceManager() throws Exception {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var marker = Objects.requireNonNull(getClass().getResource(
            "/data/dynamicatmosphere/atmosphere/materials/smoke.json"));
        var root = java.nio.file.Path.of(marker.toURI()).getParent().getParent().getParent().getParent().getParent();
        var location = new net.minecraft.server.packs.PackLocationInfo("atmosphere-test",
            net.minecraft.network.chat.Component.literal("Atmosphere test"),
            net.minecraft.server.packs.repository.PackSource.DEFAULT, Optional.empty());
        var pack = new net.minecraft.server.packs.PathPackResources(location, root);
        try (var manager = new net.minecraft.server.packs.resources.MultiPackResourceManager(
                net.minecraft.server.packs.PackType.SERVER_DATA, List.of(pack))) {
            var snapshot = new AtmospherePack(null).prepare(manager,net.minecraft.util.profiling.InactiveProfiler.INSTANCE);
            assertEquals(11,snapshot.materials().size());
            assertEquals(EnumSet.allOf(AtmospherePack.Family.class), snapshot.rules().stream()
                .map(AtmospherePack.Rule::family).collect(java.util.stream.Collectors.toSet()));
            var zombie = snapshot.spawns().get(net.minecraft.resources.ResourceLocation.withDefaultNamespace("zombie"));
            assertNotNull(zombie);
            assertEquals(0,zombie.rate(id -> 0.5));
            assertEquals(1,zombie.rate(id -> 0.51));
        }
    }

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
