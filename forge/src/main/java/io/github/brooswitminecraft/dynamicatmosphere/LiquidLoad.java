package io.github.brooswitminecraft.dynamicatmosphere;

/**
 * An exact amount of condensed liquid: {@code units} eighths of a block, and the atmosphere material
 * {@code paid} for them. Splitting keeps both sides honest: what is still held never claims more
 * material than was paid for it, so handing it back can never create any.
 *
 * <p>A load of no units can still hold material: what is left while a load is being handed back.
 */
record LiquidLoad(int units, int paid) {
    static final int MAX_UNITS = 8;
    static final LiquidLoad EMPTY = new LiquidLoad(0, 0);

    LiquidLoad {
        if (units < 0 || units > MAX_UNITS || paid < 0) throw new IllegalArgumentException("Bad liquid load " + units + "/" + paid);
    }

    boolean isEmpty() { return units == 0 && paid == 0; }

    /** What is still owed once {@code returned} went back to the air. It can only be handed back, never placed. */
    LiquidLoad owing(int returned) {
        if (returned < 0 || returned > paid) throw new IllegalArgumentException("Returned " + returned + " of " + paid);
        return returned == 0 ? this : new LiquidLoad(0, paid - returned);
    }

    /** What is left after {@code placed} units went into the world. */
    LiquidLoad without(int placed) {
        if (placed < 0 || placed > units) throw new IllegalArgumentException("Placed " + placed + " of " + units);
        int left = units - placed;
        return left == 0 ? EMPTY : new LiquidLoad(left, (int) ((long) paid * left / units));
    }

    /** Both loads in one, or null when one drop cannot hold them. */
    LiquidLoad plus(LiquidLoad other) {
        long cost = (long) paid + other.paid;
        return units == 0 || other.units == 0 || units + other.units > MAX_UNITS || cost > Integer.MAX_VALUE ? null
            : new LiquidLoad(units + other.units, (int) cost);
    }
}
