package ink.ziip.championshipscore.core.daily.stats;

import ink.ziip.championshipscore.core.daily.entry.DailyRecordEntry;
import ink.ziip.championshipscore.core.daily.stats.DailyStatsTables.*;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;

/** Build each board in one pass over the grouped statistics. No lookups scan other players. */
final class DailyLeaderboards {
    private record Board(DailyMetric metric, String map) {}

    private record TimedBoard(DailyRecordType type, String map) {
        String id() {
            return type.name().toLowerCase(Locale.ROOT) + "_" + DailyMetric.mapSlug(map);
        }
    }

    private static final Comparator<DailyLeaderboardEntry> HIGH =
            Comparator.comparingDouble(DailyLeaderboardEntry::value)
                    .reversed()
                    .thenComparing(DailyLeaderboardEntry::name)
                    .thenComparing(DailyLeaderboardEntry::player);
    private static final Comparator<DailyLeaderboardEntry> FAST =
            Comparator.comparingDouble(DailyLeaderboardEntry::value)
                    .thenComparing(DailyLeaderboardEntry::name)
                    .thenComparing(DailyLeaderboardEntry::player);
    private static final Comparator<DailyLeaderboardEntry> COMPOSITE =
            Comparator.comparingDouble(DailyLeaderboardEntry::value)
                    .reversed()
                    .thenComparingLong(DailyLeaderboardEntry::tieDurationMs)
                    .thenComparing(DailyLeaderboardEntry::name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(DailyLeaderboardEntry::player);
    private static final Comparator<DailyLeaderboardEntry> COUNT =
            Comparator.comparingDouble(DailyLeaderboardEntry::value)
                    .reversed()
                    .thenComparing(DailyLeaderboardEntry::name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(DailyLeaderboardEntry::player);

    private final Map<Board, List<DailyLeaderboardEntry>> boards = new HashMap<>();
    private final Map<String, List<DailyLeaderboardEntry>> byId = new HashMap<>();

    DailyLeaderboards(
            Map<UUID, String> names,
            Map<StatKey, DailyStatSnapshot> totals,
            Map<MapStatKey, DailyMapStat> stats,
            Map<RecordKey, List<DailyRecordEntry>> records,
            Map<PkwRecordKey, PkwRecordValue> parkour) {
        var ranked = new EnumMap<GameTypeEnum, List<DailyMetric>>(GameTypeEnum.class);
        for (var metric : DailyMetric.values()) {
            if (metric.rankable()
                    && !metric.isComposite()
                    && metric.format() != DailyMetric.Format.TIME)
                ranked.computeIfAbsent(metric.game(), ignored -> new ArrayList<>()).add(metric);
        }
        stats.forEach(
                (key, stat) -> {
                    for (var metric : ranked.getOrDefault(key.game(), List.of())) {
                        if (metric.qualifyingGames(stat) < metric.leaderboardMinGames()) continue;
                        double value = metric.value(stat);
                        if (!Double.isFinite(value)) continue;
                        // Keep explicit zero counters in personal stats, not on faction podiums.
                        if (metric.game() == GameTypeEnum.MineHunt && value == 0D) continue;
                        var id = key.player();
                        add(
                                new Board(metric, key.map()),
                                new DailyLeaderboardEntry(id, name(names, id), value, false));
                    }
                });
        parkour.forEach(
                (key, value) -> {
                    var metric =
                            switch (key.type()) {
                                case STARS_TIME -> DailyMetric.PKW_STARS_TIME;
                                case POINTS_TIME -> DailyMetric.PKW_POINTS_TIME;
                            };
                    var id = key.player();
                    add(
                            new Board(metric, key.map()),
                            new DailyLeaderboardEntry(
                                    id,
                                    name(names, id),
                                    value.primaryValue(),
                                    false,
                                    value.durationMs()));
                });
        totals.forEach(
                (key, value) -> {
                    var id = key.player();
                    if (key.game() == null) addCount("wins", names, id, value.wins());
                    else if (key.game() == GameTypeEnum.Bingo) {
                        addCount("bingo_wins", names, id, value.wins());
                        addCount("bingo_lines", names, id, value.lineCount());
                        addCount("bingo_completed_tasks", names, id, value.completedTasks());
                        addCount("bingo_max_completed", names, id, value.maxCompletedTasks());
                    }
                });
        byId.replaceAll((id, entries) -> rank(entries, COUNT));
        boards.replaceAll(
                (key, entries) -> rank(entries, key.metric().isComposite() ? COMPOSITE : HIGH));
        addTimes(names, records);
        boards.forEach((key, entries) -> index(key.metric().boardId(key.map()), entries));
    }

    private void addTimes(Map<UUID, String> names, Map<RecordKey, List<DailyRecordEntry>> records) {
        var times = new HashMap<TimedBoard, List<DailyLeaderboardEntry>>();
        records.forEach(
                (key, values) -> {
                    var id = key.player();
                    var board = new TimedBoard(key.type(), key.map());
                    times.computeIfAbsent(board, ignored -> new ArrayList<>())
                            .add(
                                    new DailyLeaderboardEntry(
                                            id,
                                            name(names, id),
                                            values.getFirst().durationMs(),
                                            true));
                });
        times.forEach(
                (key, entries) -> {
                    var ranked = rank(entries, FAST);
                    if (key.map() != null) index(key.id(), ranked);
                    var metric =
                            switch (key.type()) {
                                case MINEHUNT_FASTEST_DRAGON -> DailyMetric.MINEHUNT_FASTEST_DRAGON;
                                case ACERACE_FASTEST_LAP -> DailyMetric.ACERACE_FASTEST_LAP;
                                case ACERACE_FASTEST_THREE_LAPS ->
                                        DailyMetric.ACERACE_FASTEST_THREE_LAPS;
                                case BINGO_FIRST_LINE, BINGO_FULL_CARD -> null;
                            };
                    if (metric != null) boards.put(new Board(metric, key.map()), ranked);
                });
    }

    /** Placeholder IDs may be ambiguous. Menu and web callers always use the exact map name. */
    private void index(String id, List<DailyLeaderboardEntry> entries) {
        byId.merge(id, entries, (left, right) -> List.of());
    }

    private static String name(Map<UUID, String> names, UUID id) {
        String name = names.get(id);
        return name == null ? id.toString().substring(0, 8) : name;
    }

    private void addCount(String board, Map<UUID, String> names, UUID id, long count) {
        if (count > 0)
            byId.computeIfAbsent(board, ignored -> new ArrayList<>())
                    .add(new DailyLeaderboardEntry(id, name(names, id), count, false));
    }

    private void add(Board board, DailyLeaderboardEntry entry) {
        boards.computeIfAbsent(board, ignored -> new ArrayList<>()).add(entry);
    }

    private static List<DailyLeaderboardEntry> rank(
            List<DailyLeaderboardEntry> entries, Comparator<DailyLeaderboardEntry> order) {
        entries.sort(order);
        return List.copyOf(entries.subList(0, Math.min(100, entries.size())));
    }

    List<DailyLeaderboardEntry> lookup(DailyMetric metric, String map) {
        return boards.getOrDefault(new Board(metric, map), List.of());
    }

    List<DailyLeaderboardEntry> lookup(String id) {
        return byId.getOrDefault(id.toLowerCase(Locale.ROOT), List.of());
    }
}
