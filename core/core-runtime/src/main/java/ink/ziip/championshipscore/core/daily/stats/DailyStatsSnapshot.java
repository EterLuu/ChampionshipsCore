package ink.ziip.championshipscore.core.daily.stats;

import ink.ziip.championshipscore.core.daily.entry.DailyRecordEntry;
import ink.ziip.championshipscore.core.daily.stats.DailyStatsTables.*;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * One published version for UI, placeholders and web export. A null map is the precomputed total.
 */
public final class DailyStatsSnapshot {
    static final DailyStatsSnapshot EMPTY = new DailyStatsSnapshot(new DailyStatsTables());
    private final Map<StatKey, DailyStatSnapshot> stats;
    private final Map<MapStatKey, DailyMapStat> mapStats;
    private final Map<RecordKey, List<DailyRecordEntry>> records;
    private final Map<PkwRecordKey, PkwRecordValue> parkour;
    private final Map<GameTypeEnum, Set<String>> maps = new EnumMap<>(GameTypeEnum.class);
    private final DailyLeaderboards boards;

    DailyStatsSnapshot(DailyStatsTables source) {
        stats = new HashMap<>(source.stats());
        mapStats = new HashMap<>(source.mapStats());
        records = new HashMap<>(source.records());
        parkour = new HashMap<>(source.pkwRecords());
        source.stats()
                .forEach(
                        (key, value) ->
                                stats.merge(
                                        new StatKey(key.player(), null),
                                        value,
                                        DailyStatSnapshot::merge));
        source.mapStats()
                .forEach(
                        (key, value) -> {
                            remember(key.game(), key.map());
                            mapStats.merge(
                                    new MapStatKey(key.player(), key.game(), null),
                                    value,
                                    DailyMapStat::merge);
                        });
        source.records()
                .forEach(
                        (key, value) -> {
                            remember(key.game(), key.map());
                            records.merge(
                                    new RecordKey(key.player(), key.game(), null, key.type()),
                                    value,
                                    DailyStatsTables::podium);
                        });
        source.pkwRecords()
                .forEach(
                        (key, value) -> {
                            remember(GameTypeEnum.ParkourWarrior, key.map());
                            parkour.merge(
                                    new PkwRecordKey(key.player(), null, key.type()),
                                    value,
                                    PkwRecordValue::better);
                        });
        maps.replaceAll((game, names) -> Set.copyOf(names));
        boards = new DailyLeaderboards(source.names(), stats, mapStats, records, parkour);
    }

    private void remember(GameTypeEnum game, String map) {
        maps.computeIfAbsent(game, ignored -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER))
                .add(map);
    }

    public Set<String> recordMaps(GameTypeEnum game) {
        return maps.getOrDefault(game, Set.of());
    }

    public DailyStatSnapshot stat(UUID player, @Nullable GameTypeEnum game) {
        return stats.getOrDefault(new StatKey(player, game), DailyStatSnapshot.EMPTY);
    }

    public DailyMapStat mapStat(UUID player, GameTypeEnum game, @Nullable String map) {
        return mapStats.getOrDefault(new MapStatKey(player, game, map), DailyMapStat.EMPTY);
    }

    public List<Long> recordValues(
            UUID player, GameTypeEnum game, @Nullable String map, DailyRecordType type) {
        return records.getOrDefault(new RecordKey(player, game, map, type), List.of()).stream()
                .map(DailyRecordEntry::durationMs)
                .toList();
    }

    public List<Double> metricValues(UUID player, @Nullable String map, DailyMetric metric) {
        if (metric.format() == DailyMetric.Format.TIME)
            return recordValues(player, metric.game(), map, metric.timeRecord()).stream()
                    .map(Long::doubleValue)
                    .toList();
        double value = metricValue(player, map, metric);
        return Double.isNaN(value) ? List.of() : List.of(value);
    }

    public double metricValue(UUID player, @Nullable String map, DailyMetric metric) {
        if (metric.isComposite()) {
            var record = parkour.get(new PkwRecordKey(player, map, metric.parkourRecord()));
            return record == null ? Double.NaN : record.primaryValue();
        }
        if (metric.format() == DailyMetric.Format.TIME) {
            var values = recordValues(player, metric.game(), map, metric.timeRecord());
            return values.isEmpty() ? Double.NaN : values.getFirst();
        }
        return metric.value(mapStat(player, metric.game(), map));
    }

    public String formatMetricValue(
            UUID player, @Nullable String map, DailyMetric metric, double value) {
        var record =
                metric.isComposite()
                        ? parkour.get(new PkwRecordKey(player, map, metric.parkourRecord()))
                        : null;
        return DailyMetric.format(metric, value, record == null ? -1L : record.durationMs());
    }

    public List<DailyLeaderboardEntry> leaderboard(String boardId) {
        return boards.lookup(boardId);
    }

    public List<DailyLeaderboardEntry> leaderboard(DailyMetric metric, @Nullable String map) {
        return boards.lookup(metric, map);
    }
}
