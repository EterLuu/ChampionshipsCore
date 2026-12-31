package ink.ziip.championshipscore.games.bingo.mechanics;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.gui.PlayerListMenuConfig;
import ink.ziip.championshipscore.games.bingo.game.BingoRound;
import ink.ziip.championshipscore.games.bingo.runtime.BingoSession;
import ink.ziip.championshipscore.platform.bukkit.gui.PlayerListMenu;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Compass controls use the original Bingo round, team and current gameplay admission. */
public final class BingoCompassListener extends BaseListener {
    public BingoCompassListener(RuntimePlugin plugin) {
        super(plugin);
    }

    private BingoSession bingoAreaOf(Player player) {
        var area = plugin.getGameManager().getBasePlayerArea(player.getUniqueId());
        return area != null && area.activeSession() instanceof BingoSession bingo ? bingo : null;
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_AIR
                && action != Action.LEFT_CLICK_BLOCK
                && action != Action.RIGHT_CLICK_AIR
                && action != Action.RIGHT_CLICK_BLOCK) return;
        if (action == Action.RIGHT_CLICK_BLOCK
                && event.getClickedBlock() != null
                && event.getClickedBlock().getType().isInteractable()) return;
        Player player = event.getPlayer();
        BingoSession area = bingoAreaOf(player);
        if (area == null
                || event.getItem() == null
                || event.getItem().getType() != Material.COMPASS) return;
        var team = plugin.getTeamManager().getTeamByPlayer(player);
        BingoRound round = area.getRound();
        long generation = area.slot().captureGameGeneration();
        if (!area.canUseTeammateCompass(player, team, round, generation)) return;
        event.setCancelled(true);
        openTeleportMenu(player, area, team, round, generation);
    }

    private List<Player> teammates(
            Player viewer,
            BingoSession area,
            ChampionshipTeam team,
            BingoRound round,
            long generation) {
        return team.getMembers().stream()
                .filter(id -> !id.equals(viewer.getUniqueId()))
                .map(Bukkit::getPlayer)
                .filter(java.util.Objects::nonNull)
                .filter(target -> area.canUseTeammateCompass(target, team, round, generation))
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private void openTeleportMenu(
            Player player,
            BingoSession area,
            ChampionshipTeam team,
            BingoRound round,
            long generation) {
        if (teammates(player, area, team, round, generation).isEmpty()) {
            player.sendMessage(noTeammatesMessage());
            return;
        }
        PlayerListMenu.open(
                plugin,
                player,
                area,
                PlayerListMenuConfig.teammates(),
                () -> area.canUseTeammateCompass(player, team, round, generation),
                () ->
                        teammates(player, area, team, round, generation).stream()
                                .map(
                                        target ->
                                                new PlayerListMenu.Target(
                                                        target.getUniqueId(),
                                                        Map.of(
                                                                "%player%",
                                                                formatTeammateLabel(
                                                                        player, target))))
                                .toList(),
                target -> area.teleportToTeammate(player, target, team, round, generation));
    }

    private static String formatTeammateLabel(Player viewer, Player target) {
        if (target.getWorld() == null) return target.getName();
        String dimKey =
                switch (target.getWorld().getEnvironment()) {
                    case NETHER -> "games.Bingo.dim-nether";
                    case THE_END -> "games.Bingo.dim-end";
                    default -> "games.Bingo.dim-overworld";
                };
        String dim = MessageConfig.codeText(dimKey);
        if (viewer.getWorld() != null && viewer.getWorld().equals(target.getWorld())) {
            long dist = Math.round(viewer.getLocation().distance(target.getLocation()));
            return target.getName() + " <subtle>(" + dim + " · " + dist + "m)";
        }
        return target.getName() + " <subtle>(" + dim + ")";
    }

    static Component noTeammatesMessage() {
        return ComponentTemplates.render(
                MessageConfig.codeText("games.Bingo.compass.no-teammates"),
                Map.of(
                        "%message%",
                        LegacyText.component(MapEditorMessages.MAP_EDITOR_BINGO_NO_TEAMMATES)));
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        var inventory = event.getView().getTopInventory();
        if (!PlayerListMenu.owns(inventory)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)
                || event.getClickedInventory() != inventory) return;
        BingoSession area = bingoAreaOf(player);
        if (area != null && PlayerListMenu.owns(inventory, area))
            PlayerListMenu.click(player, inventory, event.getRawSlot());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (PlayerListMenu.owns(event.getView().getTopInventory())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        BingoSession area = bingoAreaOf(event.getPlayer());
        if (area != null) area.cancelTeammateTeleports(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        BingoSession area = bingoAreaOf(event.getPlayer());
        if (area != null
                && area.canUseTeammateCompass(
                        event.getPlayer(),
                        plugin.getTeamManager().getTeamByPlayer(event.getPlayer()),
                        area.getRound(),
                        area.slot().captureGameGeneration())
                && event.getItemDrop().getItemStack().getType() == Material.COMPASS)
            event.setCancelled(true);
    }
}
