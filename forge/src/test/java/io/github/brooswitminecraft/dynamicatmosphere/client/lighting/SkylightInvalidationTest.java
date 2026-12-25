package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldLightField.*;

/** A block change may only leave a section's skylight alone when rebuilding it would give the same bytes. */
class SkylightInvalidationTest {
    private static final int SIDE=80,BOTTOM=-1,TOP=4,FLOOR=BOTTOM*16,HEIGHT=(TOP-BOTTOM)*16;

    /** Five by five chunks; the middle three by three have a complete halo. */
    private static final class World {
        final byte[] cost=new byte[SIDE*SIDE*HEIGHT];
        int at(int x,int y,int z) { return ((y-FLOOR)*SIDE+z)*SIDE+x; }
        int opacity(BlockPos p) {
            if(p.getY()<FLOOR)return 15;
            return p.getY()>=FLOOR+HEIGHT?1:Math.max(1,cost[at(p.getX(),p.getY(),p.getZ())]);
        }
        int lowestDirectY(int x,int z) {
            for(int y=FLOOR+HEIGHT-1;y>=FLOOR;y--)if(cost[at(x,y,z)]>0)return y+1;
            return Integer.MIN_VALUE; // vanilla's open-to-the-bottom column
        }
        byte[] light(Section s) { return sky(s,this::lowestDirectY,(from,to,direction)->opacity(to)); }
        /** Hills with caves, roofs on stilts and shafts to the bottom, so light also travels sideways and down. */
        static World random(Random random) {
            World w=new World();
            for(int x=0;x<SIDE;x++)for(int z=0;z<SIDE;z++) {
                int top=(int)(14+9*Math.sin(x*.21)+8*Math.cos(z*.17));
                if(random.nextInt(40)==0)continue;
                for(int y=FLOOR;y<top;y++)if(Math.sin(x*.4)+Math.sin(y*.5)+Math.sin(z*.35)<.9)w.cost[w.at(x,y,z)]=15;
            }
            for(int roof=0;roof<9;roof++) {
                int x=random.nextInt(SIDE-20),z=random.nextInt(SIDE-20),y=26+random.nextInt(30);
                for(int dx=0;dx<20;dx++)for(int dz=0;dz<20;dz++)w.cost[w.at(x+dx,y,z+dz)]=(byte)(roof%3==0?1:15);
            }
            return w;
        }
    }
    private static Map<Section,byte[]> lightAll(World world) {
        Map<Section,byte[]> result=new HashMap<>();
        for(int x=1;x<4;x++)for(int y=BOTTOM;y<TOP;y++)for(int z=1;z<4;z++) { Section s=new Section(x,y,z);result.put(s,world.light(s)); }
        return result;
    }

    @Test void sectionsLeftAloneRebuildToTheSameBytes() {
        var random=new Random(0x5C1);int edits=0,rebuilt=0,columns=0,changed=0,tall=0;
        for(int terrain=0;terrain<3;terrain++) {
            World world=World.random(random);Map<Section,byte[]> lit=lightAll(world);
            for(int edit=0;edit<20;edit++) {
                int x=32+random.nextInt(16),z=32+random.nextInt(16),direct=world.lowestDirectY(x,z);
                // Every other edit moves the top of its column; the rest land anywhere, often under a roof.
                int y=edit%2==0&&direct>FLOOR?direct-1:FLOOR+random.nextInt(HEIGHT);
                byte next=(byte)(world.cost[world.at(x,y,z)]==0?new int[]{1,2,15}[random.nextInt(3)]:0);
                world.cost[world.at(x,y,z)]=next;int moved=world.lowestDirectY(x,z);
                Set<Section> dropped=new HashSet<>();
                skyDependents(new BlockPos(x,y,z),direct,moved,SKY_REACH,BOTTOM,TOP,s->assertTrue(dropped.add(s),"visited twice"));
                Map<Section,byte[]> fresh=lightAll(world);
                for(var e:fresh.entrySet()) {
                    boolean same=Arrays.equals(e.getValue(),lit.get(e.getKey()));
                    if(!same)changed++;
                    assertTrue(same||dropped.contains(e.getKey()),()->"stale skylight in "+e.getKey());
                }
                if(Math.abs((long)direct-moved)>16)tall++;
                lit=fresh;edits++;rebuilt+=dropped.size();columns+=9*(TOP-BOTTOM);
            }
        }
        assertTrue(changed>40,"edits must change light: "+changed);
        assertTrue(tall>3,"some edits must open or close a whole shaft: "+tall);
        assertTrue(rebuilt*2<columns,rebuilt+" of "+columns+" for "+edits);
    }

