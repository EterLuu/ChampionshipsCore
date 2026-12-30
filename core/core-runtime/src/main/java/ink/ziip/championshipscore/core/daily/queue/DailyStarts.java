package ink.ziip.championshipscore.core.daily.queue;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.daily.DailyGameAdapter;
import ink.ziip.championshipscore.core.daily.DailyGameRegistry;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.DailyRules;
import ink.ziip.championshipscore.core.daily.DailySession;
import ink.ziip.championshipscore.core.daily.DailySessionRegistry;
import ink.ziip.championshipscore.core.daily.gui.DailyMineHuntMenu;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Owns temporary teams until the exact selected queue commits into a running session. */
public final class DailyStarts {
    private final RuntimePlugin plugin;
    private final DailyManager daily;
    private final DailySessionRegistry sessions;

    public DailyStarts(RuntimePlugin plugin, DailyManager daily, DailySessionRegistry sessions) {
        this.plugin = plugin;
        this.daily = daily;
        this.sessions = sessions;
    }

    private DailyMineHuntPreferences preferences;

    public boolean pending(GameTypeEnum game) {
        return pendingStarts.containsKey(game) || selecting(game);
    }

    public boolean selecting(GameTypeEnum game) {
        return game == GameTypeEnum.MineHunt && preferences != null;
    }

    public int selectionSeconds(UUID player) {
        return preferences == null || preferences.preference(player) == null
                ? -1
                : preferences.seconds();
    }

    public boolean reopenPreferences(Player player) {
        return DailyMineHuntMenu.open(player, preferences);
    }

    private static void refreshMenus(DailyMineHuntPreferences window, Set<UUID> players) {
        for (UUID id : players) {
            var player = Bukkit.getPlayer(id);
            if (player != null) DailyMineHuntMenu.update(player, window);
        }
    }

    public void tickPreferences(DailyQueue queue, DailyRules rules, DailyGameAdapter adapter) {
        var window = preferences;
        if (!selecting(queue.game())) return;
        if (rules == null || adapter == null || !daily.currentQueue(queue)) {
            cancelPreferences();
            return;
        }
        boolean finished = window.tick();
        refreshMenus(window, window.players());
        if (!finished || preferences != window) return;
        preferences = null;
        var selected = window.groups();
        if (!queue.retains(selected)) return;
        launch(queue, rules, adapter, selected, window.teams());
    }

    private void cancelPreferences() {
        var window = preferences;
        if (window == null) return;
        preferences = null;
        window.cancel();
        refreshMenus(window, window.players());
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

    public void start(DailyQueue queue, DailyRules rules, DailyGameAdapter adapter) {
        List<DailyQueue.Group> selected = queue.select(rules);
        int playerCount = selected.stream().mapToInt(group -> group.players().size()).sum();
        if (playerCount < rules.minPlayers()
                || !DailyGameRegistry.hasEnoughQueueGroups(queue.game(), selected.size())) {
            return;
        }
        if (adapter == null || pending(queue.game())) return;
        if (queue.game() == GameTypeEnum.MineHunt) {
            if (playerCount < 2) return;
            var config = GamesConfig.settings(plugin).mineHunt();
            var window =
                    new DailyMineHuntPreferences(
                            selected, rules, config.huntersPerRunner(), config.preferenceSeconds());
            preferences = window;
            daily.display().refreshWaitingBar(queue, rules);
            daily.broadcastDaily(
                    window.players(),
                    MessageConfig.codeText("games.MineHunt.preference-start", window.seconds()));
            for (UUID id : window.players()) {
                var player = Bukkit.getPlayer(id);
                if (player != null) DailyMineHuntMenu.open(player, window);
            }
            return;
        }
        launch(
                queue,
                rules,
                adapter,
                selected,
                DailyTeamAllocator.allocate(selected, rules, queue.game()));
    }

    private void launch(
            DailyQueue queue,
            DailyRules rules,
            DailyGameAdapter adapter,
            List<DailyQueue.Group> selected,
            List<Set<UUID>> allocations) {
        if (allocations.isEmpty()) {
            daily.broadcastDaily(queue.players(), DailyMessages.DAILY_QUEUE_COMPOSITION_FAILED);
            return;
        }

        List<ChampionshipTeam> teams;
        try {
            teams = DailyTeams.create(plugin, queue.game(), allocations);
        } catch (RuntimeException error) {
            plugin.getLogger()
                    .log(
                            java.util.logging.Level.WARNING,
                            MessageConfig.logText("logs.server.daily.temporary-team-tag"),
                            error);
            if (daily.currentQueue(queue)) {
                queue.countdown(5);
                daily.broadcastDaily(queue.players(), DailyMessages.DAILY_QUEUE_NO_ARENA);
            }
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

    public void cancelPendingGroup(GameTypeEnum game, UUID player) {
        if (selecting(game)) {
            var window = preferences;
            var departed = window.leave(player);
            refreshMenus(window, departed);
            if (window.seconds() < 0 && preferences == window) {
                cancelPreferences();
                daily.broadcastDaily(
                        window.players(),
                        MessageConfig.codeText("games.MineHunt.preference-cancelled"));
            }
            return;
        }
        var pending = pendingStarts.get(game);
        if (pending != null && pending.contains(player)) cancelStart(pending);
    }

    public void cancelPendingStarts() {
        cancelPreferences();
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
            if (instance != null && instance.isRemoteExecution())
                instance.remoteDriver().requestStop("daily-start-cancelled", false);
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
                                    MessageConfig.logText("logs.server.daily.start-tag"),
                                    MessageConfig.logText(
                                            "logs.server.daily.start-failed", queue.game())),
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
