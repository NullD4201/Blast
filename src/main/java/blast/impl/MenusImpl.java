package blast.impl;

import blast.api.Menus;
import blast.api.Registration;
import io.papermc.paper.adventure.PaperAdventure;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringUtil;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;

record MenusImpl(Owner owner) implements Menus {

    @Override
    public Menu chest(final Component title, final int rows) {
        return new Chest(this.owner, title, rows);
    }

    @Override
    public PagedMenu paged(final Component title, final int rows) {
        return new Paged(this.owner, title, rows);
    }

    @Override
    public CompletableFuture<Optional<String>> input(final Player player, final Component title, final String text, final Function<String, @Nullable Component> check) {
        Objects.requireNonNull(check, "check");
        final RegionFuture<Optional<String>> future = new RegionFuture<>();
        final Runnable cancelled = () -> this.owner.run(() -> future.complete(Optional.empty()));
        openInRegion(this.owner, player, (handle, registration) -> {
            final Input[] created = new Input[1];
            if (handle.openMenu(new SimpleMenuProvider((id, inventory, owner) -> created[0] = new Input(id, inventory, this.owner, future, check, text), PaperAdventure.asVanilla(title))).isEmpty()
                || handle.containerMenu != created[0]) {
                return null;
            }
            final Input view = created[0];
            view.registration = registration;
            return () -> inRegion(player, current -> {
                if (current.containerMenu == view) {
                    current.closeContainer();
                }
            }, view::complete);
        }, cancelled);
        return future;
    }

    /** One registration covers both the queued request and the open view. */
    private static void openInRegion(final Owner owner, final Player player,
                                     final BiFunction<ServerPlayer, Registration, @Nullable Runnable> open, final Runnable cancelled) {
        final Runnable pending = () -> inRegion(player, ignored -> cancelled.run(), cancelled);
        final AtomicReference<Runnable> cleanup = new AtomicReference<>(pending);
        final Registration registration = owner.register(() -> {
            final Runnable action = cleanup.getAndSet(null);
            if (action != null) {
                action.run();
            }
        });
        // A normal removal must unregister without recursively closing the player's menu.
        final Registration removed = () -> {
            cleanup.set(null);
            registration.cancel();
        };
        try {
            inRegion(player, handle -> {
                Runnable close = null;
                try {
                    if (!owner.isClosed()) {
                        close = open.apply(handle, removed);
                    }
                } finally {
                    if (close == null) {
                        registration.cancel();
                    }
                }
                // The plugin may have been disabled inside an inventory open event.
                if (close != null && !cleanup.compareAndSet(pending, close)) {
                    close.run();
                }
            }, registration::cancel);
        } catch (final RuntimeException | Error ex) {
            registration.cancel();
            throw ex;
        }
    }

    /** Menus cannot be changed while the click of the player is processed. */
    private static void inRegion(final Player player, final Consumer<ServerPlayer> code, final Runnable removed) {
        final ServerPlayer handle = ((CraftPlayer) player).getHandleRaw() instanceof final ServerPlayer raw ? raw : null;
        if (handle != null && !handle.isRemoved() && ca.spottedleaf.moonrise.common.util.TickThread.isTickThreadFor(handle)
            && !(handle.containerMenu instanceof final View view && view.clicking())) {
            code.accept(handle);
        } else if (!((CraftPlayer) player).taskScheduler.schedule(entity -> code.accept((ServerPlayer) (Object) entity), entity -> removed.run(), 1L)) {
            removed.run();
        }
    }

    private interface View {
        boolean clicking();
    }

    private static ClickType type(final ContainerInput input, final int button) {
        return switch (input) {
            case PICKUP -> button == 0 ? ClickType.LEFT : ClickType.RIGHT;
            case QUICK_MOVE -> button == 0 ? ClickType.SHIFT_LEFT : ClickType.SHIFT_RIGHT;
            case SWAP -> button == Inventory.SLOT_OFFHAND ? ClickType.SWAP_OFFHAND : ClickType.NUMBER_KEY;
            case CLONE -> ClickType.MIDDLE;
            case THROW -> button == 0 ? ClickType.DROP : ClickType.CONTROL_DROP;
            default -> ClickType.UNKNOWN;
        };
    }

    // ---------------------------------------------------------------- chests

    private static class Chest implements Menu {

        final Owner owner;
        private final net.minecraft.network.chat.Component title;
        private final int size;
        final Map<Integer, Button> buttons = new ConcurrentHashMap<>();
        final Map<UUID, ChestView> views = new ConcurrentHashMap<>();
        private volatile Consumer<Player> closed = player -> { };

