package ink.ziip.championshipscore.core.daily.stats;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.daily.DailySession;
import ink.ziip.championshipscore.core.daily.entry.DailyRecordEntry;
import ink.ziip.championshipscore.core.database.daily.DailyStatsDao;
import ink.ziip.championshipscore.core.database.daily.DailyStatsDaoImpl;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.util.concurrent.LifecycleTasks;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.UnaryOperator;
import java.util.logging.Level;

/**
 * Captures gameplay on the server thread. A single executor persists and publishes DAILY results.
 */
public final class DailyStatsManager extends BaseManager {
    private final DailyStatsDao statsDao;
    private final LifecycleTasks databaseTasks = new LifecycleTasks("cc-daily-database", 4096);
    private volatile DailyStatsSnapshot snapshot = DailyStatsSnapshot.EMPTY;
    private @Nullable DailyStatsTables tables;

    public DailyStatsManager(RuntimePlugin plugin) {
        this(plugin, new DailyStatsDaoImpl(plugin));
    }

    DailyStatsManager(RuntimePlugin plugin, DailyStatsDao dao) {
        super(plugin);
        this.statsDao = dao;
    }

    @Override
    public void load() {
        databaseTasks.start();
        report("initial load", reloadFromDatabase());
    }

    @Override
    public void unload() {
        databaseTasks.close();
        tables = null;
        snapshot = DailyStatsSnapshot.EMPTY;
    }

    public DailyStatsSnapshot snapshot() {
        return snapshot;
    }

    public CompletionStage<Void> reloadFromDatabase() {
        return update(ignored -> readAll());
    }

    private DailyStatsTables readAll() {
        var token = databaseTasks.token();
        token.check();
        return DailyStatsTables.load(statsDao, token);
    }

    public CompletionStage<Void> afterPendingWrites() {
        return databaseTasks.submit(() -> {});
    }

    private CompletionStage<Void> update(UnaryOperator<DailyStatsTables> change) {
        return databaseTasks.submit(
                () -> {
                    var token = databaseTasks.token();
                    var draft = tables;
                    // Keep the last published view readable. On failure the next successful
                    // write must rebuild the cache from all committed rows.
                    token.publish(() -> tables = null);
                    publish(token, change.apply(draft));
                });
    }

    private void publish(LifecycleTasks.Token token, DailyStatsTables draft) {
        token.check();
        var next = new DailyStatsSnapshot(draft);
        token.publish(
                () -> {
                    tables = draft;
                    snapshot = next;
                });
    }

    private void report(String operation, CompletionStage<Void> stage) {
        stage.whenComplete(
                (ignored, error) -> {
                    if (error != null
                            && !(error instanceof java.util.concurrent.CancellationException))
                        plugin.getLogger()
                                .log(Level.SEVERE, "DAILY statistics failed: " + operation, error);
                });
    }

    public void recordMatch(DailySession session, Map<UUID, Double> points) {
        if (!session.startSettlement()) return;
        var awards = session.progress().capture(session, points, this::safeName);
        if (awards.isEmpty()) return;
        report(
                "match " + session.matchId(),
                update(
                        draft -> {
                            var written = statsDao.saveMatch(awards);
                            // After a lost commit acknowledgement the cache may lag the DB.
                            // Reload instead of double-counting rows from a previous attempt.
                            if (draft == null || written.size() != awards.size()) return readAll();
                            written.forEach(draft::award);
                            return draft;
                        }));
    }

    private @Nullable DailySession active(ArenaSlot<?> area) {
        var session = plugin.getDailyManager().session(area);
        return session == null || session.settling() ? null : session;
    }

    public void recordBingoWinner(ArenaSlot<?> area, @Nullable ChampionshipTeam winner) {
        var session = active(area);
        if (session != null && session.game() == GameTypeEnum.Bingo)
            session.progress().bingoWinner(winner);
    }

