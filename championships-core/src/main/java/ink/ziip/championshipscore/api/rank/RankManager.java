package ink.ziip.championshipscore.api.rank;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.event.EventStateStore;
import ink.ziip.championshipscore.api.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.api.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.database.rank.RankDao;
import ink.ziip.championshipscore.database.rank.RankDaoImpl;
import ink.ziip.championshipscore.database.sync.DatabaseSyncDomain;
import ink.ziip.championshipscore.logging.LogText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.util.concurrent.LifecycleTasks;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

public class RankManager extends BaseManager {
    public record PointSubmission(
            @NotNull UUID transactionId,
            @NotNull UUID playerId,
            @Nullable ChampionshipTeam rival,
            @NotNull GameTypeEnum game,
            @NotNull String area,
            @NotNull String round,
            double points) {}

    private record FrozenPointSubmission(
            UUID transactionId,
            UUID playerId,
            String playerName,
            int teamId,
            String teamName,
            int rivalId,
            String rivalName,
            GameTypeEnum game,
            String area,
            String round,
            double points) {}

    private static final long JOIN_RECAP_WINDOW_MILLIS = 10 * 60 * 1000L;

    /** Registered finale games decide the champion and never alter regular-season ranking data. */
    static final Set<GameTypeEnum> SCORING_GAMES =
            Collections.unmodifiableSet(
                    EnumSet.complementOf(EnumSet.copyOf(FinaleGameRegistry.gameTypes())));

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
    private final PendingPointTransactionStore pendingPointTransactions;
    private volatile EventStateStore.ActiveEvent activeEvent;

    private volatile String latestRankingSummary;
    private volatile long latestRankingSummaryAt;
    private BukkitTask updateTask;

    public RankManager(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
        rankDao = new RankDaoImpl(championshipsCore);
        pendingPointTransactions = new PendingPointTransactionStore(championshipsCore);
    }

    @Override
    public void load() {
        rankTasks.start();
        reloadActiveEventScoring();
        List<PlayerPointEntry> pendingEntries = pendingPointTransactions.load();
        if (!pendingEntries.isEmpty())
            enqueueRankTask(() -> commitPointTransactions(pendingEntries));
        if (!pendingEntries.isEmpty()) {
            plugin.getLogger()
                    .info(
                            LogText.formatModuleLog(
                                    "Rank",
                                    MessageConfig.codeText("rank-manager.load-1"),
                                    MessageConfig.codeText(
                                            "rank-manager.load-2", pendingEntries.size())));
        }
        updateTask = scheduler.runTaskTimer(plugin, this::queuePeriodicRefresh, 0, 100L);
    }

