package ink.ziip.championshipscore.core.daily.gui;

import static ink.ziip.championshipscore.core.gui.GuiMenu.clickSound;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.lobby.DailyPlayerSnapshot;
import ink.ziip.championshipscore.core.gui.MenuId;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The first screen players see when they enter the public-play lobby. */
public final class DailyLobbyMenu {
    private static final String MENU_PATH = MenuId.DAILY_LOBBY.path();
    private static final int SIZE = 27;
    private static final int STATS_SLOT = 11;
    private static final int MATCH_SLOT = 13;
    private static final int PARTY_SLOT = 15;
    private static final int SPECTATE_SLOT = 17;
    private static final int CLOSE_SLOT = 22;
    private final DailyManager daily;

    public DailyLobbyMenu(DailyManager daily) {
        this.daily = daily;
    }

    public void open(Player player) {
        LobbyHolder holder = new LobbyHolder(player.getUniqueId());
        GuiConfig.MenuSpec menu = GuiConfig.menu(MENU_PATH, SIZE, "", List.of());
        holder.bindInventory(Bukkit.createInventory(holder, menu.size(), menu.title()));
        refresh(holder);
        player.openInventory(holder.getInventory());
    }

    public void refreshOpenMenus() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder()
                    instanceof LobbyHolder holder) refresh(holder);
        }
    }

    public void click(Player player, int slot, LobbyHolder holder) {
        if (!holder.viewer.equals(player.getUniqueId())) {
            player.closeInventory();
            return;
        }
        if (slot == holder.layout.control("close")) {
            player.closeInventory();
            return;
        }
        if (slot == holder.layout.control("statistics")) {
            daily.display().openStatsMenu(player);
            clickSound(player, 1.15F);
        } else if (slot == holder.layout.control("matchmaking")) {
            daily.display().openMatchMenu(player);
            clickSound(player, 1.2F);
        } else if (slot == holder.layout.control("party")) {
            daily.display().openPartyMenu(player);
            clickSound(player, 1.1F);
        } else if (slot == holder.layout.control("spectate")) {
            daily.display().openSpectateMenu(player);
            clickSound(player, 1.3F);
        }
    }

    private void refresh(LobbyHolder holder) {
        Inventory inventory = holder.getInventory();
        holder.clear();

        DailyPlayerSnapshot snapshot = daily.display().snapshot(holder.viewer);
        inventory.setItem(
                holder.layout.control("status"),
                holder.item(
                        "status",
                        null,
                        Map.of(
                                "queue",
                                snapshot.queueState(),
                                "game",
                                snapshot.selectedGame(),
                                "party_size",
                                snapshot.partySize())));
        inventory.setItem(
                holder.layout.control("statistics"), holder.item("statistics", null, Map.of()));
        inventory.setItem(
                holder.layout.control("matchmaking"), holder.item("matchmaking", null, Map.of()));
        inventory.setItem(holder.layout.control("party"), holder.item("party", null, Map.of()));
        inventory.setItem(
                holder.layout.control("spectate"), holder.item("spectate", null, Map.of()));
        inventory.setItem(holder.layout.control("close"), holder.item("close", null, Map.of()));
    }

    public static final class LobbyHolder extends DailyMenuPage {
        private LobbyHolder(UUID viewer) {
            super(
                    viewer,
                    MenuId.DAILY_LOBBY,
                    SIZE,
                    List.of(),
                    List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 18, 19, 20, 21, 22, 23, 24, 25, 26),
                    Map.of(
                            "status",
                            4,
                            "statistics",
                            STATS_SLOT,
                            "matchmaking",
                            MATCH_SLOT,
                            "party",
                            PARTY_SLOT,
                            "spectate",
                            SPECTATE_SLOT,
                            "close",
                            CLOSE_SLOT));
        }
    }
}
