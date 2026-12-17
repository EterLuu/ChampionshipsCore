package ink.ziip.championshipscore.games.bingo.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.games.bingo.card.BingoCard;
import ink.ziip.championshipscore.games.bingo.game.BingoRound;
import ink.ziip.championshipscore.games.bingo.gui.BingoCardMapRenderer;
import ink.ziip.championshipscore.games.bingo.gui.CardMapItem;
import ink.ziip.championshipscore.games.bingo.util.BingoTeamAdapter;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.BingoCardSelection;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.BingoMapCard;
import ink.ziip.championshipscore.platform.bukkit.map.PacketMapSender;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/** The roster selects the card. A spectator may inspect a team without joining it. */
final class BingoCardViews {
    private final Map<ChampionshipTeam, BingoMapCard> teams = new HashMap<>();
    private final Map<UUID, BingoMapCard> personal = new HashMap<>();
    private final List<BingoMapCard> cards = new ArrayList<>();
    private final PacketMapSender sender;
    private BingoMapCard aggregate;
    private BingoCardSelection<ChampionshipTeam> selection = new BingoCardSelection<>(List.of());

    BingoCardViews() {
        this(PacketMapSender.PACKET_EVENTS);
    }

    BingoCardViews(PacketMapSender sender) {
        this.sender = sender;
    }

    BingoMapCard allocate(BingoCardMapRenderer renderer) {
        var card = new BingoMapCard(renderer::render, sender);
        cards.add(card);
        return card;
    }

    private BingoMapCard create(BingoRound round, BingoCard face, ChampionshipTeam team) {
        return allocate(
                new BingoCardMapRenderer(
                        face,
                        team == null ? null : BingoTeamAdapter.id(team),
                        team == null ? null : BingoTeamAdapter.color(team),
                        0,
                        round,
                        team));
    }

    void bind(BingoRound round) {
        release();
        try {
            aggregate = create(round, round.card(), null);
            selection = new BingoCardSelection<>(round.teams());
            for (var team : round.teams()) {
                var card = create(round, round.cardFor(team).orElseThrow(), team);
                teams.put(team, card);
                round.setMapItem(team, CardMapItem.create(card.id(), team));
                if (!round.isDifferential()) continue;
                for (var id : team.getMembers()) {
                    var individual =
                            create(round, round.cardForPlayer(id, team).orElseThrow(), team);
                    personal.put(id, individual);
                    round.setPlayerMapItem(id, CardMapItem.create(individual.id(), team));
                }
            }
        } catch (RuntimeException | Error failure) {
            release();
            throw failure;
        }
    }

    void push(Player viewer, ChampionshipTeam team) {
        var card =
                team == null
                        ? spectatorView(viewer.getUniqueId())
                        : personal.getOrDefault(viewer.getUniqueId(), teams.get(team));
        if (card != null) card.push(viewer);
    }

    private BingoMapCard spectatorView(UUID id) {
        return teams.getOrDefault(selection.team(id), aggregate);
    }

    ChampionshipTeam selectedTeam(UUID id) {
        return selection.team(id);
    }

    void cycle(UUID id) {
        selection.next(id);
    }

    void resetSelection(UUID id) {
        selection.reset(id);
    }

    ItemStack spectatorCard(Player viewer) {
        UUID id = viewer.getUniqueId();
        var card = spectatorView(id);
        if (card == null) return null;
        card.push(viewer);
        return CardMapItem.create(card.id(), selection.team(id), true);
    }

    void forget(UUID id) {
        cards.forEach(c -> c.forget(id));
    }

    void release() {
        cards.forEach(BingoMapCard::close);
        cards.clear();
        teams.clear();
        personal.clear();
        aggregate = null;
        selection = new BingoCardSelection<>(List.of());
    }
}
