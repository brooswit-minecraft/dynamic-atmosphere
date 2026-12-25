package io.github.brooswitminecraft.dynamicatmosphere.qafixture;

import io.github.brooswitminecraft.dynamicatmosphere.illumination.DynamicIllumination;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;

/** Only the opt-in QA fixture; disposable dark-room witness, never part of the mod jar. */
final class QaIllumination {
    private static ServerLevel level; private static BlockPos anchor; private static Entity source, shared;
    static int run(CommandSourceStack command,String action) {
        try {
            if(action.equals("prepare")) prepare(command);
            else {
                require(level==command.getLevel()&&anchor!=null,"prepare the disposable test room first");
                switch(action) {
                    case "probe" -> probe();
                    case "inspect" -> inspect();
                    case "ready" -> {
                        require(source!=null&&!source.isRemoved()&&source.isAlive(),"fixture source alive");
                        require(level.getEntity(source.getId())==source,"fixture entity registered in level");
                        require(source.tickCount>=2,"fixture entity not yet ticked twice");
                        require(io.github.brooswitminecraft.dynamicatmosphere.illumination.LoadedLightView.chunkNow(level,source.blockPosition())!=null,"fixture chunk not FULL");
                    }
                    case "door" -> {level.setBlockAndUpdate(at(0,1,1),Blocks.AIR.defaultBlockState());level.setBlockAndUpdate(at(0,2,1),Blocks.AIR.defaultBlockState());require(light(2,1,0)>0,"door must admit detoured light");}
                    case "seal" -> {level.setBlockAndUpdate(at(0,1,1),Blocks.STONE_BRICKS.defaultBlockState());level.setBlockAndUpdate(at(0,2,1),Blocks.STONE_BRICKS.defaultBlockState());require(light(2,1,0)==0,"seal must invalidate old field");}
                    case "held" -> {source.discard();ArmorStand stand=new ArmorStand(level,at(-3,1,0).getX()+.5,at(-3,1,0).getY(),at(-3,1,0).getZ()+.5);stand.setNoGravity(true);stand.addTag("qa_illumination");stand.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TORCH));level.addFreshEntity(stand);source=stand;}
                    case "mainheld" -> {ArmorStand stand=(ArmorStand)source;stand.setItemSlot(EquipmentSlot.OFFHAND,ItemStack.EMPTY);stand.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.TORCH));}
                    case "switchSoul" -> {
                        require(source instanceof ArmorStand&&!source.isRemoved(),"live held fixture");
                        var stand=(ArmorStand)source;stand.setItemSlot(EquipmentSlot.OFFHAND,ItemStack.EMPTY);stand.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.SOUL_TORCH));
                        require(light(-3,2,0)==10,"same-tick re-equip uses soul torch strength");
                    }
                    case "switchWarm" -> {
                        require(source instanceof ArmorStand&&!source.isRemoved(),"live held fixture");
                        ((ArmorStand)source).setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.TORCH));
                        require(light(-3,2,0)==14,"same-tick re-equip restores ordinary torch");
                    }
                    case "move" -> {
                        require(source instanceof ArmorStand&&!source.isRemoved(),"live moving holder");
                        source.setPos(at(-5,1,0).getX()+.5,at(-5,1,0).getY(),at(-5,1,0).getZ()+.5);
                        require(light(-5,2,0)==14,"same-tick moved source lights new origin");
                        require(light(-3,2,0)==12,"old origin now correctly attenuated");
                        source.setPos(at(-3,1,0).getX()+.5,at(-3,1,0).getY(),at(-3,1,0).getZ()+.5);
                    }
                    case "wetTransition" -> {
                        require(source instanceof ItemEntity&&!source.isRemoved(),"live dry source");
                        var p=BlockPos.containing(source.getX(),source.getY()+.15,source.getZ());
                        require(DynamicIllumination.gameplayLight(level,p)==14,"dry source emits first");
                        level.setBlockAndUpdate(p,Blocks.OAK_SIGN.defaultBlockState().setValue(net.minecraft.world.level.block.StandingSignBlock.WATERLOGGED,true));
                        require(level.getFluidState(p).is(net.minecraft.tags.FluidTags.WATER),"same-tick source submerged");
                        require(DynamicIllumination.gameplayLight(level,p)==0,"same-tick submerged torch extinguished");
                    }
                    case "unarm" -> {
                        require(source instanceof ArmorStand&&!source.isRemoved(),"live held fixture");
                        var stand=(ArmorStand)source;stand.setItemSlot(EquipmentSlot.MAINHAND,ItemStack.EMPTY);stand.setItemSlot(EquipmentSlot.OFFHAND,ItemStack.EMPTY);
                        require(light(-3,2,0)==0,"same-tick unequip clears light despite living owner");
                    }
                    case "heldprobe" -> {require(source instanceof ArmorStand,"held fixture");require(light(-3,2,0)>=13,"held source emits");require(level.getBrightness(LightLayer.BLOCK,at(-3,2,0))==0,"world block light unchanged");}
                    case "wet" -> {source.discard();for(int y=1;y<=4;y++)for(int x=-5;x<=-1;x++)for(int z=-2;z<=2;z++)level.setBlockAndUpdate(at(x,y,z),x==-5||x==-1||z==-2||z==2||y==4?Blocks.GLASS.defaultBlockState():Blocks.WATER.defaultBlockState());level.setBlockAndUpdate(at(-3,1,0),Blocks.STONE.defaultBlockState());level.setBlockAndUpdate(at(-3,2,0),Blocks.OAK_SIGN.defaultBlockState().setValue(net.minecraft.world.level.block.StandingSignBlock.WATERLOGGED,true));drop(at(-3,2,0));}
                    case "wetprobe" -> {BlockPos p=BlockPos.containing(source.getX(),source.getY()+.15,source.getZ());require(level.getFluidState(p).is(net.minecraft.tags.FluidTags.WATER),"source actually underwater at "+p+" / "+level.getBlockState(p));require(DynamicIllumination.gameplayLight(level,p)==0,"submerged torch extinguished");}
                    case "airborne" -> {source.discard();for(int y=1;y<=4;y++)for(int x=-4;x<=-2;x++)for(int z=-1;z<=1;z++)level.setBlockAndUpdate(at(x,y,z),Blocks.AIR.defaultBlockState());drop(at(-3,4,0));source.setNoGravity(false);}
                    case "fallprobe" -> {require(source.onGround(),"dropped torch really landed");require(light(-3,1,0)>=13,"landed source emits");}
                    case "shared" -> {
                        require(source instanceof ItemEntity&&!source.isRemoved(),"live first item");
                        Entity first=source;drop(at(-3,1,0));shared=source;source=first;
                    }
                    case "sharedRemove" -> {
                        require(shared instanceof ItemEntity&&!shared.isRemoved()&&!source.isRemoved(),"both sources exist");
                        require(BlockPos.containing(source.getX(),source.getY()+.15,source.getZ()).equals(
                            BlockPos.containing(shared.getX(),shared.getY()+.15,shared.getZ())),"two actual full stacks share the light cell");
                        source.discard();require(light(-3,1,0)==14,"live second owner retains full light");
                        shared.discard();require(light(-3,1,0)==0,"last owner removed clears light");
                        shared=null;
                    }
                    case "unloadedProbe" -> {
                        require(!level.isLoaded(at(-3,1,0)),"source chunk still loaded");
                        int before=level.getChunkSource().getLoadedChunksCount();
                        require(light(-3,1,0)==0,"unloaded source does not protect spawn");
                        require(level.getChunkSource().getLoadedChunksCount()==before,"unloaded query did not add chunks");
                        require(!level.isLoaded(at(-3,1,0)),"light query did not load source chunk");
                    }
                    case "vapor" -> require(io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod.emitVapor(level,at(-3,2,3),io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGridLayout.FULL_CELL),"vapor emitted into sealed fixture");
                    case "glow" -> require(io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereMod.emitMaterial(level,io.github.brooswitminecraft.dynamicatmosphere.AtmosphereMaterial.GLOW_GAS,at(-3,2,3),io.github.brooswitminecraft.dynamicatmosphere.AtmosphereGridLayout.FULL_CELL),"glow gas emitted into sealed fixture");
                    case "remove" -> {
                        source.discard();
                        int actual=light(-3,1,0);
                        if(actual!=0) {
                            System.out.println("ILLUMINATION removal diagnostic removed="+source.isRemoved()+" id="+source.getId()+" position="+source.blockPosition()
                                +" nearest="+DynamicIllumination.index(level).nearest(at(-3,1,0),14,16));
                            for(Entity e:level.getEntitiesOfClass(Entity.class,new net.minecraft.world.phys.AABB(at(-8,-1,-8).getX(),at(-8,-1,-8).getY(),at(-8,-1,-8).getZ(),at(8,8,8).getX(),at(8,8,8).getY(),at(8,8,8).getZ())))
                                if(e instanceof ItemEntity item && DynamicIllumination.emission(item.getItem(),false)>0)
                                    System.out.println("ILLUMINATION candidate item id="+e.getId()+" removed="+e.isRemoved()+" pos="+e.blockPosition()+" stack="+item.getItem().getCount());
                        }
                        require(actual==0,"removal clears source, actual="+actual);
                    }
                    default -> throw new IllegalArgumentException("unknown probe");
                }
            }
            String result="ILLUMINATION PASS "+action;command.sendSuccess(()->Component.literal(result),false);return 1;
        } catch(RuntimeException e) {command.sendFailure(Component.literal("ILLUMINATION FAIL "+action+": "+e.getMessage()));return 0;}
    }
    private static void require(boolean ok,String why) {if(!ok)throw new IllegalStateException(why);}
    private static BlockPos at(int x,int y,int z){return anchor.offset(x,y,z);}
    private static int light(int x,int y,int z){return DynamicIllumination.gameplayLight(level,at(x,y,z));}
    private static void drop(BlockPos p) {
        var item=new ItemEntity(level,p.getX()+.5,p.getY()+.05,p.getZ()+.5,new ItemStack(Items.TORCH,64));
        item.addTag("qa_illumination");item.setNoGravity(true);item.setPickUpDelay(32767);item.setDeltaMovement(0,0,0);require(level.addFreshEntity(item),"fixture item accepted by server");source=item;
    }
    private static void prepare(CommandSourceStack command) {
        if(source!=null)source.discard();if(shared!=null){shared.discard();shared=null;}level=command.getLevel();anchor=BlockPos.containing(command.getPosition());
        for(Entity entity:level.getEntitiesOfClass(Entity.class,new net.minecraft.world.phys.AABB(at(-8,-1,-8).getX(),at(-8,-1,-8).getY(),at(-8,-1,-8).getZ(),at(8,8,8).getX(),at(8,8,8).getY(),at(8,8,8).getZ()),e->e.getTags().contains("qa_illumination")))entity.discard();
        for(int x=-7;x<=7;x++)for(int z=-7;z<=7;z++)for(int y=0;y<=5;y++){
            var p=at(x,y,z);var solid=x==-7||x==7||z==-7||z==7||x==0||y==0||y==5;
            level.setBlock(p,solid?Blocks.STONE_BRICKS.defaultBlockState():Blocks.AIR.defaultBlockState(),3);
        }
        drop(at(-3,1,0));
    }
    private static void inspect() {
        if(source==null) {System.out.println("ILLUMINATION diagnostic no fixture source");return;}
        var p=BlockPos.containing(source.getX(),source.getY()+(source instanceof ItemEntity?.15:source.getEyeHeight()-.25),source.getZ());
        var chunk=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
        System.out.println("ILLUMINATION diagnostic sourceId="+source.getId()+" removed="+source.isRemoved()+" alive="+source.isAlive()
            +" registered="+(level.getEntity(source.getId())==source)+" ticks="+source.tickCount+" location="+p.toShortString()
            +" expected="+at(-3,1,0).toShortString()+" chunk="+(chunk==null?"missing":chunk.getFullStatus())
            +" block="+(chunk==null?"unknown":chunk.getBlockState(p))
            +" item="+(source instanceof ItemEntity item?item.getItem().getCount():0)
            +" nearest="+DynamicIllumination.index(level).nearest(at(-3,1,0),14,16));
        System.out.println("ILLUMINATION diagnostic actualCellLight="+DynamicIllumination.gameplayLight(level,p));
    }
    private static void probe(){
        require(source instanceof ItemEntity,"actual dropped source");
        int loadedBefore=level.getChunkSource().getLoadedChunksCount();
        long start=System.nanoTime();int origin=light(-3,1,0);long elapsed=System.nanoTime()-start;
        if(origin!=14)inspect();
        require(origin==14,"64 torches give exactly 14, actual="+origin);require(light(-2,1,0)==13,"one block attenuation");
        require(light(2,1,0)==0,"opaque wall blocks propagation");
        require(level.getBrightness(LightLayer.BLOCK,at(-2,1,0))==0,"vanilla block light unchanged");
        require(!SpawnPlacements.checkSpawnRules(EntityType.ZOMBIE,level,MobSpawnType.NATURAL,at(-2,1,0),RandomSource.create(1)),"natural monster blocked");
        require(SpawnPlacements.checkSpawnRules(EntityType.ZOMBIE,level,MobSpawnType.NATURAL,at(2,1,0),RandomSource.create(1)),"unlit side remains eligible");
        require(SpawnPlacements.checkSpawnRules(EntityType.ZOMBIE,level,MobSpawnType.SPAWNER,at(-2,1,0),RandomSource.create(1)),"ordinary spawner eligibility unchanged");
        start=System.nanoTime();for(int i=0;i<1000;i++) require(light(-2,1,0)==13,"stationary sample cached");long cached=System.nanoTime()-start;
        require(level.getChunkSource().getLoadedChunksCount()==loadedBefore,"read probes did not load extra chunks");
        System.out.printf("ILLUMINATION METRIC firstSampleMs=%.3f cached1000Ms=%.3f%n",elapsed/1e6,cached/1e6);
    }
}
