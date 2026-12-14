package ink.ziip.championshipscore.games.placeholder;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.integration.papi.BasePlaceholder;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.spi.game.PlaceholderContributor;

import java.util.List;

public final class GamePlaceholders
        implements PlaceholderContributor<RuntimePlugin, BasePlaceholder> {
    @Override
    public List<BasePlaceholder> create(RuntimePlugin plugin) {
        return List.of(
                new BattleBoxPlaceholder(plugin),
                new ParkourTagPlaceholder(plugin),
                new DragonEggCarnivalPlaceholder(plugin),
                new SkyIslandPlaceholder(plugin, GameModule.SKY_WARS),
                new SkyIslandPlaceholder(plugin, GameModule.SKY_BLOCKLE),
                new LaserShowdownPlaceholder(plugin),
                new TGTTOSPlaceholder(plugin),
                new TNTRunPlaceholder(plugin),
                new ParkourWarriorPlaceholder(plugin),
                new HotyCodyDuskyPlaceholder(plugin),
                new BingoPlaceholder(plugin),
                new CraftingFeastPlaceholder(plugin),
                new BuildMartPlaceholder(plugin),
                new DodgeboltPlaceholder(plugin),
                new AceRacePlaceholder(plugin));
    }
}