    public void recordBingoProgress(
            ArenaSlot<?> area,
            ChampionshipTeam team,
            long lines,
            long tasks,
            long firsts,
            int cardSize,
            long gameTick,
            UUID actor) {
        var session = active(area);
        if (session == null
                || session.game() != GameTypeEnum.Bingo
                || !session.teams().contains(team)
                || lines < 0
                || tasks < 0
                || firsts < 0) return;
        for (var id : team.getMembers())
            if (session.playing(id)) session.progress().player(id).bingo(lines, tasks, firsts);
        long millis = gameTick * 50L;
        if (lines > 0)
            recordTeamMilestone(area, team, DailyRecordType.BINGO_FIRST_LINE, millis, actor);
        if (tasks >= cardSize)
            recordTeamMilestone(area, team, DailyRecordType.BINGO_FULL_CARD, millis, actor);
    }

    public void recordDragonDamage(ArenaSlot<?> area, UUID player, double totalDamage) {
        var session = active(area);
        if (session != null
                && session.game() == GameTypeEnum.DragonEggCarnival
                && session.playing(player))
            session.progress().player(player).dragonDamage(totalDamage);
    }

    public void recordDragonFirstAdvancement(
            ArenaSlot<?> area, ChampionshipTeam team, String advancementKey) {
        var session = active(area);
        if (session == null
                || session.game() != GameTypeEnum.DragonEggCarnival
                || !session.teams().contains(team)) return;
        for (var id : team.getMembers())
            if (session.playing(id)) session.progress().player(id).advancement(advancementKey);
    }

    public void recordParkourWarriorProgress(
            ArenaSlot<?> area, UUID player, long stars, boolean finished, long durationMillis) {
        var session = active(area);
        if (session != null
                && session.game() == GameTypeEnum.ParkourWarrior
                && session.playing(player)
                && stars >= 0)
            session.progress().player(player).parkour(stars, finished, durationMillis);
    }

    public void recordTeamMilestone(
            ArenaSlot<?> area,
            ChampionshipTeam team,
            DailyRecordType type,
            long durationMillis,
            @Nullable UUID achievedBy) {
        var session = active(area);
        if (session == null
                || durationMillis < 0
                || !session.teams().contains(team)
                || !session.progress().first(team, type)) return;
        record(session, team.getMembers(), type, durationMillis, achievedBy);
    }

    public void recordPlayerTime(
            ArenaSlot<?> area, UUID player, DailyRecordType type, long durationMillis) {
        var session = active(area);
        if (session != null && durationMillis >= 0 && session.playing(player))
            record(session, Set.of(player), type, durationMillis, player);
    }

    private void record(
            DailySession session,
            Set<UUID> players,
            DailyRecordType type,
            long durationMillis,
            UUID achievedBy) {
        long now = System.currentTimeMillis();
        var entries =
                players.stream()
                        .filter(session::playing)
                        .map(
                                player ->
                                        timedRecord(
                                                session,
                                                player,
                                                safeName(player),
                                                type,
                                                durationMillis,
                                                achievedBy,
                                                now))
                        .toList();
        if (entries.isEmpty()) return;
        report(
                "record " + session.matchId(),
                update(
                        draft -> {
                            statsDao.saveRecords(entries);
                            if (draft == null) return readAll();
                            entries.forEach(draft::record);
                            return draft;
                        }));
    }

    static DailyRecordEntry timedRecord(
            DailySession session,
            UUID player,
            String name,
            DailyRecordType type,
            long durationMillis,
            @Nullable UUID achievedBy,
            long now) {
        return new DailyRecordEntry(
                player,
                name,
                session.game(),
                session.map(),
                Integer.toString(session.instance().getGameConfig().getLatestVersion()),
                "daily-v1",
                type,
                durationMillis,
                session.matchId(),
                achievedBy,
                now);
    }

    private String safeName(UUID uuid) {
        String name = plugin.getPlayerManager().getPlayerName(uuid);
        return name == null || name.isBlank()
                ? uuid.toString().substring(0, 16)
                : name.substring(0, Math.min(16, name.length()));
    }
}
