package ink.ziip.championshipscore.platform.bukkit.gui;

import com.destroystokyo.paper.profile.PlayerProfile;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.shared.presentation.InventoryItemTemplate;
import ink.ziip.championshipscore.shared.presentation.PlayerListPresentation;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** A read-only player list bound to one connection, owner and admission snapshot. */
public final class PlayerListMenu {
    private PlayerListMenu() {}

    public record Target(UUID uuid, Map<String, ?> values) {
        public Target {
            java.util.Objects.requireNonNull(uuid);
            values = Map.copyOf(values);
        }
    }

    public static void open(
            Plugin plugin,
            Player viewer,
            Object owner,
            PlayerListPresentation presentation,
            BooleanSupplier admitted,
            Supplier<List<Target>> targets,
            Consumer<UUID> select) {
        open(plugin, viewer, owner, presentation, Map.of(), admitted, targets, select);
    }

    public static void open(
            Plugin plugin,
            Player viewer,
            Object owner,
            PlayerListPresentation presentation,
            Map<String, String> values,
            BooleanSupplier admitted,
            Supplier<List<Target>> targets,
            Consumer<UUID> select) {
        if (!connected(viewer) || !admitted.getAsBoolean()) return;
        var holder =
                new Holder(plugin, viewer, owner, presentation, values, admitted, targets, select);
        holder.inventory =
                Bukkit.createInventory(
                        holder,
                        presentation.layout().size(),
                        InventoryItems.text(presentation.title(), values));
        holder.refresh();
        viewer.openInventory(holder.inventory);
    }

    public static boolean owns(Inventory inventory) {
        return inventory.getHolder(false) instanceof Holder;
    }

    public static boolean owns(Inventory inventory, Object owner) {
        return inventory.getHolder(false) instanceof Holder holder && holder.owner == owner;
    }

    /** Call only for a cancelled click; the original owner receives selection directly. */
    public static boolean click(Player player, Inventory inventory, int slot) {
        if (!(inventory.getHolder(false) instanceof Holder holder)) return false;
        if (holder.viewer != player
                || !connected(player)
                || player.getOpenInventory().getTopInventory() != inventory
                || !holder.admitted.getAsBoolean()) return true;
        String control = holder.controls.get(slot);
        if (control != null) {
            switch (control) {
                case "close" -> player.closeInventory();
                case "previous" -> {
                    holder.page--;
                    holder.refresh();
                }
                case "next" -> {
                    holder.page++;
                    holder.refresh();
                }
                default -> {}
            }
            return true;
        }
        UUID target = holder.rendered.get(slot);
        if (target != null
                && holder.targets.get().stream()
                        .anyMatch(candidate -> candidate.uuid().equals(target))) {
            player.closeInventory();
            if (connected(player) && holder.admitted.getAsBoolean()) holder.select.accept(target);
        }
        return true;
    }

    private static boolean connected(Player viewer) {
        return viewer.isOnline() && Bukkit.getPlayer(viewer.getUniqueId()) == viewer;
    }

    private static final class Holder implements InventoryHolder {
        private final PlatformScheduler scheduler;
        private final Player viewer;
        private final Object owner;
        private final PlayerListPresentation presentation;
        private final Map<String, String> values;
        private final BooleanSupplier admitted;
        private final Supplier<List<Target>> targets;
        private final Consumer<UUID> select;
        private final Map<Integer, UUID> rendered = new HashMap<>();
        private final Map<Integer, String> controls = new HashMap<>();
        private Inventory inventory;
        private int page;

        private Holder(
                Plugin plugin,
                Player viewer,
                Object owner,
                PlayerListPresentation presentation,
                Map<String, String> values,
                BooleanSupplier admitted,
                Supplier<List<Target>> targets,
                Consumer<UUID> select) {
            scheduler = new PlatformScheduler(plugin);
            this.viewer = viewer;
            this.owner = java.util.Objects.requireNonNull(owner);
            this.presentation = presentation;
            this.values = Map.copyOf(values);
            this.admitted = admitted;
            this.targets = targets;
            this.select = select;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        private void applySkin(int slot, UUID id, ItemStack item) {
            Player target = Bukkit.getPlayer(id);
            if (target == null) return;
            if (Bukkit.isOwnedByCurrentRegion(target)) {
                setSkin(item, target.getPlayerProfile());
                return;
            }
            // Capture on the target region. The viewer may close or page away in the meantime.
            scheduler.runEntity(
                    target,
                    () -> {
                        var profile = target.getPlayerProfile().clone();
                        scheduler.runEntity(
                                viewer,
                                () -> {
                                    if (!connected(viewer)
                                            || viewer.getOpenInventory().getTopInventory()
                                                    != inventory
                                            || !id.equals(rendered.get(slot))
                                            || Bukkit.getPlayer(id) != target
                                            || !admitted.getAsBoolean()) return;
                                    var current = inventory.getItem(slot);
                                    if (current == null
                                            || current.getType() != Material.PLAYER_HEAD) return;
                                    setSkin(current, profile);
                                    inventory.setItem(slot, current);
                                });
                    });
        }

        private static void setSkin(ItemStack item, PlayerProfile profile) {
            item.editMeta(SkullMeta.class, skull -> skull.setPlayerProfile(profile));
        }

        private void refresh() {
            inventory.clear();
            rendered.clear();
            controls.clear();
            var entries = List.copyOf(targets.get());
            var layout = presentation.layout();
            page = layout.clampPage(page, entries.size());
            var values = new HashMap<>(this.values);
            values.put("%page%", Integer.toString(page + 1));
            values.put("%pages%", Integer.toString(layout.pageCount(entries.size())));
            values.put("%count%", Integer.toString(entries.size()));
            for (int slot : layout.border())
                inventory.setItem(
                        slot, InventoryItems.render(presentation.items().get("border"), values));
            var slots = layout.pageSlots(page, entries.size());
            if (entries.isEmpty() && values.containsKey("%empty%")) {
                int center = layout.content().get(layout.content().size() / 2);
                inventory.setItem(
                        center,
                        InventoryItems.render(
                                new InventoryItemTemplate(
                                        "GRAY_DYE", values.get("%empty%"), List.of(), false),
                                values));
            }
            for (int i = 0; i < slots.size(); i++) {
                var entry = entries.get(page * layout.content().size() + i);
                var entryValues = new HashMap<String, Object>(this.values);
                entryValues.putAll(entry.values());
                int slot = slots.get(i);
                rendered.put(slot, entry.uuid());
                var item = InventoryItems.render(presentation.items().get("player"), entryValues);
                if (item.getType() == Material.PLAYER_HEAD) applySkin(slot, entry.uuid(), item);
                inventory.setItem(slot, item);
            }
            for (String control : PlayerListPresentation.CONTROLS) {
                if (control.equals("previous") && page == 0
                        || control.equals("next") && page + 1 >= layout.pageCount(entries.size()))
                    continue;
                int slot = layout.control(control);
                inventory.setItem(
                        slot, InventoryItems.render(presentation.items().get(control), values));
                controls.put(slot, control);
            }
        }
    }
}
