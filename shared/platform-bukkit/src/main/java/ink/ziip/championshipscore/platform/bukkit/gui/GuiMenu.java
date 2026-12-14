package ink.ziip.championshipscore.platform.bukkit.gui;

import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.*;
import java.util.function.Consumer;

/** Immutable button layout. Every open gets a new window and connection identity. */
public final class GuiMenu {
    private final Component title;
    private final int size;
    private final Map<Integer, Consumer<InventoryClickEvent>> actions;
    private final Map<Integer, ItemStack> items;
    private Player viewer;
    private Inventory current;

    private GuiMenu(Builder b) {
        title = b.title;
        size = b.size;
        actions = Map.copyOf(b.actions);
        items = Map.copyOf(b.items);
    }

    public static Builder builder(Component title, int rows) {
        return new Builder(title, rows);
    }

    public static Builder builder(String title, int rows) {
        return builder(RichMessageFormat.component(title), rows);
    }

    public static final class Builder {
        private final Component title;
        private final int size;
        private final Map<Integer, Consumer<InventoryClickEvent>> actions = new HashMap<>();
        private final Map<Integer, ItemStack> items = new HashMap<>();

        private Builder(Component title, int rows) {
            if (rows < 1 || rows > 6)
                throw new IllegalArgumentException("Invalid inventory row count");
            this.title = Objects.requireNonNull(title);
            size = 9 * rows;
        }

        public Builder slot(int index, ItemStack item, Consumer<InventoryClickEvent> action) {
            onClick(index, action);
            items.put(index, item.clone());
            return this;
        }

        public Builder onClick(int index, Consumer<InventoryClickEvent> action) {
            Objects.checkIndex(index, size);
            actions.put(index, Objects.requireNonNull(action));
            return this;
        }

        public GuiMenu build() {
            return new GuiMenu(this);
        }
    }

    public void open(Player player) {
        var holder =
                new MenuLayoutView() {
                    private final Inventory inventory = create(player, this);

                    public Inventory getInventory() {
                        return inventory;
                    }

                    public GuiMenu guiMenu() {
                        return GuiMenu.this;
                    }
                };
        player.openInventory(holder.getInventory());
    }

    public Inventory create(Player player, MenuLayoutView holder) {
        Inventory inventory = Bukkit.createInventory(holder, size, title);
        items.forEach((slot, item) -> inventory.setItem(slot, item.clone()));
        bind(player, inventory);
        return inventory;
    }

    void bind(Player player, Inventory inventory) {
        viewer = player;
        current = inventory;
    }

    void close(Inventory inventory) {
        if (inventory == current) {
            current = null;
            viewer = null;
        }
    }

    void dispatch(Inventory top, InventoryClickEvent event) {
        if (top != current
                || viewer == null
                || event.getWhoClicked() != viewer
                || !viewer.isOnline()
                || viewer.getOpenInventory().getTopInventory() != top
                || event.getClickedInventory() != top) return;
        var action = actions.get(event.getRawSlot());
        if (action != null) action.accept(event);
    }
}
