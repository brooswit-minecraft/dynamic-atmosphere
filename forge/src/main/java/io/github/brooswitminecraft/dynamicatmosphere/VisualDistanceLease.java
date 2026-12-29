package io.github.brooswitminecraft.dynamicatmosphere;

/** One transient client-only lease. Caller serializes access with config snapshot changes. */
final class VisualDistanceLease {
    private double manual, effective;
    private long next, active;

    VisualDistanceLease(double manual) { reset(manual); }
    void reset(double value) {
        manual=value;effective=value;active=0;
    }
    long acquire(boolean enabled) {
        if (!enabled || active!=0 || next==Long.MAX_VALUE) return 0;
        active=++next;
        return active;
    }
    double value(long token) {return token!=0 && token==active ? effective : Double.NaN;}
    double effective() { return effective; }
    boolean set(long token, double value) {
        if (token==0 || token!=active || !Double.isFinite(value) || value<0.25 || value>4.0) return false;
        effective=value;
        return true;
    }
    /** A confirmed trial becomes the rollback baseline without invalidating its owner. */
    boolean commit(long token) {
        if (token == 0 || token != active) return false;
        manual = effective;
        return true;
    }
    boolean release(long token) {
        if (token==0 || token!=active) return false;
        active=0;effective=manual;
        return true;
    }
}
