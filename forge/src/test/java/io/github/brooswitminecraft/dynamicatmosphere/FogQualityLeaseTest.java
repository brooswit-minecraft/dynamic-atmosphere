package io.github.brooswitminecraft.dynamicatmosphere;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class FogQualityLeaseTest {
 @Test void rejectedAndAcceptedValuesAreDifferentBaselines(){
  var lease=new FogQualityLease(64,v->v>=32&&v<=96);long t=lease.acquire(true);
  assertFalse(lease.set(t,97));assertTrue(lease.set(t,96));assertTrue(lease.release(t));assertEquals(64,lease.effective());
  t=lease.acquire(true);assertTrue(lease.set(t,48));assertTrue(lease.commit(t));assertTrue(lease.set(t,32));assertTrue(lease.release(t));assertEquals(48,lease.effective());
  assertFalse(lease.commit(t));assertEquals(-1,lease.value(t));
 }
 @Test void otherOwnerCannotChangeAcceptedValues(){
  var lease=new FogQualityLease(0,v->v==0||v==1);long a=lease.acquire(true);assertEquals(0,lease.acquire(true));
  assertTrue(lease.set(a,1));assertFalse(lease.commit(a+1));assertTrue(lease.commit(a));lease.reset(0);assertFalse(lease.set(a,1));assertEquals(0,lease.effective());
 }
 @Test void existingLeasesAlsoKeepAcceptedResults(){
  var distance=new VisualDistanceLease(2);long d=distance.acquire(true);assertTrue(distance.set(d,3));assertTrue(distance.commit(d));assertTrue(distance.set(d,1));assertTrue(distance.release(d));assertEquals(3,distance.effective());
  var slices=new VisualSliceLease(4);long s=slices.acquire(true);assertTrue(slices.set(s,8));assertTrue(slices.commit(s));assertTrue(slices.set(s,2));assertTrue(slices.release(s));assertEquals(8,slices.effective());
  var work=new LightingWorkLease(16);long w=work.acquire(true);assertTrue(work.set(w,8));assertTrue(work.commit(w));assertTrue(work.set(w,4));assertTrue(work.release(w));assertEquals(8,work.effective());
 }
}
