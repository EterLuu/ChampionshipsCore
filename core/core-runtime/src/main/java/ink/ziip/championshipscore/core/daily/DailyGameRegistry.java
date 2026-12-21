package ink.ziip.championshipscore.core.daily;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.daily.adapter.BingoDailyGameAdapter;
import ink.ziip.championshipscore.core.daily.adapter.DragonEggCarnivalDailyGameAdapter;
import ink.ziip.championshipscore.core.daily.adapter.MultiTeamDailyGameAdapter;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/** One entry binds configuration, minimum queue groups and the per-plugin launch adapter. */
public final class DailyGameRegistry {
    private record Entry(
            int minimumGroups, BiFunction<RuntimePlugin, GameTypeEnum, DailyGameAdapter> factory) {}

    private static final Map<GameTypeEnum, Entry> GAMES =
            Map.of(
                    GameTypeEnum.CraftingFeast,
                    multiTeam(2),
                    GameTypeEnum.MineHunt,
                    new Entry(
                            1,
                            (plugin, game) ->
                                    new DailyGameAdapter() {
                                        public GameTypeEnum game() {
                                            return game;
                                        }

                                        private DailyGameAdapter target() {
                                            return (DailyGameAdapter)
                                                    plugin.getGameManager().getAreaManager(game);
                                        }

                                        public int availableSlots() {
                                            var adapter = target();
                                            return adapter == null ? 0 : adapter.availableSlots();
                                        }

                                        public java.util.concurrent.CompletionStage<StartResult>
                                                start(Attempt request) {
                                            return target().start(request);
                                        }
                                    }),
                    GameTypeEnum.Bingo,
                    new Entry(2, (plugin, game) -> new BingoDailyGameAdapter(plugin)),
                    GameTypeEnum.AceRace,
                    multiTeam(1),
                    GameTypeEnum.DragonEggCarnival,
                    new Entry(2, (plugin, game) -> new DragonEggCarnivalDailyGameAdapter(plugin)),
                    GameTypeEnum.ParkourWarrior,
                    multiTeam(1),
                    GameTypeEnum.LaserShowdown,
                    multiTeam(1));

    private DailyGameRegistry() {}

    private static Entry multiTeam(int minimumGroups) {
        return new Entry(minimumGroups, MultiTeamDailyGameAdapter::new);
    }

    public static Set<GameTypeEnum> supportedGames() {
        return GAMES.keySet();
    }

    public static boolean hasEnoughQueueGroups(GameTypeEnum game, int groups) {
        var entry = GAMES.get(game);
        return entry != null && groups >= entry.minimumGroups();
    }

    static Map<GameTypeEnum, DailyGameAdapter> create(RuntimePlugin plugin) {
        var adapters = new EnumMap<GameTypeEnum, DailyGameAdapter>(GameTypeEnum.class);
        GAMES.forEach((game, entry) -> adapters.put(game, entry.factory().apply(plugin, game)));
        return Map.copyOf(adapters);
    }
}
