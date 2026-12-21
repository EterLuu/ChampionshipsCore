package ink.ziip.championshipscore.worker.runtime.bingo;

import ink.ziip.championshipscore.platform.bukkit.bingo.map.BingoCardSelection;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.BingoMapCard;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.TaskImageAtlas;
import ink.ziip.championshipscore.platform.bukkit.map.*;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.worker.presentation.WorkerMenuService;
import ink.ziip.championshipscore.worker.presentation.WorkerPresentationService;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;
import java.util.function.*;

/**
 * Owns the virtual channels and bound card items of one match; role/score decisions stay in the
 * session.
 */
public final class WorkerCards {
    public static final int SPECTATOR_CARD_TEAM = Integer.MIN_VALUE;
    private final NamespacedKey cardKey;
    private final MatchManifest manifest;
    private final Map<Integer, TeamSnapshot> teams;
    private final BiFunction<Integer, UUID, WorkerCardMapRenderer> renderers;
    private final PacketMapSender sender;
    private final Map<Integer, BingoMapCard> cardViews = new HashMap<>();
    private final Map<UUID, BingoMapCard> playerCardViews = new HashMap<>();
    private final BingoCardSelection<Integer> selections;
    private boolean closed;

    public WorkerCards(
            NamespacedKey cardKey,
            MatchManifest manifest,
            BiFunction<Integer, UUID, WorkerCardMapRenderer> renderers,
            PacketMapSender sender) {
        this.cardKey = cardKey;
        this.manifest = manifest;
        this.teams = manifest.teamsById();
        this.renderers = renderers;
        this.sender = sender;
        selections =
                new BingoCardSelection<>(manifest.teams().stream().map(TeamSnapshot::id).toList());
    }

    public void open(
            Player player, PlayerSnapshot snapshot, int selectedTeamId, WorkerBoard board) {
        boolean aggregate =
                snapshot.role() == ParticipantRole.SPECTATOR
                        && SPECTATOR_CARD_TEAM == selectedTeamId;
        int viewedTeam =
                snapshot.role() == ParticipantRole.PLAYER ? snapshot.teamId() : selectedTeamId;
        if (!aggregate && !teams.containsKey(viewedTeam)) return;
        var view =
                board.view(
                        aggregate ? null : viewedTeam,
                        snapshot.role() == ParticipantRole.PLAYER ? snapshot.uuid() : null);
        WorkerMenuService.openCard(
                player,
                manifest,
                view,
                aggregate ? message("card.spectator_map_name") : cardTitle(viewedTeam),
                aggregate ? null : viewedTeam);
    }

    public static boolean canPickUp(PlayerSnapshot member, int teamId) {
        return member.role() == ParticipantRole.SPECTATOR
                ? teamId == SPECTATOR_CARD_TEAM
                : Integer.valueOf(teamId).equals(member.teamId());
    }

