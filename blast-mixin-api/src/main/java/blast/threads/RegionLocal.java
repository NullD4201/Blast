package blast.threads;

import blast.impl.RegionValue;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * A value for each region, instead of a {@code static} field that all regions would share. No locks are needed, because only
 * one thread uses a region at a time. Like {@link BlastThreads}, this class only exists in Blast.
 *
 * <p>Regions change while players move. The functions for that must be fast, must not throw, and must not use the world. The
 * values are not saved.</p>
 */
public final class RegionLocal<T> {

    private final RegionValue<T> value;

    private RegionLocal(final Supplier<? extends T> initial, final BinaryOperator<T> merge, final UnaryOperator<T> copy) {
        this.value = new RegionValue<>(initial, merge, copy);
    }

    /**
     * @param initial the value of a new region
     * @param merge combines the values of two regions that become one. May change and return one of them
     * @param copy creates the value for each part of a region that is divided. Has to return a new object if values can change
     */
    public static <T> RegionLocal<T> create(final Supplier<? extends T> initial, final BinaryOperator<T> merge, final UnaryOperator<T> copy) {
        return new RegionLocal<>(initial, merge, copy);
    }

    /** For values that cannot change, such as numbers. All parts of a region that is divided keep its value. */
    public static <T> RegionLocal<T> create(final Supplier<? extends T> initial, final BinaryOperator<T> merge) {
        return new RegionLocal<>(initial, merge, UnaryOperator.identity());
    }

    /**
     * The value of the region that the current thread ticks.
     *
     * @throws IllegalStateException if it ticks none, see {@link BlastThreads#runAt}
     */
    public T get() {
        return this.value.get();
    }

    public void set(final T value) {
        this.value.set(value);
    }
}