        Chest(final Owner owner, final Component title, final int rows) {
            if (rows < 1 || rows > 6) {
                throw new IllegalArgumentException("A menu has 1 to 6 rows, not " + rows);
            }
            this.owner = owner;
            this.title = PaperAdventure.asVanilla(title);
            this.size = rows * 9;
        }

        final void checkSlot(final int slot) {
            Objects.checkIndex(slot, this.size);
        }

        /** The button that a player sees. */
        @Nullable Button visible(final int slot, final int page) {
            return this.buttons.get(slot);
        }

        final void update() {
            this.views.values().forEach(ChestView::update);
        }

        @Override
        public int size() {
            return this.size;
        }

        @Override
        public Menu button(final int slot, final org.bukkit.inventory.ItemStack item, final Consumer<Click> action) {
            this.checkSlot(slot);
            this.buttons.put(slot, new Button(item.clone(), Objects.requireNonNull(action, "action")));
            this.update();
            return this;
        }

        @Override
        public Menu clear(final int slot) {
            this.checkSlot(slot);
            this.buttons.remove(slot);
            this.update();
            return this;
        }

        @Override
        public Menu onClose(final Consumer<Player> action) {
            this.closed = Objects.requireNonNull(action, "action");
            return this;
        }

        @Override
        public void open(final Player player) {
            this.open(player, 0);
        }

        public void open(final Player player, final int page) {
            openInRegion(this.owner, player, (handle, registration) -> {
                final ChestView current = this.views.get(handle.getUUID());
                if (current != null && handle.containerMenu == current) {
                    current.page = page;
                    current.fill();
                    return null;
                }
                final ChestView[] created = new ChestView[1];
                final boolean opened = handle.openMenu(new SimpleMenuProvider((id, inventory, owner) -> created[0] = new ChestView(id, inventory, this, page), this.title)).isPresent();
                if (opened && handle.containerMenu == created[0]) {
                    created[0].register(registration);
                    return created[0]::close;
                }
                return null;
            }, () -> { });
        }

        @Override
        public void close(final Player player) {
            final ChestView view = this.views.get(player.getUniqueId());
            if (view != null) {
                view.close();
            }
        }

        @Override
        public Collection<Player> viewers() {
            return this.views.values().stream().map(view -> (Player) view.player.getBukkitEntity()).toList();
        }
    }

    private static final class ChestView extends AbstractContainerMenu implements View {

        private final Chest menu;
        final ServerPlayer player;
        private final SimpleContainer items;
        private volatile int page;
        private boolean clicking;
        private @Nullable Registration registration;

        ChestView(final int id, final Inventory inventory, final Chest menu, final int page) {
            super(switch (menu.size / 9) {
                case 1 -> MenuType.GENERIC_9x1;
                case 2 -> MenuType.GENERIC_9x2;
                case 3 -> MenuType.GENERIC_9x3;
                case 4 -> MenuType.GENERIC_9x4;
                case 5 -> MenuType.GENERIC_9x5;
                default -> MenuType.GENERIC_9x6;
            }, id);
            this.menu = menu;
            this.player = (ServerPlayer) inventory.player;
            this.page = page;
            this.items = new SimpleContainer(menu.size);
            for (int slot = 0; slot < menu.size; ++slot) {
                this.addSlot(new Slot(this.items, slot, 0, 0) {
                    @Override
                    public boolean mayPlace(final ItemStack stack) {
                        return false;
                    }

                    @Override
                    public boolean mayPickup(final net.minecraft.world.entity.player.Player player) {
                        return false;
                    }
                });
            }
            this.addStandardInventorySlots(inventory, 0, 0);
            this.fill();
        }

        void register(final Registration registration) {
            this.registration = registration;
            this.menu.views.put(this.player.getUUID(), this);
            this.fill(); // it may have changed in the meantime
        }

        void fill() {
            for (int slot = 0; slot < this.menu.size; ++slot) {
                final Button button = this.menu.visible(slot, this.page);
                this.items.setItem(slot, button == null ? ItemStack.EMPTY : CraftItemStack.asNMSCopy(button.item()));
            }
        }

        /** Shows changes of the menu, from any thread. */
        void update() {
            this.player.getBukkitEntity().taskScheduler.scheduleOrExecute(entity -> this.fill());
        }

        void close() {
            inRegion(this.player.getBukkitEntity(), handle -> {
                if (handle.containerMenu == this) {
                    handle.closeContainer();
                }
            }, () -> this.menu.views.remove(this.player.getUUID(), this));
        }

