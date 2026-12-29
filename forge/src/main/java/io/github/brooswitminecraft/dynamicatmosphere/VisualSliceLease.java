package io.github.brooswitminecraft.dynamicatmosphere;

/** Exclusive, transient client-only geometry quality lease. Serialized by the config owner. */
final class VisualSliceLease {
    private int manual, effective;
    private long next, active;

    VisualSliceLease(int manual) { reset(manual); }
    void reset(int value) { manual = effective = value; active = 0; }
    long acquire(boolean enabled) {
        if (!enabled || active != 0 || next == Long.MAX_VALUE) return 0;
        active = ++next;
        return active;
    }
    int value(long token) { return token != 0 && token == active ? effective : -1; }
    int effective() { return effective; }
    boolean set(long token, int value) {
        if (token == 0 || token != active || value < 1 || value > 64) return false;
        effective = value;
        return true;
    }
    /** A confirmed trial becomes the rollback baseline without invalidating its owner. */
    boolean commit(long token) {
        if (token == 0 || token != active) return false;
        manual = effective;
        return true;
    }
    boolean release(long token) {
        if (token == 0 || token != active) return false;
        active = 0;
        effective = manual;
        return true;
    }
}