    public Integer boundCardTeam(ItemStack item) {
        if (item == null || item.getType() != Material.FILLED_MAP) return null;
        String value =
                item.getItemMeta()
                        .getPersistentDataContainer()
                        .get(cardKey, PersistentDataType.STRING);
        if (value == null) return null;
        String prefix = manifest.matchId() + ":";
        if (!value.startsWith(prefix)) return null;
        if (value.equals(prefix + "spectator")) return SPECTATOR_CARD_TEAM;
        try {
            int teamId = Integer.parseInt(value.substring(prefix.length()));
            return teams.containsKey(teamId) ? teamId : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    synchronized void createViews() {
        if (closed || !cardViews.isEmpty()) return;
        TaskImageAtlas.ensureLoaded();
        try {
            for (var team : manifest.teams()) cardViews.put(team.id(), create(team.id(), null));
            cardViews.put(SPECTATOR_CARD_TEAM, create(null, null));
            if (manifest.scoring().variant().remix() == BingoRemix.DIFFERENTIAL) {
                for (var member : manifest.participants())
                    if (member.role() == ParticipantRole.PLAYER)
                        playerCardViews.put(member.uuid(), create(member.teamId(), member.uuid()));
            }
        } catch (RuntimeException | Error failure) {
            release();
            throw failure;
        }
    }

    private BingoMapCard create(Integer team, UUID viewer) {
        return new BingoMapCard(renderers.apply(team, viewer)::render, sender);
    }

    private void release() {
        cardViews.values().forEach(BingoMapCard::close);
        playerCardViews.values().forEach(BingoMapCard::close);
        cardViews.clear();
        playerCardViews.clear();
    }

    public synchronized void closeViews() {
        closed = true;
        release();
    }

    public synchronized void forget(UUID id) {
        cardViews.values().forEach(c -> c.forget(id));
        var personal = playerCardViews.get(id);
        if (personal != null) personal.forget(id);
    }

    private synchronized BingoMapCard card(int team, UUID id) {
        return playerCardViews.getOrDefault(id, cardViews.get(team));
    }

    public void push(Player viewer, PlayerSnapshot role) {
        BingoMapCard view;
        synchronized (this) {
            view =
                    role.role() == ParticipantRole.SPECTATOR
                            ? cardViews.get(selectedTeam(role.uuid()))
                            : card(role.teamId(), role.uuid());
        }
        if (view != null) view.push(viewer);
    }

    public void ensureCard(Player player, int teamId) {
        var view = card(teamId, player.getUniqueId());
        if (view == null) return;
        view.push(player);
        for (ItemStack item : player.getInventory().getContents()) {
            if (Integer.valueOf(teamId).equals(boundCardTeam(item))
                    && item.getItemMeta() instanceof MapMeta meta
                    && meta.hasMapId()
                    && meta.getMapId() == view.id()) return;
        }
        ItemStack card = item(view, cardTitle(teamId), manifest.matchId() + ":" + teamId);
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (offhand == null || offhand.getType().isAir())
            player.getInventory().setItemInOffHand(card);
        else if (!player.getInventory().addItem(card).isEmpty())
            player.getWorld().dropItemNaturally(player.getLocation(), card);
    }

    Component cardTitle(int teamId) {
        TeamSnapshot team = teams.get(teamId);
        return message("card.map_name", "{0}", team == null ? "" : team.name());
    }

    public int selectedTeam(UUID id) {
        return Objects.requireNonNullElse(selections.team(id), SPECTATOR_CARD_TEAM);
    }

    public void cycle(UUID id) {
        selections.next(id);
    }

    public void resetSelection(UUID id) {
        selections.reset(id);
    }

    public ItemStack spectatorCardItem(Player viewer) {
        int team = selectedTeam(viewer.getUniqueId());
        BingoMapCard view;
        synchronized (this) {
            view = cardViews.get(team);
        }
        if (view == null) return null;
        view.push(viewer);
        return item(
                view,
                team == SPECTATOR_CARD_TEAM ? message("card.spectator_map_name") : cardTitle(team),
                manifest.matchId() + ":spectator");
    }

    private ItemStack item(BingoMapCard view, Component title, String binding) {
        ItemStack card = new ItemStack(Material.FILLED_MAP);
        VirtualMaps.bindMapId(card, view.id());
        card.editMeta(
                MapMeta.class,
                meta -> {
                    meta.displayName(
                            title.decoration(
                                    net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
                    meta.lore(
                            List.of(
                                    message("card.map_hint")
                                            .decoration(
                                                    net.kyori.adventure.text.format.TextDecoration
                                                            .ITALIC,
                                                    false)));
                    meta.getPersistentDataContainer()
                            .set(cardKey, PersistentDataType.STRING, binding);
                });
        return card;
    }

    private Component message(String key, String... replacements) {
        return WorkerPresentationService.message(
                manifest.runtimeRules().presentation(), key, replacements);
    }
}
