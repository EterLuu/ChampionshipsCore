package ink.ziip.championshipscore.core.finale;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.Objects;

public record FinaleOutcome(
        GameTypeEnum game, String championTeam, FinaleResolution resolution, long decidedAt) {
    public FinaleOutcome {
        Objects.requireNonNull(game);
        Objects.requireNonNull(championTeam);
        Objects.requireNonNull(resolution);
    }

    /** Capture the event at admission so a late settlement cannot decide a replacement event. */
    public static String eventId(RuntimePlugin plugin, GameExecutionContext context) {
        if (context.test() || context.runMode() == GameRunMode.DAILY) return null;
        var store = plugin.getEventStateStore();
        var event = store == null ? null : store.load();
        return event == null ? null : event.id();
    }

    public static void record(
            RuntimePlugin plugin,
            String eventId,
            GameTypeEnum game,
            ChampionshipTeam champion,
            FinaleResolution resolution) {
        if (eventId == null || champion == null) return;
        plugin.getEventStateStore()
                .recordFinale(
                        eventId,
                        new FinaleOutcome(
                                game, champion.getName(), resolution, System.currentTimeMillis()));
    }
}
