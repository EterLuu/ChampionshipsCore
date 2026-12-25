package ink.ziip.championshipscore.core.rank;

import static ink.ziip.championshipscore.core.rank.RankStandings.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.database.rank.RankDao;
import ink.ziip.championshipscore.core.database.rank.RankDaoImpl;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.core.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.core.redis.sync.DatabaseSyncDomain;
import ink.ziip.championshipscore.core.util.concurrent.LifecycleTasks;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

public class RankManager extends BaseManager {
    private record Rankings(
            Map<GameTypeEnum, Integer> order,
            List<PlayerPointEntry> entries,
            RankStandings standings,
            String teamText,
            String playerText) {
        private static final Rankings EMPTY =
                new Rankings(Map.of(), List.of(), RankStandings.EMPTY, "", "");

        Rankings withOrder(Map<GameTypeEnum, Integer> updated) {
            return new Rankings(updated, entries, standings, teamText, playerText);
        }
    }

    private volatile Rankings rankings = Rankings.EMPTY;
    private final RankDao rankDao;
    private final BukkitScheduler scheduler = Bukkit.getScheduler();
    private final LifecycleTasks rankTasks = new LifecycleTasks("cc-rank-database", 4096);
    private final AtomicBoolean periodicRefreshPending = new AtomicBoolean();
    private static final long RECONCILE_NANOS = java.util.concurrent.TimeUnit.MINUTES.toNanos(1);
    // Changes and cache publication are serialized by rankTasks. A queued rebuild can therefore
    // absorb a burst of committed writes, including a retry immediately before reconciliation.
    private boolean rankingsDirty;
    private long lastRefreshNanos;
    private final ScoreJournal journal;
    private volatile EventStateStore.ActiveEvent activeEvent;

    private final RankPresentation presentation = new RankPresentation();

    public RankPresentation presentation() {
        return presentation;
    }

    private BukkitTask updateTask;

