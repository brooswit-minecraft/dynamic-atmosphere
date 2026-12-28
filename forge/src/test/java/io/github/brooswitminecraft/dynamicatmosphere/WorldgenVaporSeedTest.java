package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class WorldgenVaporSeedTest {
    @BeforeAll static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void actualFluidUnitsAndOnlyLuminousPlants() {
        for (int n=1;n<8;n++) {
            var state=Fluids.FLOWING_WATER.getFlowing(n,false).createLegacyBlock();
            assertEquals(n,state.getFluidState().getAmount());
            assertEquals(n,WorldgenVaporSeed.contribution(state));
        }
        assertEquals(8, WorldgenVaporSeed.contribution(Blocks.WATER.defaultBlockState()));
        assertEquals(8, WorldgenVaporSeed.contribution(Blocks.BUBBLE_COLUMN.defaultBlockState()));
        var glow=Blocks.GLOW_LICHEN.defaultBlockState();
        assertEquals(-32, WorldgenVaporSeed.contribution(glow));
        for (var block : List.of(Blocks.CAVE_VINES, Blocks.CAVE_VINES_PLANT)) {
            assertEquals(-32, WorldgenVaporSeed.contribution(block.defaultBlockState().setValue(BlockStateProperties.BERRIES,true)));
            assertEquals(0, WorldgenVaporSeed.contribution(block.defaultBlockState().setValue(BlockStateProperties.BERRIES,false)));
        }
        for (var block : List.of(Blocks.BROWN_MUSHROOM,Blocks.RED_MUSHROOM,Blocks.VINE,Blocks.AMETHYST_CLUSTER,Blocks.AIR,Blocks.LAVA))
            assertEquals(0, WorldgenVaporSeed.contribution(block.defaultBlockState()));
        assertEquals(0, WorldgenVaporSeed.contribution(Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true)));
    }

    @Test void provenanceAndPartialCreditSurviveSaveWithoutDoubleGrant() {
        var seed=new WorldgenVaporSeed(); seed.finishClouds();
        // Generated source moved away; another location acquired water later; repeated changes
        // preserve the first value, even when it was zero. A berry plant was picked before scan.
        seed.remember(0,8,0); seed.remember(0,0,7);
        seed.remember(1,0,8); seed.remember(1,8,3);
        seed.remember(2,-32,0);
        assertTrue(seed.hasOriginalsIn(0,4096));
        seed=WorldgenVaporSeed.decode(seed.encode(),4096);
        seed.advance(0,7,96); seed.advance(1,3,96); seed.advance(2,0,96);
        seed.remember(0,7,0); // already scanned: no second grant
        assertFalse(seed.hasOriginalsIn(0,4096));
        int[] credited={0};
        assertEquals(1,seed.drain(1,(key,n)->{assertEquals(96,key);assertEquals(8,n);credited[0]+=3;return 3;}));
        seed=WorldgenVaporSeed.decode(seed.encode(),4096);
        assertEquals(3,seed.cursor());assertTrue(seed.cloudsDone());
        assertEquals(2,seed.drain(5,(key,n)->{assertEquals(key==96?5:32,n);credited[0]+=n;return n;}));
        assertEquals(40,credited[0]);
        seed.skip(4096);seed.finishBlocks();
        seed=WorldgenVaporSeed.decode(seed.encode(),4096);
        assertTrue(seed.complete());assertFalse(seed.active());assertEquals(0,seed.drain(99,(key,n)->{fail("regrant");return n;}));
        var invalid=seed.encode(); invalid.remove("finished");
        assertThrows(IllegalArgumentException.class,()->WorldgenVaporSeed.decode(invalid,4096));
    }

    @Test void fullFloodedCellAndPlantsConserveAndRetryFairly() {
        var seed=new WorldgenVaporSeed();seed.finishClouds();
        // Actual top-down coordinates: these two cells span four rows on four Y levels.
        for(int i=0;i<1024;i++) {
            int x=i%16,z=i/16%16,y=15-i/256;
            int key=((y/4*16+z/4*4+x/4)*2);
            seed.advance(i,key==96?8:key==98?-32:0,key);
        }
        assertEquals(1,seed.drain(1,(key,n)->{assertEquals(96,key);assertEquals(512,n);return 0;}));
        seed=WorldgenVaporSeed.decode(seed.encode(),4096);
        assertEquals(1,seed.drain(1,(key,n)->{assertEquals(99,key);assertEquals(2048,n);return n;}));
        assertEquals(1,seed.drain(1,(key,n)->{assertEquals(96,key);assertEquals(512,n);return n;}));
        assertEquals(0,seed.drain(1,(key,n)->{fail("double credit");return n;}));
    }

    @Test void impossibleDebtBeforeScanAndOverlappingSourcesAreRejected() {
        var seed=new WorldgenVaporSeed();seed.finishClouds();
        var bad=seed.encode();bad.putIntArray("debt",new int[]{96,1});
        assertThrows(IllegalArgumentException.class,()->WorldgenVaporSeed.decode(bad,4096));
        seed.advance(0,8,96);
        var after=seed.encode();
        after.putIntArray("debt",new int[]{0,1}); // bottom cell is not scanned
        assertThrows(IllegalArgumentException.class,()->WorldgenVaporSeed.decode(after,4096));
        after.putIntArray("debt",new int[]{96,9}); // only one source block seen
        assertThrows(IllegalArgumentException.class,()->WorldgenVaporSeed.decode(after,4096));
        after.putIntArray("debt",new int[]{96,8,97,32}); // same original cannot be water and plant
        assertThrows(IllegalArgumentException.class,()->WorldgenVaporSeed.decode(after,4096));
        after.putIntArray("debt",new int[]{96,5});
        assertEquals(1,WorldgenVaporSeed.decode(after,4096).drain(1,(key,n)->n));
        assertEquals(1,WorldgenVaporSeed.scannedBlocks(4096,1,48));
        assertEquals(4,WorldgenVaporSeed.scannedBlocks(4096,16,48));
        assertEquals(16,WorldgenVaporSeed.scannedBlocks(4096,256,48));
        assertEquals(64,WorldgenVaporSeed.scannedBlocks(4096,1024,48));
    }

    @Test void coldDebtProbeBudgetCannotBeExceeded() {
        int cost=AtmosphereRuleRunner.GENERATION_DEBT_COST;
        assertTrue(cost>=7*64);
        for(int budget=0;budget<=16384;budget++) {
            int n=AtmosphereRuleRunner.generationDebtAttempts(budget);
            assertTrue(n*cost<=budget);
            assertTrue((n+1)*cost>budget);
        }
        assertEquals(8,AtmosphereRuleRunner.generationDebtAttempts(4096));
        assertEquals(35,AtmosphereRuleRunner.generationDebtAttempts(16384));
    }

    @Test void cloudsHaveDistinctProfilesAndBoundedThickColumns() {
        var id=ResourceLocation.parse("dynamicatmosphere:test");
        var billow=WorldgenCloud.parse(id,JsonParser.parseString("{\"material\":\"dynamicatmosphere:vapor\",\"dimension\":\"minecraft:overworld\",\"base_y\":166,\"height_variation\":25,\"scale_blocks\":112,\"shape\":\"billows\",\"threshold\":0.55,\"layers\":8}").getAsJsonObject());
        var streak=WorldgenCloud.parse(id,JsonParser.parseString("{\"material\":\"dynamicatmosphere:vapor\",\"dimension\":\"minecraft:overworld\",\"base_y\":274,\"scale_blocks\":272,\"scale_z_blocks\":68,\"shape\":\"streak\",\"threshold\":0.61,\"layers\":3}").getAsJsonObject());
        assertEquals(144,billow.seedCost());assertEquals(64,streak.seedCost());
        int covered=0,thick=0,different=0;
        for(int x=-510;x<512;x+=4)for(int z=-510;z<512;z+=4){
            int n=billow.thickness(billow.field(42,x,z));assertTrue(n>=0 && n<=8);
            if(n>0)covered++; if(n>=4)thick++;
            if(Math.abs(billow.field(42,x,z)-streak.field(42,x,z))>.05)different++;
            double a=billow.field(42,x,z); billow.field(42,x+4,z-4);
            assertEquals(a,billow.field(42,x,z));
        }
        assertTrue(covered>1000);assertTrue(thick>covered/4);assertTrue(different>1000);
        assertTrue(billow.verticalAmount(3,8)>billow.verticalAmount(0,8));
    }
}