        @Override
        public boolean clicking() {
            return this.clicking;
        }

        @Override
        public void clicked(final int slot, final int button, final ContainerInput input, final net.minecraft.world.entity.player.Player player) {
            if (slot < 0 || slot >= this.menu.size) {
                super.clicked(slot, button, input, player);
                return;
            }
            if (input == ContainerInput.QUICK_CRAFT || input == ContainerInput.PICKUP_ALL) {
                return; // sent in addition to normal clicks
            }
            final Button clicked = this.menu.visible(slot, this.page);
            if (clicked == null) {
                return;
            }
            this.clicking = true;
            try {
                this.menu.owner.run(() -> {
                    if (this.registration != null && !this.menu.owner.isClosed()) {
                        clicked.action().accept(new Click(this.player.getBukkitEntity(), this.menu, slot, type(input, button)));
                    }
                });
            } catch (final Throwable thr) {
                Owner.LOGGER.error("Could not pass a click in a menu to {}", this.menu.owner, thr);
            } finally {
                this.clicking = false;
            }
        }

        @Override
        public ItemStack quickMoveStack(final net.minecraft.world.entity.player.Player player, final int slot) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean canTakeItemForPickAll(final ItemStack carried, final Slot target) {
            return target.container != this.items;
        }

        @Override
        public boolean stillValid(final net.minecraft.world.entity.player.Player player) {
            return true;
        }

        @Override
        public void removed(final net.minecraft.world.entity.player.Player player) {
            super.removed(player);
            final Registration registration = this.registration;
            if (registration == null) {
                return; // it was never open
            }
            this.registration = null;
            this.menu.views.remove(player.getUUID(), this);
            registration.cancel();
            try {
                this.menu.owner.run(() -> this.menu.closed.accept(this.player.getBukkitEntity()));
            } catch (final Throwable thr) {
                Owner.LOGGER.error("Could not tell {} that a menu was closed", this.menu.owner, thr);
            }
        }
    }

    // ---------------------------------------------------------------- pages

    private static final class Paged extends Chest implements PagedMenu {

        private record Turn(int slot, org.bukkit.inventory.ItemStack item) {}

        private volatile int[] slots;
        private volatile List<Button> content = List.of();
        private volatile Turn previous;
        private volatile Turn next;

        Paged(final Owner owner, final Component title, final int rows) {
            super(owner, title, rows);
            if (rows < 2) {
                throw new IllegalArgumentException("A menu with pages needs at least 2 rows");
            }
            this.slots = java.util.stream.IntStream.range(0, this.size() - 9).toArray();
            this.previous = new Turn(this.size() - 9, new org.bukkit.inventory.ItemStack(org.bukkit.Material.ARROW));
            this.next = new Turn(this.size() - 1, new org.bukkit.inventory.ItemStack(org.bukkit.Material.ARROW));
        }

        private int page(final int requested) {
            return Math.clamp(requested, 0, this.pages() - 1);
        }

        @Override
        @Nullable Button visible(final int slot, final int requested) {
            final int page = this.page(requested);
            final Turn previous = this.previous;
            final Turn next = this.next;
            if (slot == previous.slot && page > 0) {
                return new Button(previous.item, click -> this.open(click.player(), page - 1));
            }
            if (slot == next.slot && page < this.pages() - 1) {
                return new Button(next.item, click -> this.open(click.player(), page + 1));
            }
            final int[] slots = this.slots;
            for (int i = 0; i < slots.length; ++i) {
                if (slots[i] == slot) {
                    final List<Button> content = this.content;
                    final int index = page * slots.length + i;
                    return index < content.size() ? content.get(index) : null;
                }
            }
            return super.visible(slot, page);
        }

        @Override
        public PagedMenu slots(final int... slots) {
            if (slots.length == 0 || Arrays.stream(slots).distinct().count() != slots.length) {
                throw new IllegalArgumentException("The slots have to be different, and at least one");
            }
            for (final int slot : slots) {
                this.checkSlot(slot);
            }
            this.slots = slots.clone();
            this.update();
            return this;
        }

        @Override
        public PagedMenu content(final List<Button> buttons) {
            final List<Button> copy = new ArrayList<>(buttons.size());
            buttons.forEach(button -> copy.add(new Button(button.item().clone(), Objects.requireNonNull(button.action(), "action"))));
            this.content = List.copyOf(copy);
            this.update();
            return this;
        }

