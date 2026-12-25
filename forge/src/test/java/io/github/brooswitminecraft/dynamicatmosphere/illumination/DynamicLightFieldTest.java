package io.github.brooswitminecraft.dynamicatmosphere.illumination;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DynamicLightFieldTest {
    @Test void attenuationAndRangeAreBounded() {
        var field=DynamicLightField.solve(BlockPos.ZERO,15,(a,b,d)->1);
        assertEquals(4089,field.size());
        assertEquals(15,field.get(BlockPos.ZERO.asLong()));
        assertEquals(1,field.get(new BlockPos(14,0,0).asLong()));
        assertEquals(0,field.get(new BlockPos(15,0,0).asLong()));
        assertEquals(8,field.get(new BlockPos(3,2,2).asLong()));
    }
    @Test void wallBlocksAndDoorPermitsOnlyRealDetour() {
        var sealed=DynamicLightField.solve(BlockPos.ZERO,14,(from,to,d)->to.getX()==1?16:1);
        assertEquals(0,sealed.get(new BlockPos(2,0,0).asLong()));
        var door=DynamicLightField.solve(BlockPos.ZERO,14,(from,to,d)->to.getX()==1 && !(to.getY()==0 && to.getZ()==2)?16:1);
        assertEquals(8,door.get(new BlockPos(2,0,0).asLong()));
        assertEquals(11,door.get(new BlockPos(1,0,2).asLong()));
        assertEquals(0,door.get(new BlockPos(1,0,0).asLong()));
    }
    @Test void extraOpacityAndZeroSourceRespectVanillaLightDecay() {
        var field=DynamicLightField.solve(BlockPos.ZERO,14,(from,to,d)->to.equals(new BlockPos(1,0,0))?3:1);
        assertEquals(11,field.get(new BlockPos(1,0,0).asLong()));
        assertEquals(10,field.get(new BlockPos(2,0,0).asLong()));
        assertTrue(DynamicLightField.solve(BlockPos.ZERO,0,(a,b,d)->1).isEmpty());
    }
    @Test void rgbContributionUsesPerSourceColorAndBlockLightWithoutChangingScalarStrength() {
        assertEquals(0x880000,DynamicLightColor.atLight(0xff0000,8));
        assertEquals(0x88cc00,DynamicLightColor.max(0x880000,0x00cc00));
        assertEquals(0x00ffff,DynamicLightColor.combinedTint(0x00ffff,10,0xff0000,0));
        assertEquals(0xffaa00,DynamicLightColor.combinedTint(0xff0000,15,0x00ff00,10));
        assertEquals(0,DynamicLightColor.atLight(DynamicLightColor.WHITE,0));
    }
    @Test void visualKnobsHaveIndependentDefaultsAndCadence() {
        assertEquals(2,io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.dynamicLightInterval());
        assertEquals(64,io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.dynamicLightDistance());
        assertEquals(64,io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.dynamicLightSourceLimit());
        assertEquals(io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.DynamicPropagation.OBSTRUCTION_AWARE,
            io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.dynamicLightPropagation());
        assertTrue(IlluminationVisualPolicy.updateDue(4,2));
        assertFalse(IlluminationVisualPolicy.updateDue(3,2));
        assertTrue(IlluminationVisualPolicy.updateDue(3,1));
        assertFalse(IlluminationVisualPolicy.updateDue(19,20));
        assertTrue(IlluminationVisualPolicy.updateDue(20,20));
        assertTrue(IlluminationVisualPolicy.mayBuild(2,2,30,64,true));
        assertFalse(IlluminationVisualPolicy.mayBuild(2,2,40,64,true));
        assertTrue(IlluminationVisualPolicy.mayBuild(4,2,40,64,true));
        assertTrue(IlluminationVisualPolicy.mayBuild(2,2,40,64,false));
        var index=new LightSourceIndex();long before=index.fieldRevision();index.visualPropagation(false);
        assertEquals(before+1,index.fieldRevision());index.visualPropagation(false);assertEquals(before+1,index.fieldRevision());
        index.visualPropagation(true);assertEquals(before+2,index.fieldRevision());
    }
    @Test void deferredLeaveCannotKeepRemovedSourceAliveAndSharedSourcesRetainLiveOwner() {
        var index=new LightSourceIndex();var source=new LightSourceIndex.Source(BlockPos.ZERO.asLong(),14);
        index.update(1,source);index.update(2,source);
        assertTrue(index.active(source,id->id==2));
        assertFalse(index.nearest(BlockPos.ZERO,5,2).isEmpty());
        assertFalse(index.active(source,id->false));
        assertTrue(index.nearest(BlockPos.ZERO,5,2).isEmpty());
        index.update(2,null); // late leave after synchronous query pruning is harmless
        index.update(3,source);assertTrue(index.active(source,id->id==3));
    }
    @Test void liveOwnerCanChangeEquipmentOrMoveBeforeEntityTickWithoutStaleProtection() {
        var index=new LightSourceIndex();var old=new LightSourceIndex.Source(BlockPos.ZERO.asLong(),14);
        var moved=new LightSourceIndex.Source(new BlockPos(3,0,0).asLong(),10);
        index.update(1,old);
        var changed=index.validate(old,id->moved);
        assertFalse(changed.valid());assertTrue(changed.changed());
        assertEquals(java.util.List.of(moved),index.nearest(BlockPos.ZERO,10,2));
        assertTrue(index.validate(moved,id->moved).valid());
        assertFalse(index.validate(moved,id->null).valid());
        assertTrue(index.nearest(BlockPos.ZERO,10,2).isEmpty());
    }
    @Test void sourcesInSameCellDeduplicateAndNearestOrderIsStable() {
        var index=new LightSourceIndex();var first=new LightSourceIndex.Source(BlockPos.ZERO.asLong(),14);
        var second=new LightSourceIndex.Source(new BlockPos(8,0,0).asLong(),15);
        index.update(1,first);long rev=index.revision();index.update(2,first);assertEquals(rev,index.revision());
        index.update(3,second);assertEquals(java.util.List.of(first,second),index.nearest(BlockPos.ZERO,12,2));
        index.update(1,null);assertEquals(java.util.List.of(first),index.nearest(BlockPos.ZERO,5,2));
        index.update(2,null);assertTrue(index.nearest(BlockPos.ZERO,5,2).isEmpty());
        index.update(3,new LightSourceIndex.Source(new BlockPos(-17,0,-1).asLong(),10));
        assertEquals(1,index.nearest(new BlockPos(-16,0,0),4,2).size());
    }
}
