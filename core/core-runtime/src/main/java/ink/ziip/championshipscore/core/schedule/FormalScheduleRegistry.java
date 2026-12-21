package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.start.GameStartRules;
import ink.ziip.championshipscore.core.schedule.riptiderush.RiptideRushScheduleManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** The same finale registry and topology drive command selection and schedule construction. */
final class FormalScheduleRegistry {
    private static final Set<GameTypeEnum> ORDINARY;

    static {
        var ordinary = EnumSet.allOf(GameTypeEnum.class);
        ordinary.remove(GameTypeEnum.MineHunt);
        ordinary.removeAll(FinaleGameRegistry.gameTypes());
        ORDINARY = Collections.unmodifiableSet(ordinary);
    }

    static Set<GameTypeEnum> supportedGames() {
        return ORDINARY;
    }

    static Map<GameTypeEnum, FormalSchedule> create(RuntimePlugin plugin, ScheduleManager owner) {
        var schedules = new EnumMap<GameTypeEnum, FormalSchedule>(GameTypeEnum.class);
        for (var game : ORDINARY) {
            FormalSchedule schedule =
                    switch (GameStartRules.topology(game)) {
                        case PAIRED_COPIES -> new PairedSchedule(plugin, owner, game);
                        case MULTI_TEAM ->
                                game == GameTypeEnum.RiptideRush
                                        ? new RiptideRushScheduleManager(plugin, owner)
                                        : new RoundSchedule(plugin, owner, game);
                        case PAIRED_FINAL ->
                                throw new IllegalStateException(
                                        "Finale in ordinary schedule registry: " + game.name());
                    };
            schedules.put(game, schedule);
        }
        return Collections.unmodifiableMap(schedules);
    }

    private FormalScheduleRegistry() {}
}