        @Override
        public PagedMenu previous(final int slot, final org.bukkit.inventory.ItemStack item) {
            this.checkSlot(slot);
            this.previous = new Turn(slot, item.clone());
            this.update();
            return this;
        }

        @Override
        public PagedMenu next(final int slot, final org.bukkit.inventory.ItemStack item) {
            this.checkSlot(slot);
            this.next = new Turn(slot, item.clone());
            this.update();
            return this;
        }

        @Override
        public int pages() {
            return Math.max(1, Math.ceilDiv(this.content.size(), this.slots.length));
        }

        @Override
        public Optional<Integer> page(final Player player) {
            final ChestView view = this.views.get(player.getUniqueId());
            return view == null ? Optional.empty() : Optional.of(this.page(view.page));
        }
    }

    // ---------------------------------------------------------------- text

    private static final class Input extends AnvilMenu implements View {

        private final Owner owner;
        private final CompletableFuture<Optional<String>> future;
        private final Function<String, @Nullable Component> check;
        private final ServerPlayer viewer;
        private String text;
        private boolean clicking;
        private @Nullable String acceptedText;
        private @Nullable Registration registration;

        Input(final int id, final Inventory inventory, final Owner owner, final CompletableFuture<Optional<String>> future, final Function<String, @Nullable Component> check, final String text) {
            super(id, inventory, ContainerLevelAccess.NULL);
            this.owner = owner;
            this.future = future;
            this.check = check;
            this.viewer = (ServerPlayer) inventory.player;
            this.text = text;
            this.inputSlots.setItem(0, paper(net.minecraft.network.chat.Component.literal(text)));
            this.showResult();
        }

        private static ItemStack paper(final net.minecraft.network.chat.Component name) {
            final ItemStack stack = new ItemStack(Items.PAPER);
            stack.set(DataComponents.CUSTOM_NAME, name);
            return stack;
        }

        private @Nullable Component problem(final String candidate) {
            try {
                return this.owner.call(() -> this.owner.isClosed() ? Component.empty() : this.check.apply(candidate));
            } catch (final Throwable thr) {
                Owner.LOGGER.error("Could not check a text with {}", this.owner, thr);
                return Component.text("?");
            }
        }

        private void showResult() {
            final Component problem = this.problem(this.text);
            this.resultSlots.setItem(0, paper(problem == null ? net.minecraft.network.chat.Component.literal(this.text) : PaperAdventure.asVanilla(problem)));
            this.cost.set(0);
        }

        @Override
        public void slotsChanged(final net.minecraft.world.Container container) {
            // the result does not depend on the items
        }

        @Override
        public boolean setItemName(final String name) {
            if (this.acceptedText != null || this.owner.isClosed()) {
                return false;
            }
            final String filtered = StringUtil.filterText(name);
            if (filtered.length() > 50 || filtered.equals(this.text)) {
                return false;
            }
            this.text = filtered;
            this.showResult();
            return true;
        }

        @Override
        public boolean clicking() {
            return this.clicking;
        }

        @Override
        public void clicked(final int slot, final int button, final ContainerInput input, final net.minecraft.world.entity.player.Player player) {
            if (slot < 0 || slot > 2) {
                super.clicked(slot, button, input, player);
                return;
            }
            if (slot != 2 || this.clicking || this.acceptedText != null || input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE) {
                return;
            }
            this.clicking = true;
            try {
                final String candidate = this.text;
                if (this.problem(candidate) == null && !this.owner.isClosed()) {
                    // Closing is deferred until the next tick. Keep exactly what the validator saw.
                    this.acceptedText = candidate;
                    inRegion(this.viewer.getBukkitEntity(), handle -> {
                        if (handle.containerMenu == this) {
                            handle.closeContainer();
                        }
                    }, () -> { });
                }
            } finally {
                this.clicking = false;
            }
        }

        @Override
        public ItemStack quickMoveStack(final net.minecraft.world.entity.player.Player player, final int slot) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean canTakeItemForPickAll(final ItemStack carried, final Slot target) {
            return target.container != this.inputSlots && target.container != this.resultSlots;
        }

        @Override
        public boolean stillValid(final net.minecraft.world.entity.player.Player player) {
            return true;
        }

        @Override
        public void removed(final net.minecraft.world.entity.player.Player player) {
            super.removed(player);
            final Registration registration = this.registration;
            if (registration != null) {
                this.registration = null;
                registration.cancel();
            }
            this.complete();
        }

        private void complete() {
            this.owner.run(() -> this.future.complete(Optional.ofNullable(this.acceptedText)));
        }
    }
}