    @Override
    public void unload() {
        if (updateTask != null) updateTask.cancel();
        updateTask = null;
        rankTasks.close();
        periodicRefreshPending.set(false);
        rankings = Rankings.EMPTY;
        latestRankingSummary = null;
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

    private static String renderTeamBoard(List<Map.Entry<ChampionshipTeam, Double>> rows) {
        StringBuilder result = new StringBuilder(ScoreMessages.RANK_TEAM_BOARD_BAR).append("\n");
        for (int i = 0; i < rows.size(); i++) {
            result.append(teamRow(i + 1, rows.get(i))).append("\n");
        }
        return result.toString();
    }

    private static String teamRow(int rank, Map.Entry<ChampionshipTeam, Double> entry) {
        return MessageTemplate.render(
                ScoreMessages.RANK_TEAM_BOARD_ROW,
                Map.of(
                        "%team_rank%", String.valueOf(rank),
                        "%team%", entry.getKey().getColoredName(),
                        "%team_point%", LegacyText.formatPoints(entry.getValue())));
    }

    static String renderPlayerBoard(
            List<Map.Entry<UUID, Double>> rows, Function<UUID, String> playerName) {
        StringBuilder result = new StringBuilder(ScoreMessages.RANK_PLAYER_BOARD_BAR).append("\n");
        for (int i = 0; i < Math.min(10, rows.size()); i++) {
            Map.Entry<UUID, Double> entry = rows.get(i);
            result.append(
                            MessageTemplate.render(
                                    ScoreMessages.RANK_PLAYER_BOARD_ROW,
                                    Map.of(
                                            "%player_rank%", String.valueOf(i + 1),
                                            "%player%", playerName.apply(entry.getKey()),
                                            "%player_point%",
                                                    LegacyText.formatPoints(entry.getValue()))))
                    .append("\n");
        }
        return result.toString();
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

    public void addGameOrder(GameTypeEnum gameTypeEnum, int order) {
        if (!isScoringGame(gameTypeEnum)) return;
        enqueueRankTask(
                () -> {
                    if (rankDao.getGameStatusOrder(gameTypeEnum).isPresent()) return;

                    GameStatusEntry gameStatusEntry =
                            GameStatusEntry.builder()
                                    .game(gameTypeEnum)
                                    .order(order)
                                    .time(LogText.currentTimestamp())
                                    .build();
                    rankDao.addGameStatus(gameStatusEntry);
                    publishRankChange("game-order-added");
                });
    }

    public int getGameOrder(GameTypeEnum gameTypeEnum) {
        Integer order = rankings.order().get(gameTypeEnum);
        if (order == null) return -1;
        return order;
    }

    public void resetGameOrder() {
        enqueueRankTask(
                () -> {
                    rankDao.resetGameStatus();
                    rankTasks.token().publish(() -> rankings = rankings.withOrder(Map.of()));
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
                    var pending = pendingPointTransactions.pendingForUndo(target.getGame());
                    rankDao.undoGame(target, pending);
                    var token = rankTasks.token();
                    token.check();
                    pendingPointTransactions.completeAll(
                            pending.stream().map(PlayerPointEntry::getTransactionId).toList());
                    token.publish(
                            () -> {
                                latestRankingSummary = null;
                                var order = new EnumMap<GameTypeEnum, Integer>(GameTypeEnum.class);
                                order.putAll(rankings.order());
                                order.remove(target.getGame());
                                rankings = rankings.withOrder(Map.copyOf(order));
                            });
                    // A refresh failure after commit must not invite a second undo of the preceding
                    // game.
                    enqueueRankTask(this::refreshRankingsNow);
                    publishRankChange("game-records-deleted");
                });
    }

    public void addPlayerPoints(
            UUID uuid,
            ChampionshipTeam rival,
            GameTypeEnum gameTypeEnum,
            String area,
            double points) {
        addPlayerPointsWithTransaction(
                        UUID.randomUUID(), uuid, rival, gameTypeEnum, area, "scc", points)
                .exceptionally(
                        failure -> {
                            plugin.getLogger()
                                    .log(
                                            java.util.logging.Level.SEVERE,
                                            LogText.formatModuleLog(
                                                    "Rank",
                                                    MessageConfig.codeText(
                                                            "rank-manager.add-player-points-1"),
                                                    MessageConfig.codeText(
                                                            "rank-manager.add-player-points-2",
                                                            uuid)),
                                            failure);
                            return false;
                        });
    }

    /**
     * Idempotent score entry point for remote game replay. Callers derive {@code transactionId}
     * from match/epoch/sequence/player/award-kind and may safely retry the same write after Redis
     * redelivery.
     */
    public CompletionStage<Boolean> addPlayerPointsWithTransaction(
            @NotNull UUID transactionId,
            @NotNull UUID uuid,
            ChampionshipTeam rival,
            @NotNull GameTypeEnum gameTypeEnum,
            @NotNull String area,
            @NotNull String round,
            double points) {
        return addPlayerPointsBatch(
                List.of(
                        new PointSubmission(
                                transactionId, uuid, rival, gameTypeEnum, area, round, points)));
    }

    /**
     * Freezes identity and team ownership on the server thread, then stages and writes in rank
     * order.
     */
    public CompletionStage<Boolean> addPlayerPointsBatch(
            @NotNull Collection<PointSubmission> submissions) {
        return addPlayerPointsBatch(submissions, false);
    }

    /**
     * Stages point writes for a real or isolated test settlement. Test teams are transient and are
     * therefore excluded by the formal-team lookup unless the caller explicitly opts in.
     */
    public CompletionStage<Boolean> addPlayerPointsBatch(
            @NotNull Collection<PointSubmission> submissions, boolean allowTransientTeams) {
        List<FrozenPointSubmission> frozen = new ArrayList<>();
        for (PointSubmission submission : submissions) {
            if (!isScoringGame(submission.game())) continue;
            ChampionshipTeam team =
                    allowTransientTeams
                            ? plugin.getTeamManager().getTeamByPlayer(submission.playerId())
                            : plugin.getTeamManager().getFormalTeamByPlayer(submission.playerId());
            if (team == null) {
                plugin.getLogger()
                        .severe(
                                MessageConfig.codeText(
                                        "rank-manager.add-player-points-batch-1", submissions));
                return CompletableFuture.completedFuture(false);
            }
            ChampionshipTeam rival = submission.rival() == null ? team : submission.rival();
            frozen.add(
                    new FrozenPointSubmission(
                            submission.transactionId(),
                            submission.playerId(),
                            plugin.getPlayerManager().getPlayerName(submission.playerId()),
                            team.getId(),
                            team.getName(),
                            rival.getId(),
                            rival.getName(),
                            submission.game(),
                            submission.area(),
                            submission.round(),
                            submission.points()));
        }
        if (frozen.isEmpty()) return CompletableFuture.completedFuture(true);

        CompletableFuture<Boolean> accepted;
        try {
            accepted = rankTasks.token().future();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        rankTasks
                .submit(
                        () -> {
                            try {
                                List<PlayerPointEntry> entries = new ArrayList<>(frozen.size());
                                String timestamp = LogText.currentTimestamp();
                                for (FrozenPointSubmission submission : frozen) {
                                    entries.add(
                                            PlayerPointEntry.builder()
                                                    .transactionId(submission.transactionId())
                                                    .uuid(submission.playerId())
                                                    .username(submission.playerName())
                                                    .teamId(submission.teamId())
                                                    .team(submission.teamName())
                                                    .rivalId(submission.rivalId())
                                                    .rival(submission.rivalName())
                                                    .game(submission.game())
                                                    .area(submission.area())
                                                    .round(submission.round())
                                                    .points(submission.points())
                                                    .time(timestamp)
                                                    .build());
                                }
                                if (!pendingPointTransactions.stageAll(entries)) {
                                    plugin.getLogger()
                                            .severe(
                                                    LogText.formatModuleLog(
                                                            "Rank",
                                                            MessageConfig.codeText(
                                                                    "rank-manager.load-1"),
                                                            MessageConfig.codeText(
                                                                    "rank-manager.add-player-points-batch-2",
                                                                    entries.size())));
                                    accepted.complete(false);
                                    return;
                                }
                                // Acceptance means durably staged, even when the database is
                                // temporarily
                                // unavailable.
                                accepted.complete(true);
                                commitPointTransactions(
                                        pendingPointTransactions.snapshotForRetry());
                            } catch (Throwable failure) {
                                accepted.completeExceptionally(failure);
                                if (failure instanceof RuntimeException runtime) throw runtime;
                                throw new RuntimeException(failure);
                            }
                        })
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null) accepted.completeExceptionally(failure);
                        });
        return accepted;
    }

