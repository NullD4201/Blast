package blast.api;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * Menus made of buttons. Players cannot take or place items in them.
 *
 * <p>A menu can be shown to many players in different regions. Changes from any thread are shown to all of them. Actions run
 * in the region of the player who clicked. The menus are closed when the plugin is disabled.</p>
 */
public interface Menus {

    /** A menu with 1 to 6 rows of 9 slots. */
    Menu chest(Component title, int rows);

    /** The same with pages for a long list of buttons. */
    PagedMenu paged(Component title, int rows);

    /**
     * Asks a player for a text of up to 50 characters, in an anvil.
     *
     * @param text the text that can be edited
     * @param check returns what is wrong with a text, or null if it is accepted
     * @return the text, or nothing if the player closed the menu or left. Completed in the region of the player
     */
    CompletableFuture<Optional<String>> input(Player player, Component title, String text, Function<String, @Nullable Component> check);

    default CompletableFuture<Optional<String>> input(final Player player, final Component title, final String text) {
        return this.input(player, title, text, input -> null);
    }

    /** A click on a button. */
    record Click(Player player, Menu menu, int slot, ClickType type) {
    }

    /** A button of a {@link PagedMenu}. */
    record Button(ItemStack item, Consumer<Click> action) {
    }

    interface Menu {

        int size();

        /** Shows an item that does something when it is clicked. Replaces the previous one. */
        Menu button(int slot, ItemStack item, Consumer<Click> action);

        /** Shows an item. */
        default Menu item(final int slot, final ItemStack item) {
            return this.button(slot, item, click -> { });
        }

        Menu clear(int slot);

        /** Called whenever a player closed the menu, left, or opened another one. */
        Menu onClose(Consumer<Player> action);

        void open(Player player);

        /** Closes the menu if the player has it open. */
        void close(Player player);

        /** The players who have it open. */
        Collection<Player> viewers();
    }

    /** A menu with a list that is divided into pages. Every player can view another page. */
    interface PagedMenu extends Menu {

        /** The slots for the list. By default all rows except the last one. */
        PagedMenu slots(int... slots);

        PagedMenu content(List<Button> buttons);

        /** The button for the previous page, which is only visible if there is one. By default an arrow in the last row. */
        PagedMenu previous(int slot, ItemStack item);

        PagedMenu next(int slot, ItemStack item);

        int pages();

        /** Opens or changes the page, starting with 0. */
        void open(Player player, int page);

        /** The page that the player views, or nothing if the menu is not open. */
        Optional<Integer> page(Player player);
    }
}
