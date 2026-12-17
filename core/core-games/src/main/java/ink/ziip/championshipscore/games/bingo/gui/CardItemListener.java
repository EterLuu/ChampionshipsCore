package ink.ziip.championshipscore.games.bingo.gui;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.presentation.bingo.MessageService;
import ink.ziip.championshipscore.games.bingo.game.BingoRound;
import ink.ziip.championshipscore.games.bingo.runtime.BingoSession;
import ink.ziip.championshipscore.games.bingo.util.BingoTeamAdapter;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Right-clicking a card map opens the read-only detail chest GUI for the holder's team card. */
public final class CardItemListener extends BaseListener {
    private static final long CONSUME_TO_CARD_OPEN_COOLDOWN_MILLIS = 1000L;
    private final Map<UUID, Long> lastConsumedAt = new ConcurrentHashMap<>();

    public CardItemListener(RuntimePlugin plugin) {
        super(plugin);
    }

    @EventHandler
    public void onConsume(PlayerItemConsumeEvent event) {
        var player = event.getPlayer();
        if (bingoAreaOf(player) != null)
            lastConsumedAt.put(player.getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastConsumedAt.remove(event.getPlayer().getUniqueId());
    }

    /** The bingo round the player is participating in or externally spectating, or null. */
    private BingoSession bingoAreaOf(Player player) {
        ArenaSlot<?> area = plugin.getGameManager().getBasePlayerArea(player.getUniqueId());
        if (area == null) {
            area = plugin.getGameManager().getSpectatorManager().areaOf(player.getUniqueId());
        }
        return area != null && area.activeSession() instanceof BingoSession bingoArea
                ? bingoArea
                : null;
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Action a = event.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        if (CardMapItem.CARD_KEY == null) return;
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.FILLED_MAP) return;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return;
        String teamId =
                meta.getPersistentDataContainer()
                        .get(CardMapItem.CARD_KEY, PersistentDataType.STRING);
        if (teamId == null) return;

        if (a == Action.RIGHT_CLICK_BLOCK
                && event.getClickedBlock() != null
                && event.getClickedBlock().getType().isInteractable()) return;
        if (event.getHand() == EquipmentSlot.HAND
                && isOffhandWeapon(event.getPlayer().getInventory().getItemInOffHand().getType()))
            return;

        Player player = event.getPlayer();
        Long lastConsumed = lastConsumedAt.get(player.getUniqueId());
        if (lastConsumed != null
                && System.currentTimeMillis() - lastConsumed
                        < CONSUME_TO_CARD_OPEN_COOLDOWN_MILLIS) {
            event.setCancelled(true);
            return;
        }
        BingoSession bingoArea = bingoAreaOf(player);
        if (bingoArea == null) return;
        BingoRound round = bingoArea.getRound();
        if (round == null) return;

        event.setCancelled(true);

        var msg = MessageService.global();
        if (CardMapItem.SPECTATOR_CARD_ID.equals(teamId)) {
            openSpectatorCard(player, bingoArea);
            return;
        }
        ChampionshipTeam team =
                round.teams().stream()
                        .filter(candidate -> teamId.equals(BingoTeamAdapter.id(candidate)))
                        .findFirst()
                        .orElse(null);
        if (team == null
                || !bingoArea.isGameplayParticipant(player)
                || !team.getMembers().contains(player.getUniqueId())
                || round.mapItem(player.getUniqueId(), team).filter(item::isSimilar).isEmpty())
            return;
        round.cardForPlayer(player.getUniqueId(), team)
                .ifPresent(
                        card ->
                                CardView.open(
                                        player,
                                        card,
                                        round,
                                        msg.component("card.map_name", team.getName()),
                                        BingoTeamAdapter.id(team),
                                        round.parallaxDisplayOrder(team)));
    }

    public static void openSpectatorCard(Player player, BingoSession area) {
        var round = area.getRound();
        if (round == null || !area.slot().isManagedSpectator(player) || round.teams().isEmpty())
            return;
        var team = area.spectatorCardTeam(player.getUniqueId());
        var msg = MessageService.global();
        CardView.open(
                player,
                team == null ? round.card() : round.cardFor(team).orElseThrow(),
                round,
                team == null
                        ? msg.component("card.spectator_map_name")
                        : msg.component("card.map_name", team.getName()),
                team == null ? null : BingoTeamAdapter.id(team),
                team == null ? null : round.parallaxDisplayOrder(team));
    }

    private static boolean isOffhandWeapon(Material m) {
        return switch (m) {
            case SHIELD, TRIDENT, BOW, CROSSBOW -> true;
            default -> false;
        };
    }

    /** The card map is a bound tool, not loot — players cannot drop it. */
    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (CardMapItem.isCard(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
        }
    }

    /** A card that reaches the ground may only be reclaimed by a member of its own team. */
    @EventHandler
    public void onPickup(EntityPickupItemEvent event) {
        ItemStack stack = event.getItem().getItemStack();
        if (CardMapItem.CARD_KEY == null || !CardMapItem.isCard(stack)) return;
        if (!(event.getEntity() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }
        ItemMeta meta = stack.getItemMeta();
        String teamId =
                meta == null
                        ? null
                        : meta.getPersistentDataContainer()
                                .get(CardMapItem.CARD_KEY, PersistentDataType.STRING);
        if (CardMapItem.SPECTATOR_CARD_ID.equals(teamId)) {
            BingoSession bingoArea = bingoAreaOf((Player) event.getEntity());
            if (bingoArea == null
                    || !bingoArea.slot().isManagedSpectator((Player) event.getEntity())) {
                event.setCancelled(true);
            }
            return;
        }
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        var area = bingoAreaOf(player);
        if (teamId == null
                || team == null
                || !teamId.equals(BingoTeamAdapter.id(team))
                || area == null
                || area.getRound() == null
                || !area.isGameplayParticipant(player)
                || area.getRound()
                        .mapItem(player.getUniqueId(), team)
                        .filter(stack::isSimilar)
                        .isEmpty()) {
            event.setCancelled(true);
        }
    }
}