    private void commitPointTransactions(@NotNull List<PlayerPointEntry> entries) {
        if (rankDao.addPlayerPoints(entries)) {
            rankTasks.token().check();
            pendingPointTransactions.completeAll(
                    entries.stream().map(PlayerPointEntry::getTransactionId).toList());
            publishRankChange("player-points-added");
        }
    }

    /** Queues a full cache refresh after all score writes submitted before this call. */
    public void refreshAfterPendingPointWrites() {
        enqueueRankTask(this::refreshRankingsNow);
    }

    /**
     * Queues a complete authoritative cache rebuild after all database work already submitted here.
     */
    public CompletionStage<Void> refreshFromDatabase() {
        return rankTasks.submit(this::refreshRankingsNow);
    }

    /** Builds the complete current formal-event score table after all pending point writes. */
    public CompletionStage<ChampionshipArchiveSnapshot> createChampionshipArchiveSnapshot() {
        return refreshFromDatabase().thenApply(ignored -> buildChampionshipArchiveSnapshot());
    }

    private ChampionshipArchiveSnapshot buildChampionshipArchiveSnapshot() {
        List<ArchiveTeam> teams =
                plugin.getTeamManager().getTeamList().stream()
                        .map(
                                team -> {
                                    Map<UUID, String> names = new HashMap<>();
                                    Set<UUID> substitutes = new HashSet<>();
                                    for (UUID member : team.getMembers()) {
                                        if (team.isSubstitute(member)) substitutes.add(member);
                                    }
                                    team.getTeamMemberEntries()
                                            .forEach(
                                                    member ->
                                                            names.put(
                                                                    member.getUuid(),
                                                                    member.getUsername()));
                                    return new ArchiveTeam(
                                            team.getId(), team.getName(), names, substitutes);
                                })
                        .toList();
        boolean weighted = Boolean.TRUE.equals(CCConfig.WEIGHTED_SCORE);
        Rankings snapshot = rankings;
        return buildChampionshipArchiveSnapshot(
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

    /** A current formal team as seen by the archive builder. */
    record ArchiveTeam(
            int id,
            @NotNull String name,
            @NotNull Map<UUID, String> memberNames,
            @NotNull Set<UUID> substitutes) {}

    /** Converts one raw entry into its exported contribution, using the stored round order. */
    @FunctionalInterface
    interface ArchiveWeighting {
        double contribution(@NotNull PlayerPointEntry entry, int storedOrder);
    }

    private static final class ArchivePlayer {
        private final EnumMap<GameTypeEnum, Double> scores = new EnumMap<>(GameTypeEnum.class);
        private ArchiveTeam team;
        private int teamOrder = Integer.MIN_VALUE;
        private int teamEntryId = Integer.MIN_VALUE;
        private String name;
        private int nameOrder = Integer.MIN_VALUE;
        private int nameEntryId = Integer.MIN_VALUE;
    }

    /**
     * Builds the results archive from the games actually started and the players who actually have
     * score rows, so substitutes and players swapped out mid-event keep exactly their own games.
     * Exported sort orders are renumbered contiguously; weighting keeps the stored round order used
     * by the live leaderboard.
     */
    static ChampionshipArchiveSnapshot buildChampionshipArchiveSnapshot(
            @NotNull Map<GameTypeEnum, Integer> gameOrder,
            @NotNull List<ArchiveTeam> teams,
            @NotNull List<PlayerPointEntry> entries,
            @NotNull ArchiveWeighting weighting,
            @NotNull java.util.function.Consumer<String> warnings) {
        List<Map.Entry<GameTypeEnum, Integer>> started =
                gameOrder.entrySet().stream()
                        .filter(entry -> isScoringGame(entry.getKey()) && entry.getValue() >= 1)
                        .sorted(
                                Map.Entry.<GameTypeEnum, Integer>comparingByValue()
                                        .thenComparing(Map.Entry.comparingByKey()))
                        .toList();
        EnumMap<GameTypeEnum, Integer> sortOrders = new EnumMap<>(GameTypeEnum.class);
        List<ChampionshipArchiveSnapshot.ArchiveGame> games = new ArrayList<>();
        for (Map.Entry<GameTypeEnum, Integer> game : started) {
            sortOrders.put(game.getKey(), sortOrders.size() + 1);
            games.add(
                    new ChampionshipArchiveSnapshot.ArchiveGame(
                            game.getKey().name(), sortOrders.size()));
        }

        Map<Integer, ArchiveTeam> teamById = new HashMap<>();
        Map<String, ArchiveTeam> teamByName = new HashMap<>();
        Map<Integer, EnumMap<GameTypeEnum, Double>> teamScores = new HashMap<>();
        for (ArchiveTeam team : teams) {
            teamById.put(team.id(), team);
            teamByName.putIfAbsent(team.name().toLowerCase(Locale.ROOT), team);
            teamScores.put(team.id(), new EnumMap<>(GameTypeEnum.class));
        }

        Map<UUID, ArchivePlayer> players = new LinkedHashMap<>();
        Set<String> unresolvedTeams = new LinkedHashSet<>();
        Set<UUID> unresolvedPlayers = new LinkedHashSet<>();
        for (PlayerPointEntry entry : entries) {
            Integer sortOrder = sortOrders.get(entry.getGame());
            if (entry.getValid() != 1 || entry.getUuid() == null || sortOrder == null) continue;
            ArchiveTeam team = teamById.get(entry.getTeamId());
            if (team == null && entry.getTeam() != null)
                team = teamByName.get(entry.getTeam().toLowerCase(Locale.ROOT));
            if (team == null) {
                if (unresolvedTeams.add(entry.getTeamId() + ":" + entry.getTeam()))
                    warnings.accept(
                            "Skipping score rows of unknown team id="
                                    + entry.getTeamId()
                                    + " name="
                                    + entry.getTeam());
                unresolvedPlayers.add(entry.getUuid());
                continue;
            }
            int storedOrder = gameOrder.get(entry.getGame());
            double contribution = weighting.contribution(entry, storedOrder);
            teamScores.get(team.id()).merge(entry.getGame(), contribution, Double::sum);
            ArchivePlayer player =
                    players.computeIfAbsent(entry.getUuid(), ignored -> new ArchivePlayer());
            player.scores.merge(entry.getGame(), contribution, Double::sum);
            if (sortOrder > player.teamOrder
                    || sortOrder == player.teamOrder && entry.getId() > player.teamEntryId) {
                player.team = team;
                player.teamOrder = sortOrder;
                player.teamEntryId = entry.getId();
            }
            if (entry.getUsername() != null
                    && !entry.getUsername().isBlank()
                    && (sortOrder > player.nameOrder
                            || sortOrder == player.nameOrder
                                    && entry.getId() > player.nameEntryId)) {
                player.name = entry.getUsername();
                player.nameOrder = sortOrder;
                player.nameEntryId = entry.getId();
            }
        }
        for (UUID uuid : unresolvedPlayers)
            if (!players.containsKey(uuid))
                warnings.accept("Skipping player " + uuid + ": team cannot be resolved");

        List<ChampionshipArchiveSnapshot.TeamScore> rankedTeams =
                teams.stream()
                        .map(
                                team -> {
                                    Map<GameTypeEnum, Double> scores = teamScores.get(team.id());
                                    return new ChampionshipArchiveSnapshot.TeamScore(
                                            team.name(),
                                            0,
                                            rounded(
                                                    scores.values().stream()
                                                            .mapToDouble(Double::doubleValue)
                                                            .sum()),
                                            archiveGameScores(started, sortOrders, scores, true));
                                })
                        .sorted(
                                Comparator.comparingDouble(
                                                ChampionshipArchiveSnapshot.TeamScore::totalScore)
                                        .reversed()
                                        .thenComparing(
                                                ChampionshipArchiveSnapshot.TeamScore::name,
                                                String.CASE_INSENSITIVE_ORDER))
                        .toList();
        List<ChampionshipArchiveSnapshot.TeamScore> withRanks = new ArrayList<>(rankedTeams.size());
        for (int index = 0; index < rankedTeams.size(); index++) {
            ChampionshipArchiveSnapshot.TeamScore team = rankedTeams.get(index);
            withRanks.add(
                    new ChampionshipArchiveSnapshot.TeamScore(
                            team.name(), index + 1, team.totalScore(), team.gameScores()));
        }

        List<ChampionshipArchiveSnapshot.PlayerScore> playerScores = new ArrayList<>();
        players.forEach(
                (uuid, player) -> {
                    String name = player.name;
                    if (name == null) name = player.team.memberNames().get(uuid);
                    for (int index = 0; name == null && index < teams.size(); index++)
                        name = teams.get(index).memberNames().get(uuid);
                    if (name == null) {
                        warnings.accept("Player " + uuid + " has no known username");
                        name = uuid.toString();
                    }
                    playerScores.add(
                            new ChampionshipArchiveSnapshot.PlayerScore(
                                    name,
                                    uuid.toString(),
                                    player.team.name(),
                                    rounded(
                                            player.scores.values().stream()
                                                    .mapToDouble(Double::doubleValue)
                                                    .sum()),
                                    player.team.memberNames().containsKey(uuid)
                                            && player.team.substitutes().contains(uuid),
                                    archiveGameScores(started, sortOrders, player.scores, false)));
                });
        playerScores.sort(
                Comparator.comparing(
                                ChampionshipArchiveSnapshot.PlayerScore::teamName,
                                String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(
                                ChampionshipArchiveSnapshot.PlayerScore::name,
                                String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(ChampionshipArchiveSnapshot.PlayerScore::uuid));
        return new ChampionshipArchiveSnapshot(
                List.copyOf(games), List.copyOf(withRanks), List.copyOf(playerScores));
    }

    /** Teams list every started game; players list only the games they have score rows for. */
    private static List<ChampionshipArchiveSnapshot.GameScore> archiveGameScores(
            List<Map.Entry<GameTypeEnum, Integer>> started,
            Map<GameTypeEnum, Integer> sortOrders,
            Map<GameTypeEnum, Double> scores,
            boolean everyGame) {
        return started.stream()
                .map(Map.Entry::getKey)
                .filter(game -> everyGame || scores.containsKey(game))
                .map(
                        game ->
                                new ChampionshipArchiveSnapshot.GameScore(
                                        game.name(),
                                        game.toString(),
                                        game.name(),
                                        sortOrders.get(game),
                                        rounded(scores.getOrDefault(game, 0D))))
                .toList();
    }

    static double rounded(double value) {
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }

    /** Runs database-sensitive administration after all score writes submitted before this call. */
    public void runAfterPendingPointWrites(@NotNull Runnable task) {
        enqueueRankTask(task);
    }

    /** Rewrites durable score transactions which could be retried after a map rename. */
    public boolean renamePendingAreaRecords(
            @NotNull GameTypeEnum game, @NotNull String oldArea, @NotNull String newArea) {
        return pendingPointTransactions.renameArea(game, oldArea, newArea);
    }

    /**
     * Resolves finalists only after every score write submitted before this call has reached the
     * cache.
     */
    public void withFreshTeamLeaderboard(
            java.util.function.Consumer<List<Map.Entry<ChampionshipTeam, Double>>> callback) {
        enqueueRankTask(
                () -> {
                    refreshRankingsNow();
                    List<Map.Entry<ChampionshipTeam, Double>> snapshot = getTeamLeaderboard();
                    var token = rankTasks.token();
                    token.dispatch(
                            task -> scheduler.runTask(plugin, task),
                            () -> token.publish(() -> callback.accept(snapshot)));
                });
    }

    public double getCachedTeamPoints(@NotNull ChampionshipTeam team) {
        return rankings.standings().teams().points(team, 0D);
    }

    /** Refreshes caches after all prior score writes and broadcasts a six-line round summary. */
    public void broadcastFinalRankings(GameTypeEnum gameTypeEnum) {
        broadcastFinalRankings(gameTypeEnum, () -> {});
    }

    /** Runs the callback on the main thread after the final ranking has actually been shown. */
    public void broadcastFinalRankings(
            GameTypeEnum gameTypeEnum, @NotNull Runnable afterBroadcast) {
        if (!isScoringGame(gameTypeEnum)) {
            rankTasks.token().dispatch(task -> scheduler.runTask(plugin, task), afterBroadcast);
            return;
        }
        enqueueRankTask(
                () -> {
                    refreshRankingsNow();
                    List<Map.Entry<ChampionshipTeam, Double>> gameLeaderboard =
                            RankStandings.gameLeaderboard(
                                    gameTypeEnum,
                                    plugin.getTeamManager().getTeamList(),
                                    rankings.entries());
                    String summary = buildFinalRankingSummary(gameTypeEnum, gameLeaderboard);
                    rankTasks
                            .token()
                            .publish(
                                    () -> {
                                        latestRankingSummary = summary;
                                        latestRankingSummaryAt = System.currentTimeMillis();
                                    });

                    String winner = ScoreMessages.PLACEHOLDER_NONE;
                    String winnerPoints = "0";
                    if (!gameLeaderboard.isEmpty()) {
                        winner = gameLeaderboard.get(0).getKey().getColoredName();
                        winnerPoints = LegacyText.formatPoints(gameLeaderboard.get(0).getValue());
                    }
                    String subtitle =
                            MessageTemplate.render(
                                    ScoreMessages.RANK_FINAL_SUBTITLE,
                                    Map.of("%winner%", winner, "%points%", winnerPoints));
                    var token = rankTasks.token();
                    token.dispatch(
                            task -> scheduler.runTask(plugin, task),
                            () -> {
                                CoreMessages.sendMessageToAllPlayers(summary);
                                CoreMessages.sendTitleToAllPlayers(
                                        ScoreMessages.RANK_FINAL_TITLE, subtitle, 60);
                                CoreMessages.playSoundToAllPlayers(
                                        org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 0.8F, 1.1F);
                                scheduler.runTaskLater(
                                        plugin,
                                        () -> {
                                            if (token.isCurrent())
                                                CoreMessages.sendActionBarToAllPlayers(
                                                        ScoreMessages.RANK_RECAP_HINT_ACTIONBAR);
                                        },
                                        60L);
                                afterBroadcast.run();
                            });
                });
    }

    private String buildFinalRankingSummary(
            GameTypeEnum gameTypeEnum, List<Map.Entry<ChampionshipTeam, Double>> gameLeaderboard) {
        StringBuilder result =
                new StringBuilder(
                                ScoreMessages.RANK_FINAL_BOARD_BAR.replace(
                                        "%game%", gameTypeEnum.toString()))
                        .append("\n");

        int rows = Math.min(4, gameLeaderboard.size());
        for (int i = 0; i < rows; i++) {
            result.append(teamRow(i + 1, gameLeaderboard.get(i))).append("\n");
        }

        result.append(ScoreMessages.RANK_FINAL_RECAP_HINT);
        return result.toString();
    }

    /** Replays the latest round summary on demand, even after the automatic join window. */
    public void sendLatestRankingSummary(Player player) {
        String summary = latestRankingSummary;
        if (summary == null || summary.isBlank()) {
            player.sendMessage(ScoreMessages.RANK_NO_RECAP);
            return;
        }
        player.sendMessage(summary);
        CoreMessages.sendActionBar(player, ScoreMessages.RANK_RECAP_SHOWN);
    }

    /** Replays a recent result to players who disconnected while it was announced. */
    public void replayRecentRankingSummary(Player player) {
        String summary = latestRankingSummary;
        if (summary == null
                || System.currentTimeMillis() - latestRankingSummaryAt > JOIN_RECAP_WINDOW_MILLIS)
            return;
        player.sendMessage(summary);
        CoreMessages.sendActionBar(player, ScoreMessages.RANK_TEAMBOARD_HINT);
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
                            List<PlayerPointEntry> retry =
                                    pendingPointTransactions.snapshotForRetry();
                            if (!retry.isEmpty()) commitPointTransactions(retry);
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
                        renderTeamBoard(standings.teams().rows()),
                        renderPlayerBoard(
                                standings.players().rows(), CoreMessages::formatPlayerName));
        token.publish(() -> rankings = next);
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

    private List<Double> roundMultipliers() {
        EventStateStore.ActiveEvent event = activeEvent;
        return event == null ? CCConfig.WEIGHTED_SCORE_ROUND_MULTIPLIERS : event.roundMultipliers();
    }

    public void reloadActiveEventScoring() {
        activeEvent = new EventStateStore(plugin).load();
    }

    static double configuredPointMultiple(int round, List<Double> multipliers) {
        if (round < 1 || multipliers == null || round > multipliers.size()) return 0D;
        Double multiplier = multipliers.get(round - 1);
        return multiplier == null ? 0D : multiplier;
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

    private static boolean isScoringGame(@Nullable GameTypeEnum gameTypeEnum) {
        return gameTypeEnum != null && SCORING_GAMES.contains(gameTypeEnum);
    }

    private void publishRankChange(String reason) {
        plugin.getRedisManager().publishDatabaseChange(reason, DatabaseSyncDomain.RANK);
    }
}
