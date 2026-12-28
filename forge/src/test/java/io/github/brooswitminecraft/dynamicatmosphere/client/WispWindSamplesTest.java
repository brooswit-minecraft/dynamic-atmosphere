package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.MomentumTracers;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WispWindSamplesTest {
    @Test void newSampleReplacesMissingSlotsAndCurrentExpires() {
        var wind = new WispWindSamples();
        var dim = ResourceLocation.withDefaultNamespace("overworld");
        var center = new BlockPos(-1,3,0);
        wind.replace(new MomentumTracers(dim,center,List.of(new MomentumTracers.Flow((byte)13,0,.5f,0),
            new MomentumTracers.Flow((byte)14,.5f,0,0))),100);
        assertEquals(new Vec3(0,.5,0),wind.at(-1,3,0,100));
        assertEquals(new Vec3(.5,0,0),wind.at(0,3,0,100));
        assertEquals(Vec3.ZERO,wind.at(1,3,0,100));
        wind.replace(new MomentumTracers(dim,center,List.of(new MomentumTracers.Flow((byte)13,-.5f,0,0))),106);
        assertEquals(Vec3.ZERO,wind.at(0,3,0,106));
        assertEquals(new Vec3(-.5,0,0),wind.at(-1,3,0,124));
        assertEquals(Vec3.ZERO,wind.at(-1,3,0,125));
        wind.clear();
        assertEquals(Vec3.ZERO,wind.at(-1,3,0,106));
    }
}
