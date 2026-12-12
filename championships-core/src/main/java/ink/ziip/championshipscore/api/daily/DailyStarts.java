package ink.ziip.championshipscore.api.daily;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.bingo.execution.RemoteBingoInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.DailyMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.logging.LogText;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Owns temporary teams until the exact selected queue commits into a running session. */
final class DailyStarts {
    private final ChampionshipsCore plugin;
    private final DailyManager daily;
    private final DailySessionRegistry sessions;

    DailyStarts(ChampionshipsCore plugin, DailyManager daily, DailySessionRegistry sessions) {
        this.plugin = plugin;
        this.daily = daily;
        this.sessions = sessions;
    }

    boolean pending(GameTypeEnum game) {
        return pendingStarts.containsKey(game);
    }

    private final Map<GameTypeEnum, PendingDailyStart> pendingStarts =
            new EnumMap<>(GameTypeEnum.class);

    private record PendingDailyStart(
            DailyQueue queue,
            DailyRules rules,
            List<DailyQueue.Group> selected,
            DailyGameAdapter.Attempt attempt) {
        boolean contains(UUID player) {
            return selected.stream().anyMatch(group -> group.players().contains(player));
        }
    }

    void start(DailyQueue queue, DailyRules rules, DailyGameAdapter adapter) {
        List<DailyQueue.Group> selected = queue.select(rules.maxPlayers());
        int playerCount = selected.stream().mapToInt(group -> group.players().size()).sum();
        if (playerCount < rules.minPlayers()
                || !DailyGameRegistry.hasEnoughQueueGroups(queue.game(), selected.size())) {
            return;
        }
        List<Set<UUID>> allocations = DailyTeamAllocator.allocate(selected, rules, queue.game());
        if (allocations.isEmpty()) {
            daily.broadcastDaily(queue.players(), DailyMessages.DAILY_QUEUE_COMPOSITION_FAILED);
            return;
        }

        if (adapter == null || pending(queue.game())) return;
        List<ChampionshipTeam> teams;
        try {
            teams = DailyTeams.create(plugin, allocations);
        } catch (RuntimeException error) {
            plugin.getLogger()
                    .log(
                            java.util.logging.Level.WARNING,
                            MessageConfig.codeText("daily-manager.start-1"),
                            error);
            return;
        }
        var pending =
                new PendingDailyStart(
                        queue, rules, List.copyOf(selected), new DailyGameAdapter.Attempt(teams));
        pendingStarts.put(queue.game(), pending);
        try {
            adapter.start(pending.attempt())
                    .whenComplete(
                            (started, failure) ->
                                    daily.onMain(() -> finishStart(pending, started, failure)));
        } catch (RuntimeException failure) {
            finishStart(pending, null, failure);
        }
    }

    void cancelPendingGroup(GameTypeEnum game, UUID player) {
        var pending = pendingStarts.get(game);
        if (pending != null && pending.contains(player)) cancelStart(pending);
    }

    void cancelPendingStarts() {
        for (var pending : List.copyOf(pendingStarts.values())) cancelStart(pending);
    }

    private void cancelStart(PendingDailyStart pending) {
        var game = pending.queue().game();
        if (!pendingStarts.remove(game, pending)) return;
        pending.attempt().retire();
        if (game == GameTypeEnum.Bingo) daily.bingoVote().cancel();
        rollbackStart(pending);
    }

    private void rollbackStart(PendingDailyStart pending) {
        // Transient team identity is unique to this attempt, including on the same map.
        var instance =
                plugin.getGameManager().getActiveTeamInstance(pending.attempt().teams().getFirst());
        try {
            if (instance instanceof RemoteBingoInstance remote)
                plugin.getRemoteBingoManager()
                        .stopMatch(remote.matchId(), "daily-start-cancelled", false);
            else if (instance != null && instance.getRunMode() == GameRunMode.DAILY)
                instance.abortAndReset();
        } finally {
            plugin.getTeamManager().removeTransientTeams(pending.attempt().teams());
        }
    }

    private void finishStart(
            @NotNull PendingDailyStart pending,
            @Nullable DailyGameAdapter.StartResult started,
            @Nullable Throwable failure) {
        if (pendingStarts.get(pending.queue().game()) != pending) return;
        pendingStarts.remove(pending.queue().game());
        pending.attempt().retire();
        DailyQueue queue = pending.queue();
        DailyRules rules = pending.rules();
        List<ChampionshipTeam> teams = pending.attempt().teams();
        List<DailyQueue.Group> selected = pending.selected();
        if (failure != null) {
            plugin.getLogger()
                    .log(
                            java.util.logging.Level.SEVERE,
                            LogText.formatModuleLog(
                                    "Daily",
                                    MessageConfig.codeText("daily-manager.finish-start-1"),
                                    MessageConfig.codeText(
                                            "daily-manager.finish-start-2", queue.game())),
                            failure);
        }
        if (failure != null
                || started == null
                || started.instance() == null
                || started.instance().isDisposed()
                || started.instance().getGameTypeEnum() != queue.game()
                || started.instance().getRunMode() != GameRunMode.DAILY
                || teams.stream()
                        .anyMatch(
                                team ->
                                        plugin.getGameManager().getActiveTeamInstance(team)
                                                != started.instance())
                || !daily.currentQueue(queue)) {
            rollbackStart(pending);
            if (daily.currentQueue(queue)) {
                queue.countdown(5);
                daily.broadcastDaily(queue.players(), DailyMessages.DAILY_QUEUE_NO_ARENA);
            }
            return;
        }

        Set<UUID> players = new LinkedHashSet<>();
        selected.forEach(group -> players.addAll(group.players()));
        DailySession session =
                new DailySession(
                        UUID.randomUUID(),
                        queue.game(),
                        started.map(),
                        started.instance(),
                        teams,
                        players,
                        System.currentTimeMillis());
        if (!sessions.register(session)) {
            rollbackStart(pending);
            return;
        }
        if (!queue.commit(selected)) {
            sessions.release(session);
            rollbackStart(pending);
            return;
        }
        daily.assigned(session, queue, rules, started, players);
    }
}
