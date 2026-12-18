package io.github.brooswitminecraft.dynamicatmosphere;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.ChunkPos;
import java.util.*;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereSyncPlanner.*;
/** Offline planner fixture: run with -ea and argument "fixed" against held E. */
class MovingViewCheck {
 static void crossings(){
  var q=new TailSyncProbe();
  var gathered=new ArrayList<Integer>();
  var delivered=new TreeMap<Integer,Integer>();
  var seen=new HashSet<Cell>();
  for(int t=0;t<=7;t++){
   final int turn=t;
   var sent=q.sync(t==0?8192:1024,"world",16,new Chunk(t,0),()->{
    gathered.add(turn);
    var input=new ArrayList<ChunkCells>();
    new ChunkTrackingView.Positioned(new ChunkPos(turn,0),16).forEach(p->{
     if(p.x>=-4&&p.x<=7&&Math.abs(p.z)>=3&&Math.abs(p.z)<=7){
      var cells=new ArrayList<Cell>();
      int value=turn==0?1:2;
      for(int i=0;i<32;i++)cells.add(new Cell(p.x*4+i%4,36+i/16,p.z*4+i/4%4,value,512));
      input.add(new ChunkCells(new Chunk(p.x,p.z),1,value,1,cells));
     }else if(p.z==0&&p.x>=1&&p.x<=turn){
      input.add(new ChunkCells(new Chunk(p.x,0),1,1,1,List.of(new Cell(4*p.x,36,0,100+p.x,512))));
     }
    });
    return input;
   },true);
   int used=0,old=0;
   for(var u:sent){
    used+=u.authoritativeChunks().size()+u.cells().size();
    for(var c:u.cells()){
     if(t==0) continue;
     assert seen.add(c);
     if(c.amount()==2)old++;
     else assert delivered.put(c.amount()-100,t)==null;
    }
   }
   System.out.println("turn="+t+" ops="+used+" old="+old+" pending="+q.queue.hasPending("p")+" ready->sent="+delivered);
   assert used<=(t==0?8192:1024);
  }
  System.out.println("gathered="+gathered);
  assert seen.size()==3847&&delivered.size()==7&&!q.queue.hasPending("p");
  for(int i=1;i<=7;i++)assert delivered.get(i)==(i==2||i==3?4:i);
 }
 static ArrayList<ChunkCells> view(int r,int dx,int dz,boolean initial) {
  var out=new ArrayList<ChunkCells>();
  new ChunkTrackingView.Positioned(new ChunkPos(0,0),r).forEach(p->{
   boolean target=p.x==dx&&p.z==dz;
   if(initial&&target)return;
   var cells=new ArrayList<Cell>();
   if(target||Math.max(Math.abs(p.x),Math.abs(p.z))>1)
    for(int i=0;i<(target?1:16);i++) cells.add(new Cell(4*p.x+i%4,36,4*p.z+i/4,target?33:initial?1:2,512));
   out.add(new ChunkCells(new Chunk(p.x,p.z),1,initial?1:2,1,cells));
  });
  return out;
 }
 public static void main(String[] args){
  if (!MovingViewCheck.class.desiredAssertionStatus()) throw new IllegalStateException("Requires -ea");
  crossings();
  boolean fixed=args[0].equals("fixed");
  for(int r:new int[]{5,8,10,12,16}){
   System.out.print("radius "+r+" C E W S N:");
   for(int[] d:new int[][]{{0,0},{1,0},{-1,0},{0,1},{0,-1}}){
    var q=new TailSyncProbe();
    var start=view(r,d[0],d[1],true);
    var next=view(r,d[0],d[1],false);
    var center=new Chunk(0,0);
    var first=q.sync(30000,"world",r,center,()->start,true);
    assert first.getFirst().reset()&&first.getLast().snapshotEnd();
    assert first.stream().flatMap(u->u.authoritativeChunks().stream()).toList().equals(start.stream().map(ChunkCells::chunk).toList());
    var seen=new HashSet<Cell>();int at=0;
    for(int t=1;t<=20;t++){
     var sent=q.sync(1024,"world",r,center,()->next,true);int used=0;
     for(var u:sent){
      assert !u.reset() && u.authoritativeChunks().isEmpty();
      for(var c:u.cells()){assert seen.add(c); used++;if(c.amount()==33)at=t;}
     }
     assert used<=1024;
     if(!q.queue.hasPending("p"))break;
    }
    assert at>0 && (!fixed||at==1);
    assert seen.equals(new HashSet<>(next.stream().flatMap(c->c.cells().stream()).toList()));
    assert q.sync(1024,"world",r,center,()->next,true).isEmpty();
    System.out.print(" "+at);
   }
   System.out.println();
  }
 }
}
