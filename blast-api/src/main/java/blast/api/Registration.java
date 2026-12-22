package blast.api;

/** Something that was registered and can be removed again. */
@FunctionalInterface
public interface Registration extends AutoCloseable {

    /** Removes it. Does nothing if it was removed already. */
    void cancel();

    @Override
    default void close() {
        this.cancel();
    }
}
