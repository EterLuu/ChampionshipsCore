package ink.ziip.championshipscore.core.integration.papi;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.spi.game.PlaceholderContributor;

import java.util.ArrayList;
import java.util.List;

public final class PlaceholderManager extends BaseManager {
    private final PlaceholderContributor<RuntimePlugin, BasePlaceholder> games;
    private final List<BasePlaceholder> registered = new ArrayList<>();

    public PlaceholderManager(
            RuntimePlugin plugin, PlaceholderContributor<RuntimePlugin, BasePlaceholder> games) {
        super(plugin);
        this.games = games;
    }

    @Override
    public void load() {
        var expansions = new ArrayList<>(games.create(plugin));
        expansions.addAll(
                List.of(
                        new ChampionshipPlaceholder(plugin),
                        new VotePlaceholder(plugin),
                        new SchedulePlaceholder(plugin),
                        new LeaderboardPlaceholder(plugin)));
        for (var expansion : expansions) {
            if (expansion.register()) registered.add(expansion);
        }
    }

    @Override
    public void unload() {
        registered.forEach(BasePlaceholder::unregister);
        registered.clear();
    }
}
