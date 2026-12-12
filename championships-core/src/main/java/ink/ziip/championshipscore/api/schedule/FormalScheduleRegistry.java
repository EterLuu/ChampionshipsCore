package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** One registration per ordinary formal game; finales retain their dedicated selection flow. */
final class FormalScheduleRegistry {
    private static final Map<GameTypeEnum, Function<ChampionshipsCore, FormalSchedule>> FACTORIES;

    static {
        var factories =
                new EnumMap<GameTypeEnum, Function<ChampionshipsCore, FormalSchedule>>(
                        GameTypeEnum.class);
        for (var game :
                Set.of(
                        GameTypeEnum.LaserShowdown,
                        GameTypeEnum.SkyWars,
                        GameTypeEnum.SkyBlockle,
                        GameTypeEnum.TNTRun,
                        GameTypeEnum.TGTTOS,
                        GameTypeEnum.BattleBox,
                        GameTypeEnum.ParkourTag,
                        GameTypeEnum.ParkourWarrior,
                        GameTypeEnum.HotyCodyDusky,
                        GameTypeEnum.Bingo,
                        GameTypeEnum.AceRace,
                        GameTypeEnum.BuildMart,
                        GameTypeEnum.RiptideRush,
                        GameTypeEnum.FrostbiteFrenzy,
                        GameTypeEnum.CraftingFeast,
                        GameTypeEnum.IAmNotARobot,
                        GameTypeEnum.FrostbiteConquest,
                        GameTypeEnum.LaserBox)) {
            factories.put(
                    game,
                    plugin ->
                            switch (game) {
                                case BattleBox, ParkourTag, LaserBox ->
                                        new PairedSchedule(plugin, game);
                                case RiptideRush ->
                                        new ink.ziip.championshipscore.api.schedule.riptiderush
                                                .RiptideRushScheduleManager(plugin);
                                default -> new RoundSchedule(plugin, game);
                            });
        }
        FACTORIES = Map.copyOf(factories);
    }

    static Set<GameTypeEnum> supportedGames() {
        return FACTORIES.keySet();
    }

    static Map<GameTypeEnum, FormalSchedule> create(ChampionshipsCore plugin) {
        var schedules = new EnumMap<GameTypeEnum, FormalSchedule>(GameTypeEnum.class);
        FACTORIES.forEach((game, factory) -> schedules.put(game, factory.apply(plugin)));
        return java.util.Collections.unmodifiableMap(schedules);
    }

    private FormalScheduleRegistry() {}
}
