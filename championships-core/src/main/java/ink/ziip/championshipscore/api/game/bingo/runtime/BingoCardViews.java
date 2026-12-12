package ink.ziip.championshipscore.api.game.bingo.runtime;

import ink.ziip.championshipscore.api.game.bingo.game.BingoRound;
import ink.ziip.championshipscore.api.game.bingo.gui.BingoCardMapRenderer;
import ink.ziip.championshipscore.api.game.bingo.gui.CardMapItem;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;
import org.bukkit.map.MapView;

import java.util.ArrayList;
import java.util.List;

/** Reuse maps by slot. Transient DAILY team objects and past rosters never own map IDs. */
final class BingoCardViews {
    private final List<MapView> views = new ArrayList<>();
    private int used;
    private ItemStack spectator;

    MapView allocate(World world) {
        if (used == views.size()) views.add(Bukkit.createMap(world));
        return views.get(used++);
    }

    void bind(World world, BingoRound round) {
        release();
        spectator = CardMapItem.create(allocate(world), world, round.card(), null, round);
        for (var team : round.teams()) {
            var card = round.cardFor(team).orElseThrow();
            round.setMapItem(team, CardMapItem.create(allocate(world), world, card, team, round));
            if (!round.isDifferential()) continue;
            for (var id : team.getMembers()) {
                var personal = round.cardForPlayer(id, team).orElseThrow();
                round.setPlayerMapItem(
                        id, CardMapItem.create(allocate(world), world, personal, team, round));
            }
        }
    }

    ItemStack spectatorCard() {
        return spectator == null ? null : spectator.clone();
    }

    void release() {
        spectator = null;
        while (used > 0) {
            var view = views.get(--used);
            for (var renderer : List.copyOf(view.getRenderers()))
                if (renderer instanceof BingoCardMapRenderer) view.removeRenderer(renderer);
        }
    }
}
