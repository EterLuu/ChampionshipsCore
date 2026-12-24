package ink.ziip.championshipscore.core.test;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.entity.Player;

import java.util.Objects;

public final class TestTelemetryPublisher {
    private static final String LOBBY_GAME_SENTINEL = "event";
    private static final String LOBBY_MAP_SENTINEL = "lobby";

    private TestTelemetryPublisher() {}

    public static void lobby(RuntimePlugin plugin, String phase) {
        publishFormalBotLobbyAll(plugin, phase);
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

    /** A held bot can reconnect without any assignment to the live finale arena. */
    public static boolean replayActiveFinale(RuntimePlugin plugin, Player player) {
        var games = plugin.getGameManager();
        if (games == null || !isAuthorizedFormalBot(plugin, player)) return false;
        for (var game : FinaleGameRegistry.gameTypes()) {
            var manager = games.getAreaManager(game);
            if (manager == null) continue;
            for (var area : manager.getRuntimeInstances()) {
                if (!area.isDisposed()
                        && area.isFormalEventRun()
                        && area.getGameStageEnum() != GameStageEnum.WAITING) {
                    publish(plugin, area, player, 1);
                    return true;
                }
            }
        }
        return false;
    }

    public static void replayFormalBotLobby(RuntimePlugin plugin, Player player, String phase) {
        if (plugin == null || player == null || !isAuthorizedFormalBot(plugin, player)) return;
        TestTelemetryChannel.sendBotState(
                plugin,
                player,
                target -> isAuthorizedFormalBot(plugin, target),
                "core",
                LOBBY_GAME_SENTINEL,
                LOBBY_MAP_SENTINEL,
                phase,
                1,
                false,
                phase,
                null,
                null,
                ServerTickClock.currentTick(),
                false,
                null);
    }

    public static void publishFormalBotLobbyAll(RuntimePlugin plugin, String phase) {
        if (plugin == null || !plugin.hasOnlineFormalBots()) return;
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (!isAuthorizedFormalBot(plugin, player)) continue;
            dispatchEntity(plugin, player, () -> replayFormalBotLobby(plugin, player, phase));
        }
    }

    private static void dispatchEntity(RuntimePlugin plugin, Player player, Runnable action) {
        if (plugin == null || player == null) return;
        try {
            if (plugin.getServer().isOwnedByCurrentRegion(player)) {
                action.run();
                return;
            }
            player.getScheduler()
                    .run(
                            plugin,
                            ignored -> {
                                if (player.isOnline()) action.run();
                            },
                            null);
        } catch (Throwable fallback) {
            action.run();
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
        if (plugin == null || player == null || area.isDisposed()) return;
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
        var sessions = plugin.getTestSessionManager();
        var session = sessions == null ? null : sessions.activeSession();
        if (area.isTestRun() && session != null && session.eventPlan() != null)
            total = session.eventPlan().rounds().size();
        Integer totalRounds = total >= round ? total : null;
        long tick = ServerTickClock.currentTick();
        boolean spectator = area.isManagedSpectator(player);
        boolean frozen = stage.equals("COUNTDOWN") && area.freezeMovementDuringCountdown();
        Boolean intro = area.isIntroductionPhase() ? Boolean.TRUE : null;
        String map = Objects.toString(area.getGameConfig().getAreaName(), "");

        if (Boolean.TRUE.equals(CCConfig.TEST_ENABLED)
                && sessions != null
                && sessions.hasTestLease(player.getName())) {
            TestTelemetryChannel.send(
                    plugin,
                    true,
                    player,
                    target -> sessions.hasTestLease(target.getName()),
                    "core",
                    game.commandName(),
                    map,
                    phase,
                    round,
                    spectator,
                    stage,
                    totalRounds,
                    remaining,
                    tick,
                    frozen,
                    intro);
        }

        if (!area.isTestRun() && isAuthorizedFormalBot(plugin, player)) {
            boolean finale = area.isFormalEventRun() && FinaleGameRegistry.isRegistered(game);
            // Release broadcasts one lobby frame to the full roster, including bots held outside
            // the arena.
            if (finale && "WAITING".equals(stage)) return;
            boolean participant =
                    finale
                            && area.getGameTeams()
                                    .contains(
                                            plugin.getTeamManager()
                                                    .getTeamByPlayer(player.getUniqueId()));
            boolean held = finale && !participant;
            TestTelemetryChannel.sendBotState(
                    plugin,
                    player,
                    target -> isAuthorizedFormalBot(plugin, target),
                    "core",
                    game.commandName(),
                    map,
                    held ? "WAITING" : phase,
                    round,
                    finale ? held : spectator,
                    held ? "HELD_INTERMISSION" : stage,
                    totalRounds,
                    held ? null : remaining,
                    tick,
                    !held && frozen,
                    held ? null : intro,
                    finale ? true : null,
                    finale ? participant : null);
        }
    }

    public static void schedule(
            RuntimePlugin plugin,
            GameTypeEnum game,
            String map,
            int round,
            int total,
            int remaining) {
        schedule(plugin, game, map, round, total, remaining, null);
    }

    public static void schedule(
            RuntimePlugin plugin,
            GameTypeEnum game,
            String map,
            int round,
            int total,
            int remaining,
            EventRoster finalists) {
        if (plugin == null) return;
        boolean testEnabled = Boolean.TRUE.equals(CCConfig.TEST_ENABLED);
        var sessions = plugin.getTestSessionManager();
        boolean formalBotsOnline = plugin.hasOnlineFormalBots();
        if (!testEnabled && !formalBotsOnline) return;
        long tick = ServerTickClock.currentTick();
        for (var player : plugin.getServer().getOnlinePlayers()) {
            boolean leased =
                    testEnabled && sessions != null && sessions.hasTestLease(player.getName());
            boolean formalBot = formalBotsOnline && isAuthorizedFormalBot(plugin, player);
            if (!leased && !formalBot) continue;
            boolean spectator =
                    plugin.getGameManager() != null
                            && plugin.getGameManager()
                                    .getSpectatorManager()
                                    .isGameSpectator(player.getUniqueId());
            if (leased) {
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
            if (formalBot) {
                boolean held = finalists != null && !finalists.includes(player.getUniqueId());
                TestTelemetryChannel.sendBotState(
                        plugin,
                        player,
                        target -> isAuthorizedFormalBot(plugin, target),
                        "core",
                        game.commandName(),
                        map,
                        held ? "WAITING" : "PREPARATION",
                        round,
                        finalists != null ? held : spectator,
                        held ? "HELD_INTERMISSION" : "SCHEDULE_COUNTDOWN",
                        total,
                        held ? null : Integer.valueOf(remaining),
                        tick,
                        false,
                        null,
                        finalists == null ? null : true,
                        finalists == null ? null : !held);
            }
        }
    }

    static boolean isAuthorizedFormalBot(RuntimePlugin plugin, Player player) {
        if (plugin == null || player == null || !plugin.isFormalBot(player.getUniqueId()))
            return false;
        var teams = plugin.getTeamManager();
        if (teams == null) return false;
        ChampionshipTeam team = teams.getTeamByPlayer(player.getUniqueId());
        if (team == null) return false;
        if (teams.isTransientTeam(team)) return true;
        return team.isBotTeam();
    }
}
