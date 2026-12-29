package io.github.brooswitminecraft.dynamicatmosphere;

/** Transient exclusive client scheduling budget, serialized by its config owner. */
final class LightingWorkLease {
    static final int MIN = 1, MAX = 32, DEFAULT = 16;
    private int manual, effective;
    private long next, active;

    LightingWorkLease(int value) { reset(value); }
    void reset(int value) { manual = effective = value; active = 0; }
    void observeManual(int value) {
        if (manual != value) reset(value);
    }
    long acquire(boolean available) {
        if (!available || active != 0 || next == Long.MAX_VALUE) return 0;
        active = ++next;
        return active;
    }
    int value(long token) { return token != 0 && token == active ? effective : -1; }
    int effective() { return effective; }
    boolean set(long token, int value) {
        if (token == 0 || token != active || value < MIN || value > MAX) return false;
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
