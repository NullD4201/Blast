package blast.impl;

import io.papermc.paper.threadedregions.RegionizedData;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Objects;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** Implements {@link blast.threads.RegionLocal}. */
public final class RegionValue<T> {

    private static final class Holder<T> {
        T value;

        Holder(final T value) {
            this.value = value;
        }
    }

    private final RegionizedData<Holder<T>> data;

    public RegionValue(final Supplier<? extends T> initial, final BinaryOperator<T> merge, final UnaryOperator<T> copy) {
        Objects.requireNonNull(initial, "initial");
        Objects.requireNonNull(merge, "merge");
        Objects.requireNonNull(copy, "copy");
        this.data = new RegionizedData<>(null, region -> new Holder<>(initial.get()), new RegionizedData.RegioniserCallback<>() {
            // an exception would leave the regions in a broken state

            @Override
            public void merge(final Holder<T> from, final Holder<T> into, final long fromTickOffset) {
                try {
                    into.value = merge.apply(into.value, from.value);
                } catch (final Throwable thr) {
                    Owner.LOGGER.error("Could not merge the values of two regions, so one of them is lost", thr);
                }
            }

            @Override
            public void split(final Holder<T> from, final int shift, final Long2ReferenceOpenHashMap<Holder<T>> regionToData, final ReferenceOpenHashSet<Holder<T>> dataSet) {
                for (final Holder<T> into : dataSet) {
                    try {
                        into.value = copy.apply(from.value);
                    } catch (final Throwable thr) {
                        Owner.LOGGER.error("Could not copy the value of a region that is divided, so a part of it starts with a new value", thr);
                    }
                }
            }
        });
    }

    private Holder<T> holder() {
        final Holder<T> holder = this.data.get();
        if (holder == null) {
            throw new IllegalStateException("The thread " + Thread.currentThread().getName() + " does not tick a region. Use BlastThreads.runAt or runFor");
        }
        return holder;
    }

    public T get() {
        return this.holder().value;
    }

    public void set(final T value) {
        this.holder().value = value;
    }
}
