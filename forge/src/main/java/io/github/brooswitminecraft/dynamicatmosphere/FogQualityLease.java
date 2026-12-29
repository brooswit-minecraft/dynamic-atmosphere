package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.function.IntPredicate;

/** One client presentation control. Trial changes are transient until explicitly accepted. */
final class FogQualityLease {
    private final IntPredicate valid;
    private int accepted, effective;
    private long next, token;
    FogQualityLease(int value, IntPredicate valid) { this.valid=valid; reset(value); }
    void reset(int value) { accepted=effective=value; token=0; }
    long acquire(boolean enabled) { if(!enabled||token!=0||next==Long.MAX_VALUE)return 0; return token=++next; }
    int value(long owner) { return owns(owner)?effective:-1; }
    int effective() { return effective; }
    boolean owns(long owner) { return owner!=0&&owner==token; }
    boolean set(long owner,int value) { if(!owns(owner)||!valid.test(value))return false; effective=value;return true; }
    boolean commit(long owner) { if(!owns(owner))return false; accepted=effective;return true; }
    boolean release(long owner) { if(!owns(owner))return false; effective=accepted;token=0;return true; }
}
