package ink.ziip.championshipscore.core.game.spectate;

import ink.ziip.championshipscore.core.command.MainCommand;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorSnapshot;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

record InventorySnapshot(
        ItemStack[] contents, ItemStack[] armor, ItemStack[] extra, SpectatorSnapshot state) {
    static InventorySnapshot capture(Player player) {
        PlayerInventory inventory = player.getInventory();
        return new InventorySnapshot(
                cloneItems(inventory.getContents()),
                cloneItems(inventory.getArmorContents()),
                cloneItems(inventory.getExtraContents()),
                SpectatorSnapshot.capture(player));
    }

    void restoreInventory(Player player) {
        PlayerInventory inventory = player.getInventory();
        inventory.setContents(cloneItems(contents));
        inventory.setArmorContents(cloneItems(armor));
        inventory.setExtraContents(cloneItems(extra));
    }

    void restore(Player player) {
        restoreInventory(player);
        boolean admin = player.hasPermission(MainCommand.ADMIN_PERMISSION);
        player.setGameMode(admin ? state.mode() : GameMode.ADVENTURE);
        restoreFlags(player);
        if (!admin) SpectatorManager.clearLobbyFlags(player);
    }

    void restoreFlags(Player player) {
        state.restoreFlags(player);
        state.effects().restore(player);
    }

    private static ItemStack[] cloneItems(ItemStack[] source) {
        ItemStack[] copy = new ItemStack[source.length];
        for (int i = 0; i < source.length; i++)
            copy[i] = source[i] == null ? null : source[i].clone();
        return copy;
    }
}
