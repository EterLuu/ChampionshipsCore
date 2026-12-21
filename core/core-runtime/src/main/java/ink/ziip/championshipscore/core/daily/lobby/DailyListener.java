package ink.ziip.championshipscore.core.daily.lobby;

import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.gui.DailyBingoVoteMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyGameMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyLeaderboardMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyLobbyMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyMineHuntMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyPartyMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyStatsMenu;
import ink.ziip.championshipscore.core.event.SingleGameEndEvent;
import ink.ziip.championshipscore.core.event.TeamGameEndEvent;
import ink.ziip.championshipscore.core.gui.MenuInventory;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;

/** Bukkit boundary for queue safety, menu selection and session settlement. */
public final class DailyListener extends BaseListener {
    private final DailyManager daily;

    public DailyListener(RuntimePlugin plugin, DailyManager daily) {
        super(plugin);
        this.daily = daily;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenu(InventoryClickEvent event) {
        Object holder = event.getView().getTopInventory().getHolder();
        if (!DailyLobbyDisplay.isDailyMenuHolder(holder)) {
            if (DailyLobbyItem.is(event.getCurrentItem()) || DailyLobbyItem.is(event.getCursor()))
                event.setCancelled(true);
            return;
        }
        if (holder instanceof DailyGameMenu.MenuHolder) return;
        Player player = MenuInventory.clickedPlayer(event);
        if (player == null) return;
        int slot = event.getRawSlot();
        if (holder instanceof DailyMineHuntMenu menu) {
            menu.click(player, slot);
            return;
        }
        if (holder instanceof DailyBingoVoteMenu vote) {
            daily.bingoVote().click(player, slot, vote);
            return;
        }
        if (holder instanceof DailyLobbyMenu.LobbyHolder lobby) {
            daily.display().lobbyMenu().click(player, slot, lobby);
            return;
        }
        if (holder instanceof DailyStatsMenu.StatsHolder stats) {
            daily.display().statsMenu().click(player, slot, stats);
            return;
        }
        if (holder instanceof DailyStatsMenu.DetailHolder detail) {
            daily.display().statsMenu().click(player, slot, detail);
            return;
        }
        if (holder instanceof DailyPartyMenu.PartyHolder party) {
            daily.display().partyMenu().click(player, slot, party);
            return;
        }
        if (holder instanceof DailyLeaderboardMenu.LeaderboardHolder leaderboard) {
            daily.display().leaderboardMenu().click(player, slot, leaderboard);
            return;
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuDrag(InventoryDragEvent event) {
        Object holder = event.getView().getTopInventory().getHolder();
        if (DailyLobbyDisplay.isDailyMenuHolder(holder)
                || DailyLobbyItem.is(event.getOldCursor())
                || event.getNewItems().values().stream().anyMatch(DailyLobbyItem::is))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLobbyItemUse(PlayerInteractEvent event) {
        if (!DailyLobbyItem.is(event.getItem())) return;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND
                && (event.getAction() == Action.RIGHT_CLICK_AIR
                        || event.getAction() == Action.RIGHT_CLICK_BLOCK))
            daily.display().openMenu(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLobbyItemDrop(PlayerDropItemEvent event) {
        if (DailyLobbyItem.is(event.getItemDrop().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLobbyItemSwap(PlayerSwapHandItemsEvent event) {
        if (DailyLobbyItem.is(event.getMainHandItem()) || DailyLobbyItem.is(event.getOffHandItem()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onLobbyItemDeath(PlayerDeathEvent event) {
        event.getDrops().removeIf(DailyLobbyItem::is);
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            Player player = event.getEntity();
                            if (player.isOnline()) daily.syncLobbyItem(player);
                        });
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && daily.isQueued(player.getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        daily.handleQuit(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        daily.handleJoin(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEnd(SingleGameEndEvent event) {
        daily.finish(event.getArenaSlot());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTeamEnd(TeamGameEndEvent event) {
        daily.finish(event.getArenaSlot());
    }
}
