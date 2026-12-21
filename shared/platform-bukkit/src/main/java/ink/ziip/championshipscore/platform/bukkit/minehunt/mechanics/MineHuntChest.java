package ink.ziip.championshipscore.platform.bukkit.minehunt.mechanics;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

/** A per-match, per-player virtual inventory. Never accesses the persistent Ender Chest. */
public final class MineHuntChest implements InventoryHolder {
    private final UUID owner;
    private final Inventory inventory;

    MineHuntChest(UUID owner) {
        this.owner = owner;
        inventory =
                Bukkit.createInventory(this, 27, Component.translatable("container.enderchest"));
    }

    public UUID owner() {
        return owner;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