    public RankManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
        rankDao = new RankDaoImpl(championshipsCore);
        journal =
                new ScoreJournal(
                        new PendingPointTransactionStore(plugin),
                        rankDao,
                        rankTasks,
                        () -> publishRankChange("player-points-added"),
                        plugin.getLogger());
    }

    @Override
    public void load() {
        rankTasks.start();
        reloadActiveEventScoring();
        journal.recover();
        enqueueRankTask(this::refreshRankingsNow);
        updateTask = scheduler.runTaskTimer(plugin, this::queuePeriodicRefresh, 1200L, 1200L);
    }

    @Override
    public void unload() {
        if (updateTask != null) updateTask.cancel();
        updateTask = null;
        rankTasks.close();
        periodicRefreshPending.set(false);
        rankings = Rankings.EMPTY;
        presentation.clear();
    }

    public int getPlayerRank(Player player) {
        return getPlayerRank(player.getUniqueId());
    }

    public int getPlayerRank(@NotNull UUID uuid) {
        return rankings.standings().players().ranks().getOrDefault(uuid, 0);
    }

    public double getPlayerPoints(Player player) {
        return getPlayerPoints(player.getUniqueId());
    }

    public double getPlayerPoints(@NotNull UUID uuid) {
        return rankings.standings().players().points(uuid, 0D);
    }

    public int getPlayerTeamRank(Player player) {
        return getPlayerTeamRank(player.getUniqueId());
    }

    public int getPlayerTeamRank(@NotNull UUID uuid) {
        ChampionshipTeam championshipTeam = plugin.getTeamManager().getFormalTeamByPlayer(uuid);
        if (championshipTeam != null) {
            return rankings.standings()
                    .teams()
                    .ranks()
                    .getOrDefault(championshipTeam, Integer.MAX_VALUE);
        }
        return 0;
    }

    public int getRound() {
        return rankings.order().size();
    }

    public double getPlayerTeamPoints(Player player) {
        return getPlayerTeamPoints(player.getUniqueId());
    }

    public double getPlayerTeamPoints(@NotNull UUID uuid) {
        ChampionshipTeam championshipTeam = plugin.getTeamManager().getFormalTeamByPlayer(uuid);
        if (championshipTeam != null) {
            return getTeamPoints(championshipTeam);
        }
        return 0D;
    }

    /**
     * Current cached event total for a team, exposed for immutable cross-server match snapshots.
     */
    public double getTeamPoints(@NotNull ChampionshipTeam championshipTeam) {
        return rankings.standings().teams().points(championshipTeam, -1D);
    }

    public List<Map.Entry<ChampionshipTeam, Double>> getTeamLeaderboard() {
        return rankings.standings().teams().rows();
    }

    public List<Map.Entry<UUID, Double>> getPlayerLeaderboard() {
        return rankings.standings().players().rows();
    }

    public String getTeamRankString() {
        return rankings.teamText();
    }

    public String getPlayerRankString() {
        return rankings.playerText();
    }

    private Map<GameTypeEnum, Integer> queryGameOrder() {
        List<GameStatusEntry> queried =
                rankDao.getGameStatusList()
                        .orElseThrow(
                                () -> new IllegalStateException("Unable to query game status"));
        EnumMap<GameTypeEnum, Integer> refreshed = new EnumMap<>(GameTypeEnum.class);
        for (GameStatusEntry gameStatusEntry : queried) {
            if (isScoringGame(gameStatusEntry.getGame()))
                refreshed.put(gameStatusEntry.getGame(), gameStatusEntry.getOrder());
        }
        return Map.copyOf(refreshed);
    }

    /** A restart before undo/reset continues the registered game, including all of its copies. */
    public CompletableFuture<UUID> openScoringRun(GameTypeEnum game) {
        if (!isScoringGame(game)) throw new IllegalArgumentException("Non-scoring game: " + game);
        return rankTasks.supply(
                () -> {
                    var registered =
                            rankDao.getGameStatusList()
                                    .orElseThrow(
                                            () ->
                                                    new IllegalStateException(
                                                            "Unable to query registered games"));
                    int order = 1;
                    for (var status : registered) {
                        if (status.getGame() == game) return status.getRunId();
                        if (isScoringGame(status.getGame()))
                            order = Math.max(order, status.getOrder() + 1);
                    }
                    UUID id = UUID.randomUUID();
                    rankDao.addGameStatus(
                            GameStatusEntry.builder()
                                    .game(game)
                                    .runId(id)
                                    .order(order)
                                    .time(LogText.currentTimestamp())
                                    .build());
                    publishRankChange("game-order-added");
                    return id;
                });
    }

    public int getGameOrder(GameTypeEnum gameTypeEnum) {
        Integer order = rankings.order().get(gameTypeEnum);
        if (order == null) return -1;
        return order;
    }

    public CompletionStage<Void> resetGameOrder() {
        return rankTasks.submit(
                () -> {
                    journal.flush();
                    rankDao.resetGameStatus();
                    rankTasks
                            .token()
                            .publish(
                                    () -> {
                                        rankings = Rankings.EMPTY;
                                        presentation.clear();
                                    });
                    publishRankChange("game-order-reset");
                });
    }

    /** Resolve the target behind queued writes, never from a possibly stale display snapshot. */
    public CompletionStage<Optional<GameStatusEntry>> latestGame() {
        return rankTasks.supply(
                () ->
                        rankDao
                                .getGameStatusList()
                                .orElseThrow(
                                        () ->
                                                new IllegalStateException(
                                                        "Unable to query game order"))
                                .stream()
                                .filter(status -> isScoringGame(status.getGame()))
                                .max(
                                        Comparator.comparingInt(GameStatusEntry::getOrder)
                                                .thenComparingInt(GameStatusEntry::getId)));
    }

    public CompletionStage<Void> undoGame(GameStatusEntry target) {
        return rankTasks.submit(
                () -> {
                    journal.undo(target);
                    var token = rankTasks.token();
                    token.publish(
                            () -> {
                                presentation.clear();
                                var order = new EnumMap<GameTypeEnum, Integer>(GameTypeEnum.class);
                                order.putAll(rankings.order());
                                order.remove(target.getGame());
                                rankings = rankings.withOrder(Map.copyOf(order));
                            });
                    publishRankChange("game-records-deleted");
                });
    }

    /** The run identity is captured on admission and must never come from a later ranking query. */
    public CompletionStage<Boolean> addPlayerPointsBatch(
            @NotNull Collection<PointSubmission> submissions,
            @NotNull GameExecutionContext context) {
        try {
            return journal.append(PointSubmission.freeze(plugin, submissions, context));
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    /** Completes only after the ranking writer has acknowledged all earlier scores in SQL. */
    public CompletionStage<Void> flush() {
        return rankTasks.submit(journal::flush);
    }

    /** Queues a full cache refresh after all score writes submitted before this call. */
    public void refreshAfterPendingPointWrites() {
        enqueueRankTask(
                () -> {
                    journal.flush();
                    refreshRankingsNow();
                });
    }

    /**
     * Queues a complete authoritative cache rebuild after all database work already submitted here.
     */
    public CompletionStage<Void> refreshFromDatabase() {
        return rankTasks.submit(this::refreshRankingsNow);
    }

    /** Builds the complete current formal-event score table after all pending point writes. */
    public CompletionStage<ChampionshipArchiveSnapshot> createChampionshipArchiveSnapshot() {
        return rankTasks.supply(
                () -> {
                    journal.flush();
                    refreshRankingsNow();
                    return buildChampionshipArchiveSnapshot();
                });
    }

    private ChampionshipArchiveSnapshot buildChampionshipArchiveSnapshot() {
        List<ChampionshipArchiveBuilder.ArchiveTeam> teams =
                plugin.getTeamManager().getTeamList().stream()
                        .map(
                                team -> {
                                    Map<UUID, String> names = new HashMap<>();
                                    Set<UUID> substitutes = new HashSet<>();
                                    for (var member : team.getTeamMemberEntries()) {
                                        names.put(member.getUuid(), member.getUsername());
                                        if (member.isSubstitute())
                                            substitutes.add(member.getUuid());
                                    }
                                    return new ChampionshipArchiveBuilder.ArchiveTeam(
                                            team.getId(), team.getName(), names, substitutes);
                                })
                        .toList();
        boolean weighted = Boolean.TRUE.equals(CCConfig.WEIGHTED_SCORE);
        Rankings snapshot = rankings;
        return ChampionshipArchiveBuilder.build(
                snapshot.order(),
                teams,
                snapshot.entries(),
                (entry, order) ->
                        weighted
                                ? entry.getPoints()
                                        * getPointMultiple(order)
                                        * snapshot.standings().gameWeight(entry.getGame())
                                : entry.getPoints(),
                warning ->
                        plugin.getLogger()
                                .warning(LogText.formatModuleLog("Rank", "Archive", warning)));
    }

    /** Runs database-sensitive administration after all score writes submitted before this call. */
    public CompletionStage<Void> runAfterPendingPointWrites(@NotNull Runnable task) {
        return rankTasks.submit(task);
    }

    /** Rewrites durable score transactions which could be retried after a map rename. */
    public Runnable renamePendingAreaRecords(
            @NotNull GameTypeEnum game, @NotNull String oldArea, @NotNull String newArea) {
        return journal.renameArea(game, oldArea, newArea);
    }

    /**
     * Resolves finalists only after every score write submitted before this call has reached the
     * cache.
     */
    public CompletionStage<List<Map.Entry<ChampionshipTeam, Double>>> freshTeamLeaderboard() {
        return rankTasks.supply(
                () -> {
                    journal.flush();
                    refreshRankingsNow();
                    return getTeamLeaderboard();
                });
    }

    public double getCachedTeamPoints(@NotNull ChampionshipTeam team) {
        return rankings.standings().teams().points(team, 0D);
    }

    /** A final board requires an acknowledged journal, even after a transient SQL failure. */
    public void broadcastFinalRankings(GameTypeEnum game) {
        if (!isScoringGame(game)) return;
        enqueueRankTask(
                () -> {
                    journal.flush();
                    refreshRankingsNow();
                    var rows =
                            RankStandings.gameLeaderboard(
                                    game,
                                    plugin.getTeamManager().getTeamList(),
                                    rankings.entries());
                    long revision = presentation.revision();
                    rankTasks
                            .token()
                            .dispatch(
                                    task -> scheduler.runTask(plugin, task),
                                    () -> presentation.broadcast(plugin, game, rows, revision));
                });
    }

    private void queuePeriodicRefresh() {
        LifecycleTasks.Token token;
        try {
            token = rankTasks.token();
        } catch (java.util.concurrent.CancellationException stopped) {
            return;
        }
        if (!periodicRefreshPending.compareAndSet(false, true)) return;
        token.submit(
                        () -> {
                            boolean pending = journal.hasPending();
                            journal.retry();
                            if (pending
                                    || rankingsDirty
                                    || System.nanoTime() - lastRefreshNanos >= RECONCILE_NANOS)
                                refreshRankingsNow();
                        })
                .whenComplete(
                        (ignored, failure) -> {
                            try {
                                token.publish(() -> periodicRefreshPending.set(false));
                            } catch (java.util.concurrent.CancellationException stopped) {
                                return;
                            }
                            if (failure != null)
                                plugin.getLogger()
                                        .log(
                                                java.util.logging.Level.WARNING,
                                                "Periodic rank refresh failed",
                                                failure);
                        });
    }

    private void refreshRankingsNow() {
        var token = rankTasks.token();
        rankingsDirty = true;
        var order = queryGameOrder();
        token.check();
        List<PlayerPointEntry> pointSnapshot =
                rankDao.getAllValidPlayerPoints()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Unable to query valid point snapshot"));
        token.check();
        RankStandings standings =
                RankStandings.calculate(
                        plugin.getTeamManager().getTeamList(),
                        pointSnapshot,
                        order,
                        Boolean.TRUE.equals(CCConfig.WEIGHTED_SCORE),
                        roundMultipliers());
        Rankings next =
                new Rankings(
                        order,
                        List.copyOf(pointSnapshot),
                        standings,
                        RankPresentation.renderTeamBoard(standings.teams().rows()),
                        RankPresentation.renderPlayerBoard(
                                standings.players().rows(),
                                identity -> CoreMessages.formatPlayerName(plugin, identity)));
        token.publish(
                () -> {
                    rankings = next;
                    lastRefreshNanos = System.nanoTime();
                    rankingsDirty = false;
                });
    }

    /** Runs database work in submission order with a bounded, plugin-owned executor. */
    private void enqueueRankTask(Runnable task) {
        rankTasks
                .submit(task)
                .exceptionally(
                        failure -> {
                            if (!(failure instanceof java.util.concurrent.CancellationException))
                                plugin.getLogger()
                                        .log(
                                                java.util.logging.Level.SEVERE,
                                                "Rank database task failed",
                                                failure);
                            return null;
                        });
    }

    public double getPointMultiple(int round) {
        return configuredPointMultiple(round, roundMultipliers());
    }

    public int getTotalEventRounds() {
        return Math.max(1, roundMultipliers().size());
    }

    private List<Double> roundMultipliers() {
        EventStateStore.ActiveEvent event = activeEvent;
        return event == null ? CCConfig.WEIGHTED_SCORE_ROUND_MULTIPLIERS : event.roundMultipliers();
    }

    public void reloadActiveEventScoring() {
        activeEvent = EventStateStore.forPlugin(plugin).load();
    }

    public double getGameWeight(GameTypeEnum gameTypeEnum) {
        if (!isScoringGame(gameTypeEnum)) return 1D;
        return rankings.standings().gameWeight(gameTypeEnum);
    }

    public String getGameWeightInfo() {
        RankStandings standings = rankings.standings();
        StringBuilder stringBuilder = new StringBuilder();

        stringBuilder.append(ScoreMessages.RANK_GAME_WEIGHT_BAR).append("\n");

        for (GameTypeEnum gameTypeEnum : SCORING_GAMES) {
            String row =
                    MessageTemplate.render(
                            ScoreMessages.RANK_GAME_WEIGHT_ROW,
                            Map.of(
                                    "%game%",
                                    gameTypeEnum.toString(),
                                    "%weight%",
                                    String.valueOf(standings.gameWeight(gameTypeEnum)),
                                    "%total_point%",
                                    LegacyText.formatPoints(
                                            standings.totals().getOrDefault(gameTypeEnum, 0D))));

            stringBuilder.append(row).append("\n");
        }

        return stringBuilder.toString();
    }

    private void publishRankChange(String reason) {
        // Cache failure must not turn a committed write or undo into a failed operation.
        rankingsDirty = true;
        enqueueRankTask(
                () -> {
                    if (rankingsDirty) refreshRankingsNow();
                });
        plugin.getRedisManager().publishDatabaseChange(reason, DatabaseSyncDomain.RANK);
    }
}
