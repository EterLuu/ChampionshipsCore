package ink.ziip.championshipscore.core.daily.entry;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.List;

/** The complete set of rows derived from a single player's result, captured before arena reset. */
public record DailyMatchAward(
        DailyMatchResultEntry result,
        DailyMapStatEntry mapStat,
        List<DailyPkwRecordEntry> parkour,
        List<DailyRecordEntry> times) {
    public DailyMatchAward(
            DailyMatchResultEntry result,
            DailyMapStatEntry mapStat,
            List<DailyPkwRecordEntry> parkour) {
        this(result, mapStat, parkour, List.of());
    }

    public DailyMatchAward {
        parkour = List.copyOf(parkour);
        times = List.copyOf(times);
        for (var time : times) {
            if (!result.uuid().equals(time.uuid())
                    || !result.map().equals(time.map())
                    || result.game() != time.game()
                    || !result.matchId().equals(time.matchId())
                    || time.durationMs() < 0)
                throw new IllegalArgumentException("Invalid timed match record");
        }
        if (!result.uuid().equals(mapStat.uuid())
                || !result.map().equals(mapStat.map())
                || result.game() != mapStat.game()
                || mapStat.gamesPlayed() != 1
                || mapStat.wins() != (result.won() ? 1 : 0))
            throw new IllegalArgumentException("Map statistics do not match the result");
        for (var entry : parkour) {
            if (result.game() != GameTypeEnum.ParkourWarrior
                    || !result.uuid().equals(entry.uuid())
                    || !result.map().equals(entry.map())
                    || !result.matchId().equals(entry.matchId()))
                throw new IllegalArgumentException("Personal record belongs to another match");
        }
    }
}
