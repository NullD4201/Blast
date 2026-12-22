package blast.api;

import java.util.List;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;

/** Implemented by the server. */
@ApiStatus.Internal
public abstract class BlastProvider {

    private static final class Holder {
        static final BlastProvider INSTANCE;

        static {
            try {
                INSTANCE = (BlastProvider) Class.forName("blast.impl.BlastApis").getDeclaredConstructor().newInstance();
            } catch (final ReflectiveOperationException ex) {
                throw new IllegalStateException("The Blast API is only available on Blast. Do not include it in a plugin or mod", ex);
            }
        }
    }

    public static BlastProvider get() {
        return Holder.INSTANCE;
    }

    protected abstract BlastApi plugin(Plugin plugin);

    protected abstract BlastApi mod(String modId);

    protected abstract List<Cause> causes();
}
