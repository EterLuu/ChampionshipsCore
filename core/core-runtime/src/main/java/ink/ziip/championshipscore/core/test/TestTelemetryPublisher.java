package ink.ziip.championshipscore.core.test;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel;

import org.bukkit.entity.Player;

import java.util.Objects;

public final class TestTelemetryPublisher {
    private TestTelemetryPublisher() {}

    public static void lobby(RuntimePlugin plugin, String phase) {
        if (!Boolean.TRUE.equals(CCConfig.TEST_ENABLED) || plugin.getTestSessionManager() == null)
            return;
        var sessions = plugin.getTestSessionManager();
        var session = sessions.activeSession();
        if (session == null || session.state() != TestSessionState.READY) return;
        var plan = session.plan();
        var event = session.eventPlan();
        if (plan == null && event == null) return;
        String game = event == null ? plan.target() : event.rounds().getFirst().game();
        String map = event == null ? plan.map() : event.rounds().getFirst().map();
        for (var seat : session.roster().snapshot()) {
            if (seat.occupantType() != TestRoster.OccupantType.BOT) continue;
            Player player = plugin.getServer().getPlayer(seat.occupantUuid());
            TestTelemetryChannel.send(
                    plugin,
                    Boolean.TRUE.equals(CCConfig.TEST_ENABLED),
                    player,
                    target -> sessions.hasTestLease(target.getName()),
                    "core",
                    game,
                    Objects.toString(map, ""),
                    phase,
                    1,
                    false);
        }
    }

    public static void publish(
            RuntimePlugin plugin, BaseGameInstance area, Player player, int round) {
        if (!Boolean.TRUE.equals(CCConfig.TEST_ENABLED)
                || player == null
                || plugin.getTestSessionManager() == null
                || area.isDisposed()) return;
        var phase =
                switch (area.getGameStageEnum()) {
                    case LOADING, PREPARATION -> "PREPARATION";
                    case STOPPING, END -> "END";
                    default -> area.getGameStageEnum().name();
                };
        TestTelemetryChannel.send(
                plugin,
                Boolean.TRUE.equals(CCConfig.TEST_ENABLED),
                player,
                target -> plugin.getTestSessionManager().hasTestLease(target.getName()),
                "core",
                area.getGameTypeEnum().commandName(),
                Objects.toString(area.getGameConfig().getAreaName(), ""),
                phase,
                round,
                area.isManagedSpectator(player));
    }
}
