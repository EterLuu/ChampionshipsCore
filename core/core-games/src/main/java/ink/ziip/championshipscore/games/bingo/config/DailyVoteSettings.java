package ink.ziip.championshipscore.games.bingo.config;

import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.BingoRules;

/**
 * One reload snapshot of the lobby vote and remix settings; GUI capacity does not limit choices.
 */
public record DailyVoteSettings(
        int seconds,
        int genesisSeconds,
        int genesisOptions,
        boolean remixEnabled,
        double remixChance) {
    public static DailyVoteSettings from(BingoRules rules) {
        var vote = rules.dailyVote();
        return new DailyVoteSettings(
                vote.seconds(),
                vote.genesisSeconds(),
                vote.genesisOptions(),
                rules.remix().enabled(),
                rules.remix().probability());
    }
}