    @Test void oneBlockUndergroundTouchesOnlySectionsWithinReach() {
        // The whole column stack used to be rebuilt: 9 columns of 24 sections here.
        assertEquals(7,count(new BlockPos(8,8,8),64,64,-4,20));    // centre: itself and the six beside it
        assertEquals(8,count(new BlockPos(0,0,0),64,64,-4,20));    // corner: the sections meeting there
        // At the bottom of the world there is nothing below to visit.
        assertEquals(4,count(new BlockPos(0,-64,0),64,64,-4,20));
    }

    @Test void movedColumnReachesEverySectionBetweenTheHeights() {
        Set<Section> dropped=new HashSet<>();
        skyDependents(new BlockPos(8,100,8),Integer.MIN_VALUE,101,SKY_REACH,-4,20,dropped::add);
        for(int y=-4;y<=7;y++)assertTrue(dropped.contains(new Section(0,y,0)),"section "+y);
        assertFalse(dropped.contains(new Section(0,8,0)));
        assertEquals(dropped,dependents(new BlockPos(8,100,8),101,Integer.MIN_VALUE));
        // An unmoved extreme height is no span at all.
        assertEquals(dependents(new BlockPos(8,100,8),50,50),dependents(new BlockPos(8,100,8),Integer.MIN_VALUE,Integer.MIN_VALUE));
        assertEquals(dependents(new BlockPos(8,100,8),50,50),dependents(new BlockPos(8,100,8),Integer.MAX_VALUE,Integer.MAX_VALUE));
    }
    private static Set<Section> dependents(BlockPos p,int from,int to) { return dependents(p,from,to,-4,20); }
    private static Set<Section> dependents(BlockPos p,int from,int to,int bottom,int top) { Set<Section> result=new HashSet<>();skyDependents(p,from,to,SKY_REACH,bottom,top,result::add);return result; }
    private static int count(BlockPos p,int from,int to,int bottom,int top) { int[] n={0};skyDependents(p,from,to,SKY_REACH,bottom,top,s->n[0]++);return n[0]; }

    /** A cover whose occlusion depends on the block under it: open over a lamp, closed over anything else. */
    private static final class Covered {
        final World world=new World(); final BlockPos lamp=new BlockPos(40,20,40);
        final SkylightColumns columns=new SkylightColumns();
        Covered() {
            for(int x=0;x<SIDE;x++)for(int z=0;z<SIDE;z++)world.cost[world.at(x,21,z)]=15;
            for(int x=0;x<SIDE;x++)for(int z=0;z<SIDE;z++)for(int y=FLOOR;y<4;y++)world.cost[world.at(x,y,z)]=15;
        }
        /** Emission alone changes at the lamp; its own cost stays that of air. */
        void light(boolean on) { world.cost[world.at(40,21,40)]=(byte)(on?0:15); }
        Map<Section,byte[]> lightAll() {
            Map<Section,byte[]> result=new HashMap<>();
            for(int x=1;x<4;x++)for(int y=BOTTOM;y<TOP;y++)for(int z=1;z<4;z++) {
                Section s=new Section(x,y,z);
                result.put(s,sky(s,(cx,cz)->columns.use(cx,cz,world.lowestDirectY(cx,cz)),(from,to,direction)->world.opacity(to)));
            }
            return result;
        }
        Set<Section> changed(BlockPos p,boolean occlusion) {
            Set<Section> dropped=new HashSet<>();
            columns.changed(p,world.lowestDirectY(p.getX(),p.getZ()),occlusion,false,BOTTOM,TOP,dropped::add);
            return dropped;
        }
    }

