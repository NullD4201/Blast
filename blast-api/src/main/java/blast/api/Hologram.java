package blast.api;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;

/** A text that floats in the world and is only sent to one player, see {@link PlayerView#hologram}. */
public interface Hologram {

    void text(Component text);

    /** Moves it, also to another world. */
    void move(Location location);

    Location location();

    void remove();
}
