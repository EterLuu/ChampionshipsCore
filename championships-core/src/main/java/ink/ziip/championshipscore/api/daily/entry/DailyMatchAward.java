package ink.ziip.championshipscore.api.daily.entry;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import java.util.List;

/** The complete set of rows derived from a single player's result, captured before arena reset. */
public record DailyMatchAward(
        DailyMatchResultEntry result,
        DailyMapStatEntry mapStat,
        List<DailyPkwRecordEntry> parkour) {
    public DailyMatchAward {
        parkour = List.copyOf(parkour);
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