    @Test void emissionChangeThatMovesTheColumnThroughItsNeighbourDropsWhatItLit() {
        var covered=new Covered();var before=covered.lightAll();
        for(boolean on:new boolean[]{true,false}) {
            int from=covered.world.lowestDirectY(40,40);
            covered.light(on);
            assertNotEquals(from,covered.world.lowestDirectY(40,40));
            assertEquals(0,covered.world.cost[covered.world.at(40,20,40)],"the edited block itself never blocks light");
            Set<Section> dropped=covered.changed(covered.lamp,false);
            var after=covered.lightAll();int stale=0;
            for(var e:after.entrySet())if(!Arrays.equals(e.getValue(),before.get(e.getKey()))) {
                stale++;assertTrue(dropped.contains(e.getKey()),()->"stale skylight in "+e.getKey());
            }
            assertTrue(stale>0,"opening the cover must change skylight");
            assertEquals(List.of(),covered.columns.drainMoved(),"the block event already accounted for the height");
            before=after;
        }
    }

    @Test void emissionChangeAtAnUnmovedHeightLeavesSkylightAlone() {
        var covered=new Covered();covered.lightAll();
        assertEquals(Set.of(),covered.changed(covered.lamp,false));
        assertEquals(Set.of(),covered.changed(new BlockPos(41,30,40),false)); // a torch above the cover
        // The same place with a change in occlusion still counts, whether or not the height moved.
        assertEquals(dependents(covered.lamp,22,22,BOTTOM,TOP),covered.changed(covered.lamp,true));
    }

    @Test void occluderReadingACornerNeighbourReachesThreeBlocksFurther() {
        // A shaft lights the occluder, whose west face opens into a tunnel only while the lamp touching its corner is lit.
        BlockPos lamp=new BlockPos(46,32,48),occluder=lamp.offset(-1,-1,-1);
        World world=new World();Arrays.fill(world.cost,(byte)15);
        for(int y=occluder.getY();y<FLOOR+HEIGHT;y++)world.cost[world.at(occluder.getX(),y,occluder.getZ())]=0;
        for(int x=occluder.getX()-15;x<occluder.getX();x++)world.cost[world.at(x,occluder.getY(),occluder.getZ())]=0;
        Section far=new Section(1,1,2);
        java.util.function.Function<Boolean,byte[]> light=lit->sky(far,world::lowestDirectY,(from,to,direction)->
            !lit&&from.equals(occluder)&&direction==net.minecraft.core.Direction.WEST?15:world.opacity(to));
        assertFalse(Arrays.equals(light.apply(false),light.apply(true)),"the lamp must change the far section");

        assertTrue(contextNear(lamp,occluder::equals));
        int direct=world.lowestDirectY(lamp.getX(),lamp.getZ());var columns=new SkylightColumns();
        Set<Section> dropped=new HashSet<>(),near=dependents(lamp,direct,direct,BOTTOM,TOP);
        columns.changed(lamp,direct,false,true,BOTTOM,TOP,dropped::add);
        assertTrue(dropped.contains(far),"17 blocks from the lamp");
        assertFalse(near.contains(far),"beyond the reach of light alone");
        assertTrue(dropped.containsAll(near));
    }

    @Test void contextIsLookedForInEveryTouchingBlock() {
        BlockPos p=new BlockPos(-1,64,16);
        for(int dx=-2;dx<=2;dx++)for(int dy=-2;dy<=2;dy++)for(int dz=-2;dz<=2;dz++) {
            int far=Math.max(Math.abs(dx),Math.max(Math.abs(dy),Math.abs(dz)));
            assertEquals(far==1,contextNear(p,p.offset(dx,dy,dz)::equals),dx+","+dy+","+dz);
        }
    }

    @Test void columnsRememberTheHeightSectionsWereBuiltFrom() {
        var columns=new SkylightColumns();
        assertEquals(70,columns.replace(-3,17,70)); // nothing was built from it: only the block itself matters
        assertEquals(64,columns.use(-3,17,64));
        assertEquals(64,columns.replace(-3,17,80));
        assertEquals(80,columns.replace(-3,17,80));
        assertEquals(5,columns.use(-3,1,5));        // a neighbouring chunk is separate
        assertEquals(List.of(),columns.drainMoved());
        // A height that moved with no block event is reported once.
        assertEquals(90,columns.use(-3,17,90));assertEquals(90,columns.use(-3,17,90));
        assertEquals(List.of(new SkylightColumns.Moved(-3,17,80,90)),columns.drainMoved());
        assertEquals(List.of(),columns.drainMoved());
        columns.forget(-1,1);
        assertEquals(33,columns.replace(-3,17,33));
        assertEquals(5,columns.replace(-3,1,6));
        columns.retain(5,0,5);
        assertEquals(44,columns.replace(-3,1,44));
    }
}
