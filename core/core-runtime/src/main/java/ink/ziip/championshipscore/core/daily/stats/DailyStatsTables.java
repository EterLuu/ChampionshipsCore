package ink.ziip.championshipscore.core.daily.stats;

import ink.ziip.championshipscore.core.daily.entry.*;
import ink.ziip.championshipscore.core.daily.entry.DailyMapStatEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAggregateEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAward;
import ink.ziip.championshipscore.core.daily.entry.DailyPkwRecordEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyRecordEntry;
import ink.ziip.championshipscore.core.database.daily.DailyStatsDao;
import ink.ziip.championshipscore.core.util.concurrent.LifecycleTasks;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;

/** A private draft for one publication. Only the serial DAILY database executor mutates it. */
final class DailyStatsTables {
    record StatKey(UUID player, GameTypeEnum game) {}

    record RecordKey(UUID player, GameTypeEnum game, String map, DailyRecordType type) {}

    record MapStatKey(UUID player, GameTypeEnum game, String map) {}

    record PkwRecordKey(UUID player, String map, DailyPkwRecordType type) {}

    record PkwRecordValue(double primaryValue, long durationMs) {
        static PkwRecordValue better(PkwRecordValue first, PkwRecordValue second) {
            return second.primaryValue > first.primaryValue
                            || second.primaryValue == first.primaryValue
                                    && second.durationMs < first.durationMs
                    ? second
                    : first;
        }
    }

    private final Map<StatKey, DailyStatSnapshot> stats = new HashMap<>();
    private final Map<RecordKey, List<DailyRecordEntry>> records = new HashMap<>();
    private final Map<PkwRecordKey, PkwRecordValue> pkwRecords = new HashMap<>();
    private final Map<MapStatKey, DailyMapStat> mapStats = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();

    Map<StatKey, DailyStatSnapshot> stats() {
        return Collections.unmodifiableMap(stats);
    }

    Map<RecordKey, List<DailyRecordEntry>> records() {
        return Collections.unmodifiableMap(records);
    }

    Map<PkwRecordKey, PkwRecordValue> pkwRecords() {
        return Collections.unmodifiableMap(pkwRecords);
    }

    Map<MapStatKey, DailyMapStat> mapStats() {
        return Collections.unmodifiableMap(mapStats);
    }

    Map<UUID, String> names() {
        return Collections.unmodifiableMap(names);
    }

    void mergeMap(MapStatKey key, DailyMapStat value) {
        mapStats.merge(key, value, DailyMapStat::merge);
    }

    void mergeParkour(PkwRecordKey key, PkwRecordValue value) {
        pkwRecords.merge(key, value, PkwRecordValue::better);
    }

    static DailyStatsTables load(DailyStatsDao dao, LifecycleTasks.Token token) {
        var tables = new DailyStatsTables();
        for (var entry : dao.getPlayerStats()) {
            tables.names.put(entry.uuid(), entry.username());
            tables.stats.put(
                    new StatKey(entry.uuid(), entry.game()),
                    new DailyStatSnapshot(
                            entry.gamesPlayed(),
                            entry.wins(),
                            entry.lineCount(),
                            entry.completedTasks(),
                            entry.maxCompletedTasks()));
        }
        token.check();
        dao.getPlayerRecords().forEach(tables::record);
        token.check();
        dao.getPlayerPkwRecords().forEach(tables::parkour);
        token.check();
        dao.getPlayerMapStats().forEach(tables::map);
        token.check();
        dao.getMatchResultMapAggregates().forEach(tables::backfill);
        token.check();
        return tables;
    }

    void award(DailyMatchAward award) {
        var entry = award.result();
        stats.compute(
                new StatKey(entry.uuid(), entry.game()),
                (ignored, prior) ->
                        (prior == null ? DailyStatSnapshot.EMPTY : prior)
                                .add(entry.won(), entry.lineCount(), entry.completedTasks()));
        map(award.mapStat());
        award.parkour().forEach(this::parkour);
        award.times().forEach(this::record);
    }

    void record(DailyRecordEntry entry) {
        names.put(entry.uuid(), entry.username());
        var key = new RecordKey(entry.uuid(), entry.game(), entry.map(), entry.recordType());
        records.merge(key, List.of(entry), DailyStatsTables::podium);
    }

    static List<DailyRecordEntry> podium(
            List<DailyRecordEntry> first, List<DailyRecordEntry> second) {
        var combined = new ArrayList<>(first);
        combined.addAll(second);
        return DailyRecordEntry.podium(combined);
    }

    private void parkour(DailyPkwRecordEntry entry) {
        names.put(entry.uuid(), entry.username());
        mergeParkour(
                new PkwRecordKey(entry.uuid(), entry.map(), entry.recordType()),
                new PkwRecordValue(entry.primaryValue(), entry.durationMs()));
    }

    private void map(DailyMapStatEntry entry) {
        names.put(entry.uuid(), entry.username());
        var value =
                new DailyMapStat(
                        entry.gamesPlayed(),
                        entry.wins(),
                        entry.gamesPlayed(),
                        entry.maxTasks(),
                        entry.maxLines(),
                        entry.maxFirstTasks(),
                        entry.maxDragonDamage(),
                        entry.firstLiberate(),
                        entry.firstNextGen(),
                        entry.firstGateway(),
                        entry.maxStars(),
                        entry.finishes(),
                        entry.laser(),
                        entry.metrics());
        mergeMap(new MapStatKey(entry.uuid(), entry.game(), entry.map()), value);
    }

    /** Historical games may contribute wins and peaks, never a denominator for a newer metric. */
    private void backfill(DailyMatchAggregateEntry history) {
        var key = new MapStatKey(history.uuid(), history.game(), history.map());
        DailyMapStat base = mapStats.getOrDefault(key, DailyMapStat.EMPTY);
        mapStats.put(
                key,
                new DailyMapStat(
                        Math.max(base.gamesPlayed(), history.gamesPlayed()),
                        Math.max(base.wins(), history.wins()),
                        base.trackedGames(),
                        Math.max(base.maxTasks(), history.maxCompletedTasks()),
                        Math.max(base.maxLines(), history.maxLines()),
                        base.maxFirstTasks(),
                        base.maxDragonDamage(),
                        base.firstLiberate(),
                        base.firstNextGen(),
                        base.firstGateway(),
                        base.maxStars(),
                        base.finishes(),
                        base.laser(),
                        base.metrics()));
    }
}
