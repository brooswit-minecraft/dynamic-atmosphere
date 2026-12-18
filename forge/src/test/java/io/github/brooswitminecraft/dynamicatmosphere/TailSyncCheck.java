package io.github.brooswitminecraft.dynamicatmosphere;
import java.util.*;
import io.github.brooswitminecraft.dynamicatmosphere.AtmosphereSyncPlanner.*;

final class TailSyncCheck {
    static final Chunk center=new Chunk(10,5);
    static ChunkCells chunk(int x,int z,int count,long incarnation,long revision,int amount) {
        var cells=new ArrayList<Cell>();
        for(int i=0;i<count;i++) cells.add(new Cell(x*4+i%4,36+i/16,z*4+i/4%4,amount,512));
        return new ChunkCells(new Chunk(x,z),incarnation,revision,1,cells);
    }
    static int run(boolean experiment,int units,boolean transientView) {
        var s=new TailSyncProbe();
        var view=new ArrayList<ChunkCells>();
        for(int x=0;x<10;x++) for(int z=0;z<10;z++) view.add(chunk(x,z,40,1,1,100));
        var fresh=chunk(10,5,1,1,1,353);
        var received=new HashSet<Cell>();
        int first=-1,ends=0,resets=0;
        for(int tick=20;tick<=160;tick+=20) {
            if(tick==40) {view.removeIf(c->c.chunk().x()==0);view.add(fresh);}
            if(tick==60 && transientView)view.remove(fresh);
            int[] plans={0};
            var updates=s.sync(units,"world",10,center,()->{plans[0]++;return view;},experiment);
            assert plans[0]<=1;
            int used=0;
            for(var u:updates) {
                if(u.reset())resets++;
                used+=u.authoritativeChunks().size()+u.cells().size();
                for(var c:u.cells()) {
                    if(c.equals(fresh.cells().getFirst())) {assert ends==1; if(first<0)first=tick;}
                    if(c.amount()==0) received.remove(new Cell(c.x(),c.y(),c.z(),c.x()==40?353:100,512));
                    else received.add(c);
                }
                if(u.snapshotEnd())ends++;
            }
            assert used<=units;
        }
        assert ends==1 && resets==1 && !s.queue.hasPending("p");
        assert received.equals(new HashSet<>(view.stream().flatMap(v->v.cells().stream()).toList()));
        return first;
    }
    public static void main(String[] args) {
        int old=run(false,4096,false), next=run(true,4096,false);
        assert old==60 && next==40;
        assert run(false,4096,true)==-1 && run(true,4096,true)==40;
        for(int budget:new int[]{1024,2048,4096}) assert run(true,budget,false)>0;
        System.out.println("4096 ops: first fresh "+old+" -> "+next+"; transient missed -> 40; three final views equal");
        var s=new TailSyncProbe();
        var far=chunk(-8,0,3,1,1,10);
        var near=chunk(10,5,1,1,1,20);
        var view=new ArrayList<>(List.of(far,near));
        s.sync(20,"world",10,center,()->view,true);
        view.set(0,chunk(-8,0,3,1,2,11));
        view.set(1,chunk(10,5,1,1,2,21));
        var u=s.sync(1,"world",10,center,()->view,true);
        assert u.getFirst().cells().getFirst().amount()==21;
        for(int i=0;i<3;i++) {
            view.set(1,chunk(10,5,1,1,3+i,22+i));
            var sent=s.sync(1,"world",10,center,()->{throw new AssertionError("starved FIFO");},true);
            assert sent.getFirst().cells().getFirst().equals(view.getFirst().cells().get(i));
        }
        assert s.sync(1,"world",10,center,()->view,true).getFirst().cells().getFirst().amount()==24;
        view.set(1,chunk(10,5,1,2,5,75)); // same revision, new incarnation
        assert s.sync(1,"world",10,center,()->view,true).getFirst().cells().getFirst().amount()==75;
        view.remove(1);
        assert s.sync(1,"world",10,center,()->view,true).getFirst().cells().getFirst().amount()==0;
        System.out.println("near first; 3 old rows progressed; mutation/reload/removal: 24/75/0");
        var q = new TailSyncProbe();
        var initial = q.sync(1,"world",10,center,()->view,true);
        assert initial.getFirst().reset() && !initial.getFirst().snapshotEnd();
        q.periodic.add("p");
        var tail = q.sync(10,"world",10,center,()->{throw new AssertionError("periodic interrupted");},true);
        assert tail.getLast().snapshotEnd() && q.periodic.contains("p");
        assert q.sync(1,"world",10,center,()->view,true).getFirst().reset();
        assert q.periodic.isEmpty() && q.queue.hasPending("p");
        var changed = q.sync(10,"world",11,center,()->List.of(near),true);
        assert changed.size()==1 && changed.getFirst().reset() && changed.getFirst().snapshotEnd();
        assert changed.getFirst().cells().equals(near.cells()) && !q.queue.hasPending("p");
        System.out.println("periodic latch, reset order, view change supersession passed");
    }
}
