package ink.ziip.championshipscore.games.prepare.gui;

import ink.ziip.championshipscore.core.config.message.ConfiguredGui;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.setup.StudioMapCatalog;
import ink.ziip.championshipscore.core.gui.MenuId;
import ink.ziip.championshipscore.core.gui.MenuInventory;
import ink.ziip.championshipscore.games.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;

import java.util.*;

public final class GameStudioHubGui {
    private static final String PATH = MenuId.MAP_EDITOR_STUDIO_HUB.path();

    private GameStudioHubGui() {}

    public static final class Holder implements MenuInventory {
        private final UUID owner;
        private final Inventory inventory;

        Holder(Player player) {
            owner = player.getUniqueId();
            var menu = GuiConfig.menu(PATH, 54, "", List.of());
            inventory = Bukkit.createInventory(this, menu.size(), menu.title());
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    static int slot(GameTypeEnum game) {
        int i = game.ordinal();
        return 10 + 9 * (i / 7) + i % 7;
    }

    public static void open(PrepareSessionManager manager, Player player) {
        var holder = new Holder(player);
        var plugin = manager.getPlugin();
        for (var game : GameTypeEnum.values()) {
            if (!ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.isTemplateManaged(
                    game)) continue;
            var counts = StudioMapCatalog.counts(plugin, game);
            var display = MessageConfig.gameDisplay(game);
            var name = Component.text(display.name(), TextColor.fromHexString(display.color()));
            holder.inventory.setItem(
                    slot(game),
                    ConfiguredGui.item(
                            PATH + ".items.game",
                            plugin.getGameManager().isGameEnabled(game) ? "enabled" : "disabled",
                            Map.of(
                                    "game",
                                    name,
                                    "ready",
                                    counts.ready(),
                                    "drafts",
                                    counts.drafts()),
                            Material.matchMaterial(display.material()),
                            name,
                            List.of(),
                            false));
        }
        player.openInventory(holder.inventory);
    }

    public static void handleClick(
            PrepareSessionManager manager,
            InventoryClickEvent event,
            Player player,
            Holder holder) {
        event.setCancelled(true);
        if (event.getClickedInventory() != holder.inventory
                || !holder.owner.equals(player.getUniqueId())
                || !player.hasPermission("cc.admin")) return;
        for (var game : GameTypeEnum.values())
            if (ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.isTemplateManaged(game)
                    && slot(game) == event.getRawSlot()) {
                manager.openAreaListGui(player, game);
                return;
            }
    }
}
