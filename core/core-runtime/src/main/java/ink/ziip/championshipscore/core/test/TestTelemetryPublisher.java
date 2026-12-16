package ink.ziip.championshipscore.core.test;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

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

    public static void publish(RuntimePlugin plugin, ArenaSlot<?> area, Player player, int round) {
        publish(plugin, area, player, round, area.getGameStageEnum().name(), null);
    }

    public static void publish(
            RuntimePlugin plugin,
            ArenaSlot<?> area,
            Player player,
            int round,
            String stage,
            Integer remaining) {
        if (!Boolean.TRUE.equals(CCConfig.TEST_ENABLED) || player == null || area.isDisposed())
            return;
        var sessions = plugin.getTestSessionManager();
        if (sessions == null || !sessions.hasTestLease(player.getName())) return;
        var phase =
                switch (stage) {
                    case "LOADING" -> "PREPARATION";
                    case "STOPPING" -> "END";
                    case "HELD_INTERMISSION" -> "WAITING";
                    default -> stage;
                };
        var game = area.getGameTypeEnum();
        int total =
                area.isFormalEventRun() && plugin.getScheduleManager() != null
                        ? plugin.getScheduleManager().totalRounds(game)
                        : 0;
        var session = sessions.activeSession();
        if (area.isTestRun() && session != null && session.eventPlan() != null)
            total = session.eventPlan().rounds().size();
        TestTelemetryChannel.send(
                plugin,
                true,
                player,
                target -> sessions.hasTestLease(target.getName()),
                "core",
                game.commandName(),
                Objects.toString(area.getGameConfig().getAreaName(), ""),
                phase,
                round,
                area.isManagedSpectator(player),
                stage,
                total >= round ? total : null,
                remaining,
                ServerTickClock.currentTick(),
                stage.equals("COUNTDOWN") && area.freezeMovementDuringCountdown(),
                area.isIntroductionPhase() ? Boolean.TRUE : null);
    }

    public static void schedule(
            RuntimePlugin plugin,
            GameTypeEnum game,
            String map,
            int round,
            int total,
            int remaining) {
        if (!Boolean.TRUE.equals(CCConfig.TEST_ENABLED)) return;
        var sessions = plugin.getTestSessionManager();
        if (sessions == null) return;
        long tick = ServerTickClock.currentTick();
        for (var player : plugin.getServer().getOnlinePlayers()) {
            if (!sessions.hasTestLease(player.getName())) continue;
            boolean spectator =
                    plugin.getGameManager()
                            .getSpectatorManager()
                            .isGameSpectator(player.getUniqueId());
            TestTelemetryChannel.send(
                    plugin,
                    true,
                    player,
                    target -> sessions.hasTestLease(target.getName()),
                    "core",
                    game.commandName(),
                    map,
                    "PREPARATION",
                    round,
                    spectator,
                    "SCHEDULE_COUNTDOWN",
                    total,
                    remaining,
                    tick,
                    false);
        }
    }
}
